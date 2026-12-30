package com.landosol.toolbox.labyrinth

import com.landosol.toolbox.protocol.labyrinth.ClearedDifficulty
import com.landosol.toolbox.protocol.labyrinth.LabyrinthMapNode
import com.landosol.toolbox.protocol.labyrinth.LabyrinthOpeningRelicState
import com.landosol.toolbox.protocol.labyrinth.LabyrinthRoute
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.nio.file.Files
import java.nio.file.Path

/**
 * 台服（So-net）MITM 抓包解析结果，只包含服务端 `labyrinth/enter` / `labyrinth/resume` / `labyrinth/top`
 * 的响应体（`data_headers` 登录标识一律丢弃）。`enter_id` 与 `map_list` 来自 enter/resume，
 * enhance/cleared 来自 top。
 *
 * 注意：抓包里 top 的 `guild_id`/`difficulty` 可能来自切换公会之前（实测 top.guild_id=1 而 enter 请求是
 * guild_id=2）。页面手动选择时默认以页面为准，[TwLabyrinthCapture.topGuildId]/[TwLabyrinthCapture.topDifficulty]
 * 只作缺省回退；导入本局抓包（`preferCaptureGuild = true`）时公会以抓包的 top.guild_id 为准，
 * 缺失才回退到页面选择。
 */
data class TwLabyrinthCapture(
    val enterId: Long,
    val map: List<LabyrinthMapNode>,
    val topGuildId: Int?,
    val topDifficulty: Int?,
    val enhanceNodeIds: Set<Int>?,
    val clearedDifficulties: List<ClearedDifficulty>,
    val currentBlockId: Long?,
    val sources: List<String>,
)

/**
 * 读取代理固化的抓包 JSON。支持三种形态：
 * - 完整信封 `{data_headers:{…}, data:{…}}`（MITM 原样保存）
 * - 裸 `data` 对象（只有 map_list 或只有 labyrinth_enhance_node_list 等）
 * - 组合文件（例如 `{"enter":{…},"top":{…}}`，会递归查找）
 *
 * 目录输入时按文件修改时间升序、其次按文件名升序处理，后读到的数据覆盖先前的同名字段。
 */
object TwLabyrinthCaptureParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(target: Path): TwLabyrinthCapture = parse(resolveFiles(target))

    fun resolveFiles(target: Path): List<Path> {
        require(Files.exists(target)) { "抓包路径不存在：$target" }
        if (Files.isDirectory(target)) {
            val files = Files.list(target).use { stream ->
                stream.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".json", ignoreCase = true) }
                    .toList()
            }
            require(files.isNotEmpty()) { "目录中没有 JSON 抓包文件：$target" }
            return files.sortedWith(
                compareBy<Path>({ Files.getLastModifiedTime(it).toMillis() }, { it.fileName.toString() }),
            )
        }
        require(Files.isRegularFile(target)) { "抓包路径不是文件或目录：$target" }
        return listOf(target)
    }

    fun parse(files: List<Path>): TwLabyrinthCapture {
        require(files.isNotEmpty()) { "没有可读取的抓包文件" }
        var enterId: Long? = null
        var map: List<LabyrinthMapNode>? = null
        var topGuildId: Int? = null
        var topDifficulty: Int? = null
        var enhanceNodeIds: Set<Int>? = null
        var clearedDifficulties: List<ClearedDifficulty> = emptyList()
        var currentBlockId: Long? = null
        val sources = mutableListOf<String>()

        for (file in files) {
            val text = try {
                Files.readString(file)
            } catch (failure: Exception) {
                throw IllegalArgumentException("无法读取抓包文件 ${file.fileName}：${failure.message ?: "IO 错误"}")
            }
            val root = runCatching { json.parseToJsonElement(text) }.getOrNull() ?: continue
            val snapshots = mutableListOf<JsonObject>()
            collectSnapshots(root, snapshots)
            if (snapshots.isEmpty()) continue
            sources += file.fileName.toString()
            for (snapshot in snapshots) {
                snapshot.long("enter_id")?.takeIf { it > 0 }?.let { enterId = it }
                if ("map_list" in snapshot) {
                    val nodes = parseNodes(snapshot["map_list"] as? JsonArray
                        ?: throw IllegalArgumentException("map_list 不是数组（${file.fileName}）"))
                    map = nodes
                    snapshot.long("block_id")?.takeIf { it > 0 }?.let { currentBlockId = it }
                    snapshot.long("guild_id")?.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.let { topGuildId = it.toInt() }
                }
                if ("labyrinth_enhance_node_list" in snapshot) {
                    parseEnhanceNodeIds(snapshot["labyrinth_enhance_node_list"])?.let { enhanceNodeIds = it }
                }
                if ("labyrinth_enhance_node_list" in snapshot || "guild_cleared_difficulty_list" in snapshot) {
                    snapshot.long("guild_id")?.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.let { topGuildId = it.toInt() }
                    snapshot.long("difficulty")?.takeIf { it > 0 }?.let { topDifficulty = it.toInt() }
                }
                if ("guild_cleared_difficulty_list" in snapshot) {
                    val parsed = parseClearedDifficulties(snapshot["guild_cleared_difficulty_list"])
                    if (parsed.isNotEmpty()) clearedDifficulties = parsed
                }
            }
        }

        if (sources.isEmpty()) {
            throw IllegalArgumentException("未在所选路径中找到黎明界抓包数据（需要包含 labyrinth/enter 的 enter_id 与 map_list）")
        }
        val resolvedEnterId = enterId
            ?: throw IllegalArgumentException("抓包中缺少 enter_id：请抓取 labyrinth/enter（或带 enter_id 的 resume）响应")
        val resolvedMap = map
            ?: throw IllegalArgumentException("抓包中缺少 map_list：请抓取 labyrinth/enter 或 labyrinth/resume 响应")
        if (resolvedMap.isEmpty()) throw IllegalArgumentException("抓包中的 map_list 为空")
        return TwLabyrinthCapture(
            enterId = resolvedEnterId,
            map = resolvedMap,
            topGuildId = topGuildId,
            topDifficulty = topDifficulty,
            enhanceNodeIds = enhanceNodeIds,
            clearedDifficulties = clearedDifficulties,
            currentBlockId = currentBlockId,
            sources = sources,
        )
    }

    private fun collectSnapshots(element: JsonElement, out: MutableList<JsonObject>) {
        when (element) {
            is JsonObject -> {
                if (element.looksLikeLabyrinthSnapshot()) {
                    out += element
                    return
                }
                element.values.forEach { collectSnapshots(it, out) }
            }
            is JsonArray -> element.forEach { collectSnapshots(it, out) }
            else -> Unit
        }
    }

    private fun JsonObject.looksLikeLabyrinthSnapshot(): Boolean =
        "map_list" in this || "enter_id" in this || "labyrinth_enhance_node_list" in this ||
            "guild_cleared_difficulty_list" in this

    private fun parseNodes(array: JsonArray): List<LabyrinthMapNode> {
        data class RawNode(val node: LabyrinthMapNode, val explicitAreaLast: Boolean?)

        val raws = array.map { element ->
            val obj = element as? JsonObject ?: throw IllegalArgumentException("map_list 含有非对象节点")
            val blockId = obj.long("block_id") ?: throw IllegalArgumentException("map_list 节点缺少 block_id")
            val area = obj.long("area")?.toInt() ?: throw IllegalArgumentException("节点 $blockId 缺少 area")
            val nextBlockIds = (obj["next_block_id_list"] as? JsonArray)
                ?.mapNotNull { it.asLongOrNull() }
                ?: emptyList()
            val explicitAreaLast = (obj["is_area_last_point"] ?: obj["IsAreaLastPoint"]).asBooleanOrNull()
            RawNode(
                node = LabyrinthMapNode(
                    area = area,
                    column = obj.long("column")?.toInt() ?: 0,
                    row = obj.long("row")?.toInt() ?: 0,
                    blockId = blockId,
                    blockType = obj.long("block_type")?.toInt() ?: 0,
                    questId = obj.long("quest_id")?.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt(),
                    nextBlockIds = nextBlockIds,
                    isAreaLastPoint = explicitAreaLast ?: false,
                ),
                explicitAreaLast = explicitAreaLast,
            )
        }
        require(raws.map { it.node.blockId }.distinct().size == raws.size) { "map_list 包含重复的 block_id" }
        val areaById = raws.associate { it.node.blockId to it.node.area }
        return raws.map { raw ->
            val node = raw.node
            // 台服 enter 的节点没有 IsAreaLastPoint 字段；当后继为空或指向下一区域时它就是本区末尾。
            val inferredAreaLast = node.nextBlockIds.isEmpty() || node.nextBlockIds.any { nextId ->
                areaById[nextId]?.let { it != node.area } ?: true
            }
            node.copy(isAreaLastPoint = raw.explicitAreaLast ?: inferredAreaLast)
        }
    }

    private fun parseEnhanceNodeIds(value: JsonElement?): Set<Int>? {
        val array = value as? JsonArray ?: return null
        val result = linkedSetOf<Int>()
        for (element in array) {
            val id = element.asLongOrNull()?.takeIf { it in 1..Int.MAX_VALUE.toLong() } ?: return null
            result += id.toInt()
        }
        return result
    }

    private fun parseClearedDifficulties(value: JsonElement?): List<ClearedDifficulty> {
        val array = value as? JsonArray ?: return emptyList()
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val guildId = obj.long("guild_id")?.toInt() ?: return@mapNotNull null
            val difficulty = obj.long("difficulty")?.toInt() ?: return@mapNotNull null
            ClearedDifficulty(guildId, difficulty)
        }
    }

    private fun JsonObject.long(key: String): Long? = this[key].asLongOrNull()

    private fun JsonElement?.asLongOrNull(): Long? {
        val primitive = this as? JsonPrimitive ?: return null
        if (primitive.isString) return primitive.content.trim().toLongOrNull()
        return primitive.longOrNull ?: primitive.doubleOrNull?.takeIf { it % 1.0 == 0.0 }?.toLong()
    }

    private fun JsonElement?.asBooleanOrNull(): Boolean? {
        val primitive = this as? JsonPrimitive ?: return null
        if (primitive.isString) return when (primitive.content.trim().lowercase()) {
            "true", "1" -> true
            "false", "0" -> false
            else -> null
        }
        return primitive.booleanOrNull ?: primitive.longOrNull?.let { it != 0L }
    }
}

sealed interface TwLabyrinthCaptureEvaluation {
    data class Target(
        val capture: TwLabyrinthCapture,
        val route: LabyrinthRoute,
        val guildId: Int,
        val difficulty: Int,
        val message: String,
    ) : TwLabyrinthCaptureEvaluation

    data class NotTarget(
        val capture: TwLabyrinthCapture,
        val guildId: Int,
        val difficulty: Int,
        val message: String,
    ) : TwLabyrinthCaptureEvaluation

    /** 解析失败或评估配置不可用；调用方不得覆盖已有路线/检查点。 */
    data class Invalid(
        val message: String,
    ) : TwLabyrinthCaptureEvaluation
}

class TwLabyrinthCaptureImporter(
    private val matcher: LabyrinthOpeningRouteMatcher = LabyrinthOpeningRouteMatcher(),
) {
    fun evaluate(
        path: Path,
        policy: LabyrinthRoutePolicy,
        guildId: Int,
        difficulty: Int,
        checkCancelled: (() -> Unit)? = null,
        preferCaptureGuild: Boolean = false,
    ): TwLabyrinthCaptureEvaluation {
        val capture = try {
            TwLabyrinthCaptureParser.parse(path)
        } catch (failure: IllegalArgumentException) {
            return TwLabyrinthCaptureEvaluation.Invalid(failure.message ?: "抓包无法解析")
        } catch (failure: Exception) {
            return TwLabyrinthCaptureEvaluation.Invalid("读取抓包失败：${failure.message ?: failure.javaClass.simpleName}")
        }
        return evaluate(capture, policy, guildId, difficulty, checkCancelled, preferCaptureGuild)
    }

    fun evaluate(
        capture: TwLabyrinthCapture,
        policy: LabyrinthRoutePolicy,
        guildId: Int,
        difficulty: Int,
        checkCancelled: (() -> Unit)? = null,
        preferCaptureGuild: Boolean = false,
    ): TwLabyrinthCaptureEvaluation {
        val effectiveGuildId = (if (preferCaptureGuild) {
            capture.topGuildId ?: guildId.takeIf { it > 0 }
        } else {
            guildId.takeIf { it > 0 } ?: capture.topGuildId
        }) ?: return TwLabyrinthCaptureEvaluation.Invalid("缺少公会信息：请在页面选择公会，或让抓包包含 labyrinth/top")
        if (LabyrinthRerollOptions.guilds.none { it.guildId == effectiveGuildId }) {
            return TwLabyrinthCaptureEvaluation.Invalid("公会 $effectiveGuildId 不在可选范围内")
        }
        val effectiveDifficulty = difficulty.takeIf { it > 0 } ?: capture.topDifficulty
            ?: return TwLabyrinthCaptureEvaluation.Invalid("缺少难度信息：请在页面选择难度，或让抓包包含 labyrinth/top")
        if (effectiveDifficulty !in 1..LabyrinthRerollOptions.TW_MAX_DIFFICULTY) {
            return TwLabyrinthCaptureEvaluation.Invalid(
                "难度 $effectiveDifficulty 超出范围 1..${LabyrinthRerollOptions.TW_MAX_DIFFICULTY}",
            )
        }
        if (capture.map.isEmpty()) return TwLabyrinthCaptureEvaluation.Invalid("抓包地图没有节点")
        val search = matcher.search(
            enterId = capture.enterId,
            nodes = capture.map,
            difficulty = effectiveDifficulty,
            policy = policy,
            currentBlockId = capture.currentBlockId,
            guildId = effectiveGuildId,
            enhanceNodeIds = capture.enhanceNodeIds,
            checkCancelled = checkCancelled,
        )
        return when (search) {
            is RouteSearchResult.Found -> {
                val route = search.route.copy(
                    openingRelics = LabyrinthOpeningRelicState(effectiveGuildId, capture.enhanceNodeIds),
                )
                TwLabyrinthCaptureEvaluation.Target(
                    capture = capture,
                    route = route,
                    guildId = effectiveGuildId,
                    difficulty = effectiveDifficulty,
                    message = "抓包开局符合目标路线（Enter ID 尾号 ${capture.enterId % 10_000}）",
                )
            }

            RouteSearchResult.NoRoute -> TwLabyrinthCaptureEvaluation.NotTarget(
                capture = capture,
                guildId = effectiveGuildId,
                difficulty = effectiveDifficulty,
                message = "抓包开局不符合当前路线条件（未匹配到满足筛选条件的路线）",
            )

            is RouteSearchResult.Rejected -> if (search.fatal) {
                TwLabyrinthCaptureEvaluation.Invalid(search.message)
            } else {
                TwLabyrinthCaptureEvaluation.NotTarget(
                    capture = capture,
                    guildId = effectiveGuildId,
                    difficulty = effectiveDifficulty,
                    message = search.message,
                )
            }
        }
    }
}

data class TwLabyrinthCaptureImportReceipt(
    val verdict: LabyrinthRouteVerdict,
    val enterId: Long,
    val guildId: Int,
    val difficulty: Int,
    val routeBlockIds: List<Long>,
    val message: String,
    val currentBlockId: Long?,
    val clearedDifficulties: List<ClearedDifficulty>,
)

/** 单次抓包导入要落库的路线与游标。 */
internal data class TwLabyrinthCaptureResumePlan(
    val route: LabyrinthRoute,
    val currentBlockId: Long?,
)

/**
 * 解析抓包导入应落库的路线与游标。
 *
 * 同一 enterId 的中途重新导入不得抹掉进度：若库里已有同 enterId 且带游标的路线，保留已落盘路线
 * （可能含动态重规划后的续行）与游标，只有当新抓包在同一路线上报告了更靠后的节点时才推进游标。
 * 节点会话要求起始节点必须位于选定路线中（`LabyrinthNodeSession.initialize`），因此游标必须
 * 存在于落库路线节点里。不同 enterId、尚未推进的旧路线、或旧路线节点已不在新地图中时，回退到
 * 新评估路线，此时旧游标也仅在仍位于新路线时保留。
 */
internal fun resolveTwLabyrinthCaptureResumePlan(
    captureBlockId: Long?,
    previousRoute: LabyrinthRouteJson?,
    enterId: Long,
    freshRoute: LabyrinthRoute,
    freshMap: List<LabyrinthMapNode>,
): TwLabyrinthCaptureResumePlan {
    val previous = previousRoute?.takeIf { route ->
        route.enterId == enterId && route.currentBlockId != null && route.currentBlockId in route.blockIds
    }
    if (previous != null) {
        val previousBlockIds = previous.blockIds
        val mapIds = freshMap.asSequence().map(LabyrinthMapNode::blockId).toHashSet()
        if (previousBlockIds.isNotEmpty() && previousBlockIds.all(mapIds::contains)) {
            return TwLabyrinthCaptureResumePlan(
                route = previous.toLabyrinthRoute().copy(openingRelics = freshRoute.openingRelics),
                currentBlockId = latestCursorOnRoute(previousBlockIds, previous.currentBlockId, captureBlockId),
            )
        }
    }
    val freshBlockIds = freshRoute.blockIds
    val cursor = if (previous != null) {
        latestCursorOnRoute(freshBlockIds, previous.currentBlockId, captureBlockId)
    } else {
        captureBlockId?.takeIf { it in freshBlockIds }
    }
    return TwLabyrinthCaptureResumePlan(route = freshRoute, currentBlockId = cursor)
}

/** 在路线节点顺序上取最靠后的有效游标。 */
private fun latestCursorOnRoute(routeBlockIds: List<Long>, vararg cursors: Long?): Long? =
    cursors.asSequence()
        .filterNotNull()
        .mapNotNull { cursor ->
            routeBlockIds.indexOf(cursor).takeIf { it >= 0 }?.let { index -> index to cursor }
        }
        .maxByOrNull { it.first }
        ?.second

/**
 * 将台服抓包评估结果落到与联网读取相同的持久化契约：
 * TARGET → 保存路线 + TARGET 检查点（执行门禁 `validateLabyrinthExecution` 可放行）；
 * NOT_TARGET → 只写 NOT_TARGET 检查点；Invalid → 不写库并返回 null。
 */
suspend fun persistTwLabyrinthCaptureEvaluation(
    accountId: Long,
    evaluation: TwLabyrinthCaptureEvaluation,
    policy: LabyrinthRoutePolicy,
    routeStore: LabyrinthRouteStore,
    checkpointStore: LabyrinthRerollCheckpointStore,
    previousCheckpoint: LabyrinthRerollCheckpoint? = null,
    previousRoute: LabyrinthRouteJson? = null,
    now: Long = System.currentTimeMillis(),
): TwLabyrinthCaptureImportReceipt? = when (evaluation) {
    is TwLabyrinthCaptureEvaluation.Invalid -> null

    is TwLabyrinthCaptureEvaluation.Target -> {
        val capture = evaluation.capture
        val attempt = previousCheckpoint?.takeIf { it.enterId == capture.enterId }?.attempt ?: 0
        val resume = resolveTwLabyrinthCaptureResumePlan(
            captureBlockId = capture.currentBlockId,
            previousRoute = previousRoute,
            enterId = capture.enterId,
            freshRoute = evaluation.route,
            freshMap = capture.map,
        )
        routeStore.save(
            config = LabyrinthRerollConfig(
                accountId = accountId,
                guildId = evaluation.guildId,
                difficulty = evaluation.difficulty,
                maxAttempts = 1,
                retireExisting = false,
                routePolicy = policy,
            ),
            route = resume.route,
            attempt = attempt,
            allNodes = capture.map,
            currentBlockId = resume.currentBlockId,
        )
        val message = evaluation.message
        checkpointStore.save(
            LabyrinthRerollCheckpoint(
                accountId = accountId,
                attempt = attempt,
                enterId = capture.enterId,
                guildId = evaluation.guildId,
                difficulty = evaluation.difficulty,
                policy = policy,
                verdict = LabyrinthRouteVerdict.TARGET,
                message = message,
                updatedAt = now,
            ),
        )
        TwLabyrinthCaptureImportReceipt(
            verdict = LabyrinthRouteVerdict.TARGET,
            enterId = capture.enterId,
            guildId = evaluation.guildId,
            difficulty = evaluation.difficulty,
            routeBlockIds = resume.route.blockIds,
            message = message,
            currentBlockId = resume.currentBlockId,
            clearedDifficulties = capture.clearedDifficulties,
        )
    }

    is TwLabyrinthCaptureEvaluation.NotTarget -> {
        val capture = evaluation.capture
        val attempt = previousCheckpoint?.takeIf { it.enterId == capture.enterId }?.attempt ?: 0
        checkpointStore.save(
            LabyrinthRerollCheckpoint(
                accountId = accountId,
                attempt = attempt,
                enterId = capture.enterId,
                guildId = evaluation.guildId,
                difficulty = evaluation.difficulty,
                policy = policy,
                verdict = LabyrinthRouteVerdict.NOT_TARGET,
                message = evaluation.message,
                updatedAt = now,
            ),
        )
        TwLabyrinthCaptureImportReceipt(
            verdict = LabyrinthRouteVerdict.NOT_TARGET,
            enterId = capture.enterId,
            guildId = evaluation.guildId,
            difficulty = evaluation.difficulty,
            routeBlockIds = emptyList(),
            message = evaluation.message,
            currentBlockId = capture.currentBlockId,
            clearedDifficulties = capture.clearedDifficulties,
        )
    }
}
