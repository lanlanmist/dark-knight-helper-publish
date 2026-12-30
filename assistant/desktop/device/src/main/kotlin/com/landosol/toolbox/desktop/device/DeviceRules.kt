package com.landosol.toolbox.desktop.device

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.UUID

/** Rule kinds this toolbox may add to an emulator and must be able to undo. */
@Serializable
enum class DeviceRuleKind { SYSTEM_PROXY, ADB_FORWARD, ADB_REVERSE, ACCESSIBILITY_SERVICE }

/** One rule mutation recorded before it is applied; [resolvedAtMillis] marks a completed or skipped undo. */
@Serializable
data class DeviceRuleRecord(
    val id: String,
    val atMillis: Long,
    val serial: String,
    val kind: DeviceRuleKind,
    val target: String,
    val before: String? = null,
    val after: String? = null,
    val note: String = "",
    val resolvedAtMillis: Long? = null,
    val resolution: String? = null,
)

@Serializable
data class RuleCleanupChange(val target: String, val action: String, val detail: String)

@Serializable
data class RuleCleanupReport(val mode: String, val serial: String, val message: String, val changes: List<RuleCleanupChange>)

/** Maintenance entry point used by control operations; implemented where an ADB path can be resolved without an active session. */
interface DeviceRuleGateway {
    suspend fun cleanDeviceRules(serial: String): RuleCleanupReport
    suspend fun forceCleanDeviceRules(serial: String): RuleCleanupReport
}

/** Append-only JSONL journal stored in the application data directory. */
class DeviceRuleJournal(dataDirectory: Path) {
    val file: Path = dataDirectory.resolve("device/rule-journal.jsonl")
    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true }

    fun append(record: DeviceRuleRecord): DeviceRuleRecord = synchronized(lock) {
        Files.createDirectories(file.parent)
        Files.writeString(file, json.encodeToString(record) + "\n", Charsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND)
        record
    }

    fun read(): List<DeviceRuleRecord> = synchronized(lock) {
        if (!Files.isRegularFile(file)) return emptyList()
        Files.readAllLines(file, Charsets.UTF_8).mapNotNull { line ->
            if (line.isBlank()) null else runCatching { json.decodeFromString<DeviceRuleRecord>(line) }.getOrNull()
        }
    }

    fun resolve(id: String, atMillis: Long, resolution: String) = synchronized(lock) {
        val records = read()
        val updated = records.map { if (it.id == id && it.resolvedAtMillis == null) it.copy(resolvedAtMillis = atMillis, resolution = resolution) else it }
        if (updated != records) write(updated)
    }

    private fun write(records: List<DeviceRuleRecord>) {
        Files.createDirectories(file.parent)
        val temporary = Files.createTempFile(file.parent, "rule-journal-", ".writing")
        try {
            Files.writeString(temporary, records.joinToString("") { json.encodeToString(it) + "\n" }, Charsets.UTF_8)
            try { Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) }
            catch (_: AtomicMoveNotSupportedException) { Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING) }
        } finally { Files.deleteIfExists(temporary) }
    }
}

private val PROJECT_PROXY_HOSTS = setOf("10.0.2.2", "127.0.0.1", "localhost")
private val PROJECT_PORTS = setOf(8888, 8899, 7912, 9999, 18899, 19991)

private fun parseHostPort(value: String): Pair<String, Int>? {
    val text = value.removePrefix("http://").removePrefix("https://").trimEnd('/')
    val separator = if (text.startsWith("[")) text.lastIndexOf("]:") + 1 else text.lastIndexOf(':')
    if (separator <= 0) return null
    val host = text.substring(0, separator).trim('[', ']')
    val port = text.substring(separator + 1).toIntOrNull() ?: return null
    return host.takeIf { it.isNotEmpty() }?.let { it to port }
}

@Serializable
private data class ProxyState(
    val httpProxy: String? = null,
    val host: String? = null,
    val port: String? = null,
    val exclusionList: String? = null,
) {
    fun isEmpty(): Boolean = httpProxy == null && host == null && port == null && exclusionList == null
    val signature: String?
        get() = httpProxy ?: if (host != null && port != null) "$host:$port" else null
    fun describe(): String = signature ?: "未设置"
    val projectOwned: Boolean
        get() {
            val value = signature ?: return false
            val (proxyHost, proxyPort) = parseHostPort(value) ?: return false
            return proxyHost in PROJECT_PROXY_HOSTS && proxyPort in PROJECT_PORTS
        }
}

@Serializable
private data class AccessibilityState(val services: List<String> = emptyList(), val enabled: String? = null)

/** One adb forward/reverse line for the target serial; the two socket specs stay in listed order. */
private data class AdbMapping(val first: String, val second: String)

/**
 * Applies device rules only through [journal] and offers two conservative cleanups:
 * journal rewind restores exactly what this toolbox changed, while force cleanup removes only
 * values carrying this project's fingerprints and leaves other applications and system settings alone.
 */
class DeviceRuleMaintenance(
    private val adb: AdbExecutor,
    private val journal: DeviceRuleJournal,
    private val now: () -> Long = System::currentTimeMillis,
) {
    suspend fun applySystemProxy(serial: String, host: String, port: Int, exclusionList: String? = null, allowReplace: Boolean = false, note: String = "") {
        require(host.isNotBlank() && port in 1..65535)
        val before = readSystemProxy(serial)
        val after = ProxyState(httpProxy = "$host:$port", host = host, port = port.toString(), exclusionList = exclusionList?.trim()?.takeIf { it.isNotEmpty() })
        if (before == after) return
        if (!before.isEmpty() && !before.projectOwned && !allowReplace) {
            throw DeviceOperationException("检测到其他程序设置的系统代理（${before.describe()}），未覆盖以保护其他应用")
        }
        val record = journal.append(newRecord(serial, DeviceRuleKind.SYSTEM_PROXY, "global", encode(before), encode(after), note))
        try {
            writeSystemProxy(serial, after)
        } catch (failure: Exception) {
            journal.resolve(record.id, now(), "添加失败：${failure.message}")
            throw failure
        }
    }

    suspend fun removeSystemProxy(serial: String, note: String = "") {
        val before = readSystemProxy(serial)
        if (before.isEmpty()) return
        val after = ProxyState()
        val record = journal.append(newRecord(serial, DeviceRuleKind.SYSTEM_PROXY, "global", encode(before), encode(after), note))
        try {
            writeSystemProxy(serial, after)
        } catch (failure: Exception) {
            journal.resolve(record.id, now(), "移除失败：${failure.message}")
            throw failure
        }
    }

    suspend fun forward(serial: String, localPort: Int, remotePort: Int, note: String = "") {
        require(localPort in 1..65535 && remotePort in 1..65535)
        val target = "tcp:$localPort"
        val after = "tcp:$remotePort"
        val existing = readMappings(forward = true, serial = serial).filter { it.first == target }
        if (existing.any { it.second == after }) return
        check(existing.isEmpty()) { "本地端口 $localPort 已存在其他 ADB 转发，未覆盖" }
        val record = journal.append(newRecord(serial, DeviceRuleKind.ADB_FORWARD, target, null, after, note))
        try {
            val result = adb.execute(listOf("forward", target, after), serial)
            if (result is AdbResult.Failure) throw DeviceOperationException(adbFailure(serial, "添加 ADB 转发", result), result.kind)
        } catch (failure: Exception) {
            journal.resolve(record.id, now(), "添加失败：${failure.message}")
            throw failure
        }
    }

    suspend fun reverse(serial: String, remotePort: Int, localPort: Int, note: String = "") {
        require(remotePort in 1..65535 && localPort in 1..65535)
        val target = "tcp:$remotePort"
        val after = "tcp:$localPort"
        val existing = readMappings(forward = false, serial = serial).filter { it.first == target || it.second == target }
        if (existing.any { it.matches(target, after) }) return
        check(existing.isEmpty()) { "端口 $remotePort 已存在其他 ADB 反向映射，未覆盖" }
        val record = journal.append(newRecord(serial, DeviceRuleKind.ADB_REVERSE, target, null, after, note))
        try {
            val result = adb.execute(listOf("reverse", target, after), serial)
            if (result is AdbResult.Failure) throw DeviceOperationException(adbFailure(serial, "添加 ADB 反向映射", result), result.kind)
        } catch (failure: Exception) {
            journal.resolve(record.id, now(), "添加失败：${failure.message}")
            throw failure
        }
    }

    suspend fun enableAccessibilityService(serial: String, component: String, note: String = "") {
        require(component.isNotBlank() && component.contains('/'))
        val before = readAccessibility(serial)
        if (component in before.services && before.enabled == "1") return
        val after = before.copy(services = if (component in before.services) before.services else before.services + component, enabled = "1")
        val record = journal.append(newRecord(serial, DeviceRuleKind.ACCESSIBILITY_SERVICE, component, encode(before), encode(after), note))
        try {
            writeAccessibility(serial, after)
        } catch (failure: Exception) {
            journal.resolve(record.id, now(), "添加失败：${failure.message}")
            throw failure
        }
    }

    /** Undoes unresolved journal entries newest first; a value changed by something else is skipped, never overwritten. */
    suspend fun cleanByJournal(serial: String): RuleCleanupReport {
        val pending = journal.read().filter { it.resolvedAtMillis == null }.asReversed()
        if (pending.isEmpty()) return RuleCleanupReport("journal", serial, "没有待清理的规则日志记录。", emptyList())
        val changes = mutableListOf<RuleCleanupChange>()
        for (record in pending) {
            val (action, detail) = undo(serial, record)
            journal.resolve(record.id, now(), "$action：$detail")
            changes += RuleCleanupChange(record.target, action, detail)
        }
        return report("journal", serial, "按日志处理 ${pending.size} 条记录", changes)
    }

    /** Removes only rules that match this project's known hosts, ports and component fingerprints. */
    suspend fun forceClean(serial: String): RuleCleanupReport {
        val changes = mutableListOf<RuleCleanupChange>()
        var proxyCleared = false

        val proxy = readSystemProxy(serial)
        if (!proxy.isEmpty()) {
            if (proxy.projectOwned) {
                writeSystemProxy(serial, ProxyState())
                val remaining = readSystemProxy(serial)
                if (remaining.isEmpty()) {
                    proxyCleared = true
                    changes += RuleCleanupChange("系统全局代理", REMOVED, "已清除 ${proxy.describe()}")
                } else {
                    changes += RuleCleanupChange("系统全局代理", SKIPPED, "已尝试清除，但当前仍为 ${remaining.describe()}")
                }
            } else {
                changes += RuleCleanupChange("系统全局代理", SKIPPED, "检测到非本项目代理（${proxy.describe()}），未修改")
            }
        }

        val accessibility = readAccessibility(serial)
        val ownServices = accessibility.services.filter { it.startsWith("$AGENT_PACKAGE/") }
        if (ownServices.isNotEmpty()) {
            val remaining = accessibility.services.filterNot { it.startsWith("$AGENT_PACKAGE/") }
            val next = if (remaining.isEmpty()) AccessibilityState(emptyList(), "0") else accessibility.copy(services = remaining)
            writeAccessibility(serial, next)
            val detail = if (remaining.isEmpty()) "已移除 ${ownServices.joinToString(":")}"
            else "已移除 ${ownServices.joinToString(":")}，保留 ${remaining.size} 个其他无障碍服务"
            changes += RuleCleanupChange("无障碍绑定", REMOVED, detail)
        }

        val pids = pidOf(serial, AGENT_PACKAGE)
        if (!pids.isNullOrBlank()) {
            val stopped = adb.shell(serial, listOf("am", "force-stop", AGENT_PACKAGE))
            if (stopped is AdbResult.Failure) changes += RuleCleanupChange("小代理进程", SKIPPED, "停止失败：${stopped.detail}")
            else changes += RuleCleanupChange("小代理进程", REMOVED, "已停止 $AGENT_PACKAGE")
        }

        for (mapping in readMappings(forward = true, serial = serial)) {
            val local = tcpPort(mapping.first) ?: continue
            val remote = tcpPort(mapping.second) ?: continue
            if (remote != AGENT_CONTROL_PORT && !(local in MAPPING_PORTS && remote in MAPPING_PORTS)) continue
            val result = adb.execute(listOf("forward", "--remove", mapping.first), serial)
            if (result is AdbResult.Failure) changes += RuleCleanupChange("ADB 转发 ${mapping.first}", SKIPPED, "移除失败：${result.detail}")
            else changes += RuleCleanupChange("ADB 转发 ${mapping.first}", REMOVED, "已移除映射 ${mapping.first} → ${mapping.second}")
        }

        for (mapping in readMappings(forward = false, serial = serial)) {
            // Reverse mappings used by this project are symmetric (remote == local); only those are safe to remove without knowing list order.
            val port = tcpPort(mapping.first) ?: continue
            if (mapping.first != mapping.second || port !in MAPPING_PORTS) continue
            val result = adb.execute(listOf("reverse", "--remove", mapping.first), serial)
            if (result is AdbResult.Failure) changes += RuleCleanupChange("ADB 反向映射 ${mapping.first}", SKIPPED, "移除失败：${result.detail}")
            else changes += RuleCleanupChange("ADB 反向映射 ${mapping.first}", REMOVED, "已移除映射 ${mapping.first}")
        }

        val report = report("force", serial, "强力清理", changes)
        return if (proxyCleared) report.copy(message = report.message + "\n提示：浏览器或游戏可能仍缓存旧代理，如仍无法联网请重启对应应用或模拟器。") else report
    }

    private suspend fun undo(serial: String, record: DeviceRuleRecord): Pair<String, String> = when (record.kind) {
        DeviceRuleKind.SYSTEM_PROXY -> undoSystemProxy(serial, record)
        DeviceRuleKind.ADB_FORWARD -> undoForward(serial, record)
        DeviceRuleKind.ADB_REVERSE -> undoReverse(serial, record)
        DeviceRuleKind.ACCESSIBILITY_SERVICE -> undoAccessibility(serial, record)
    }

    private suspend fun undoSystemProxy(serial: String, record: DeviceRuleRecord): Pair<String, String> {
        val before = decodeProxy(record.before) ?: return SKIPPED to "规则日志格式无法解析"
        val after = decodeProxy(record.after) ?: return SKIPPED to "规则日志格式无法解析"
        val current = readSystemProxy(serial)
        return when {
            current.signature == before.signature && current.exclusionList == before.exclusionList -> NOOP to "当前系统代理已是添加前的状态"
            current.signature == after.signature -> {
                writeSystemProxy(serial, before)
                if (before.isEmpty()) RESTORED to "已清除系统代理 ${after.describe()}"
                else RESTORED to "已恢复系统代理 ${before.describe()}"
            }
            else -> SKIPPED to "当前系统代理（${current.describe()}）与日志不一致，未修改"
        }
    }

    private suspend fun undoForward(serial: String, record: DeviceRuleRecord): Pair<String, String> {
        val target = record.target
        val after = record.after ?: return SKIPPED to "规则日志缺少目标映射"
        val matches = readMappings(forward = true, serial = serial).filter { it.first == target }
        return when {
            matches.any { it.second == after } -> {
                val result = adb.execute(listOf("forward", "--remove", target), serial)
                if (result is AdbResult.Failure) SKIPPED to "移除失败：${result.detail}"
                else RESTORED to "已移除 ADB 转发 $target → $after"
            }
            matches.isNotEmpty() -> SKIPPED to "本地端口 $target 当前转发到 ${matches.first().second}，与日志不一致，未修改"
            else -> NOOP to "ADB 转发 $target 已不存在"
        }
    }

    private suspend fun undoReverse(serial: String, record: DeviceRuleRecord): Pair<String, String> {
        val target = record.target
        val after = record.after ?: return SKIPPED to "规则日志缺少目标映射"
        val matches = readMappings(forward = false, serial = serial).filter { it.first == target || it.second == target }
        return when {
            matches.any { it.matches(target, after) } -> {
                val result = adb.execute(listOf("reverse", "--remove", target), serial)
                if (result is AdbResult.Failure) SKIPPED to "移除失败：${result.detail}"
                else RESTORED to "已移除 ADB 反向映射 $target ↔ $after"
            }
            matches.isNotEmpty() -> SKIPPED to "端口 $target 当前存在其他反向映射，与日志不一致，未修改"
            else -> NOOP to "ADB 反向映射 $target 已不存在"
        }
    }

    private suspend fun undoAccessibility(serial: String, record: DeviceRuleRecord): Pair<String, String> {
        val before = decodeAccessibility(record.before) ?: return SKIPPED to "规则日志格式无法解析"
        val after = decodeAccessibility(record.after) ?: return SKIPPED to "规则日志格式无法解析"
        val component = record.target
        val current = readAccessibility(serial)
        return when {
            current == before -> NOOP to "无障碍绑定已是添加前的状态"
            current == after -> {
                writeAccessibility(serial, before)
                RESTORED to "已解除无障碍绑定 $component"
            }
            component in current.services -> {
                val remaining = current.services.filterNot { it == component }
                val next = if (remaining.isEmpty()) AccessibilityState(emptyList(), before.enabled ?: "0")
                else current.copy(services = remaining)
                writeAccessibility(serial, next)
                RESTORED to "已解除无障碍绑定 $component" + if (remaining.isEmpty()) "" else "，保留 ${remaining.size} 个其他服务"
            }
            else -> NOOP to "无障碍绑定 $component 已不存在"
        }
    }

    private suspend fun readSystemProxy(serial: String): ProxyState {
        val value = ProxyState(
            httpProxy = setting(serial, "global", "http_proxy"),
            host = setting(serial, "global", "global_http_proxy_host"),
            port = setting(serial, "global", "global_http_proxy_port"),
            exclusionList = setting(serial, "global", "global_http_proxy_exclusion_list"),
        )
        return if (value.httpProxy == ":0") value.copy(httpProxy = null) else value
    }

    private suspend fun writeSystemProxy(serial: String, state: ProxyState) {
        if (state.httpProxy == null) {
            writeSetting(serial, "清除系统代理", "global", "http_proxy", null)
            writeSetting(serial, "清除系统代理", "global", "global_http_proxy_host", null)
            writeSetting(serial, "清除系统代理", "global", "global_http_proxy_port", null)
            writeSetting(serial, "清除系统代理", "global", "global_http_proxy_exclusion_list", null)
        } else {
            writeSetting(serial, "设置系统代理", "global", "global_http_proxy_host", state.host)
            writeSetting(serial, "设置系统代理", "global", "global_http_proxy_port", state.port)
            writeSetting(serial, "设置系统代理", "global", "global_http_proxy_exclusion_list", state.exclusionList)
            writeSetting(serial, "设置系统代理", "global", "http_proxy", state.httpProxy)
        }
    }

    private suspend fun readAccessibility(serial: String): AccessibilityState {
        val services = setting(serial, "secure", "enabled_accessibility_services")
            ?.split(':')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        return AccessibilityState(services, setting(serial, "secure", "accessibility_enabled"))
    }

    private suspend fun writeAccessibility(serial: String, state: AccessibilityState) {
        writeSetting(serial, "写入无障碍服务", "secure", "enabled_accessibility_services", state.services.takeIf { it.isNotEmpty() }?.joinToString(":"))
        writeSetting(serial, "写入无障碍开关", "secure", "accessibility_enabled", state.enabled)
    }

    private suspend fun readMappings(forward: Boolean, serial: String): List<AdbMapping> {
        val command = if (forward) "forward" else "reverse"
        val result = adb.execute(listOf(command, "--list"))
        if (result is AdbResult.Failure) throw DeviceOperationException(adbFailure(serial, "读取 ADB 映射", result), result.kind)
        val output = (result as AdbResult.Success).text()
        return output.lineSequence().mapNotNull { line ->
            val parts = line.trim().split(Regex("\\s+"))
            if (parts.size < 3 || parts[0] != serial) null else AdbMapping(parts[1], parts[2])
        }.toList()
    }

    private fun AdbMapping.matches(target: String, after: String): Boolean =
        (first == target && second == after) || (first == after && second == target)

    private suspend fun setting(serial: String, namespace: String, key: String): String? {
        val output = shell(serial, "读取设置", "settings", "get", namespace, key).text().trim()
        return output.takeIf { it.isNotEmpty() && it != "null" }
    }

    private suspend fun writeSetting(serial: String, step: String, namespace: String, key: String, value: String?) {
        if (value == null) shell(serial, step, "settings", "delete", namespace, key)
        else shell(serial, step, "settings", "put", namespace, key, value)
    }

    private suspend fun shell(serial: String, step: String, vararg arguments: String): AdbResult.Success = when (val result = adb.shell(serial, arguments.toList())) {
        is AdbResult.Success -> result
        is AdbResult.Failure -> throw DeviceOperationException(adbFailure(serial, step, result), result.kind)
    }

    private suspend fun pidOf(serial: String, packageName: String): String? =
        (adb.shell(serial, listOf("pidof", packageName)) as? AdbResult.Success)?.text()?.trim()?.takeIf { it.isNotEmpty() }

    private fun adbFailure(serial: String, step: String, failure: AdbResult.Failure): String = when (failure.kind) {
        AdbFailureKind.DeviceNotFound, AdbFailureKind.DeviceOffline ->
            "无法连接模拟器 $serial（$step）：请确认模拟器已启动并允许 ADB 调试"
        AdbFailureKind.Unauthorized -> "模拟器 $serial 尚未授权 ADB 调试（$step）"
        else -> "设备操作失败（$step）：${failure.detail}"
    }

    private fun newRecord(serial: String, kind: DeviceRuleKind, target: String, before: String?, after: String?, note: String) = DeviceRuleRecord(
        id = UUID.randomUUID().toString(),
        atMillis = now(),
        serial = serial,
        kind = kind,
        target = target,
        before = before,
        after = after,
        note = note,
    )

    private fun report(mode: String, serial: String, heading: String, changes: List<RuleCleanupChange>): RuleCleanupReport {
        val changed = changes.count { it.action == REMOVED || it.action == RESTORED }
        val skipped = changes.count { it.action == SKIPPED }
        val summary = when {
            changes.isEmpty() -> "${heading}：未发现本项目残留的规则。"
            changed == 0 && skipped == 0 -> "${heading}：检查完成，未发现本项目残留的规则。"
            changed == 0 -> "${heading}：未清理规则，$skipped 项被保守跳过。"
            else -> "${heading}：已移除或还原 $changed 项规则" + if (skipped > 0) "，另有 $skipped 项被保守跳过。" else "。"
        }
        return RuleCleanupReport(mode, serial, summary + changes.joinToString("") { "\n· [${it.action}] ${it.target}：${it.detail}" }, changes)
    }

    private fun encode(state: ProxyState): String = json.encodeToString(state)
    private fun encode(state: AccessibilityState): String = json.encodeToString(state)
    private fun decodeProxy(text: String?): ProxyState? = text?.let { runCatching { json.decodeFromString<ProxyState>(it) }.getOrNull() }
    private fun decodeAccessibility(text: String?): AccessibilityState? = text?.let { runCatching { json.decodeFromString<AccessibilityState>(it) }.getOrNull() }

    companion object {
        const val AGENT_PACKAGE = "com.landosol.agent"
        const val AGENT_CONTROL_PORT = 7912
        private const val REMOVED = "已移除"
        private const val RESTORED = "已还原"
        private const val SKIPPED = "已跳过"
        private const val NOOP = "无需处理"
        private val json = Json { ignoreUnknownKeys = true }
        private val MAPPING_PORTS = PROJECT_PORTS

        private fun tcpPort(spec: String): Int? = spec.removePrefix("tcp:").takeIf { spec.startsWith("tcp:") }?.toIntOrNull()
    }
}
