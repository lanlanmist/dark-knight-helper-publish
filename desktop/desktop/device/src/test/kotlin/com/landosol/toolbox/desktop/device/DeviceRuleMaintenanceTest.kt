package com.landosol.toolbox.desktop.device

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DeviceRuleMaintenanceTest {
    @get:Rule val directory = TemporaryFolder()

    private class RuleFakeAdb : AdbExecutor {
        override val executable = "adb"
        val global = mutableMapOf<String, String>()
        val secure = mutableMapOf<String, String>()
        val forwards = mutableListOf<Triple<String, String, String>>()
        val reverses = mutableListOf<Triple<String, String, String>>()
        val running = mutableSetOf<String>()

        override suspend fun execute(arguments: List<String>, serial: String?, timeoutMillis: Long, screenshot: Boolean): AdbResult = when {
            arguments == listOf("forward", "--list") -> success(forwards.joinToString("\n") { "${it.first} ${it.second} ${it.third}" })
            arguments == listOf("reverse", "--list") -> success(reverses.joinToString("\n") { "${it.first} ${it.second} ${it.third}" })
            arguments.size == 3 && arguments[0] == "forward" && arguments[1] == "--remove" -> {
                val target = checkNotNull(serial)
                forwards.removeAll { it.first == target && it.second == arguments[2] }
                success("")
            }
            arguments.size == 3 && arguments[0] == "reverse" && arguments[1] == "--remove" -> {
                val target = checkNotNull(serial)
                reverses.removeAll { it.first == target && it.second == arguments[2] }
                success("")
            }
            arguments.size == 3 && arguments[0] == "forward" && arguments[1].startsWith("tcp:") -> {
                val target = checkNotNull(serial)
                forwards.removeAll { it.first == target && it.second == arguments[1] }
                forwards += Triple(target, arguments[1], arguments[2])
                success("")
            }
            arguments.size == 3 && arguments[0] == "reverse" && arguments[1].startsWith("tcp:") -> {
                val target = checkNotNull(serial)
                reverses.removeAll { it.first == target && it.second == arguments[1] }
                reverses += Triple(target, arguments[1], arguments[2])
                success("")
            }
            else -> error("unexpected execute: $arguments serial=$serial")
        }

        override suspend fun shell(serial: String, arguments: List<String>, timeoutMillis: Long): AdbResult = when {
            arguments.size == 4 && arguments[0] == "settings" && arguments[1] == "get" -> {
                val map = settingsMap(arguments[2])
                success(map[arguments[3]] ?: "null")
            }
            arguments.size == 5 && arguments[0] == "settings" && arguments[1] == "put" -> {
                settingsMap(arguments[2])[arguments[3]] = arguments[4]
                success("")
            }
            arguments.size == 4 && arguments[0] == "settings" && arguments[1] == "delete" -> {
                settingsMap(arguments[2]).remove(arguments[3])
                success("")
            }
            arguments.size == 3 && arguments[0] == "am" && arguments[1] == "force-stop" -> {
                running.remove(arguments[2])
                success("")
            }
            arguments == listOf("pidof", "com.landosol.agent") ->
                if ("com.landosol.agent" in running) success("1234\n") else AdbResult.Failure(AdbFailureKind.NonZeroExit, "adb 退出码 1")
            else -> error("unexpected shell: $arguments")
        }

        private fun settingsMap(namespace: String): MutableMap<String, String> = when (namespace) {
            "global" -> global
            "secure" -> secure
            else -> error("unexpected namespace: $namespace")
        }

        override fun close() = Unit
        companion object { fun success(text: String) = AdbResult.Success(0, text.toByteArray(Charsets.UTF_8), "") }
    }

    @Test fun journaledSystemProxyRestoresPreviousStateAndRecordsResolved() = runBlocking {
        val adb = RuleFakeAdb()
        adb.global["http_proxy"] = "192.168.1.2:3128"
        adb.global["global_http_proxy_host"] = "192.168.1.2"
        adb.global["global_http_proxy_port"] = "3128"
        val journal = DeviceRuleJournal(directory.root.toPath())
        val maintenance = DeviceRuleMaintenance(adb, journal) { 1_700_000_000_000 }
        try {
            maintenance.applySystemProxy("serial-1", "10.0.2.2", 8888, note = "MITM")
            fail("foreign system proxy must not be replaced silently")
        } catch (failure: DeviceOperationException) {
            assertTrue(failure.message!!.contains("未覆盖以保护其他应用"))
        }
        assertTrue(journal.read().isEmpty())
        maintenance.applySystemProxy("serial-1", "10.0.2.2", 8888, allowReplace = true, note = "MITM")
        assertEquals("10.0.2.2:8888", adb.global["http_proxy"])
        assertEquals("10.0.2.2", adb.global["global_http_proxy_host"])
        assertEquals("8888", adb.global["global_http_proxy_port"])
        val records = DeviceRuleJournal(directory.root.toPath()).read()
        assertEquals(1, records.size)
        assertEquals(DeviceRuleKind.SYSTEM_PROXY, records.single().kind)
        assertNull(records.single().resolvedAtMillis)
        val report = maintenance.cleanByJournal("serial-1")
        assertEquals("192.168.1.2:3128", adb.global["http_proxy"])
        assertEquals("192.168.1.2", adb.global["global_http_proxy_host"])
        assertEquals("3128", adb.global["global_http_proxy_port"])
        assertTrue(report.message.contains("已还原"))
        assertNotNull(journal.read().single().resolvedAtMillis)
        assertTrue(maintenance.cleanByJournal("serial-1").message.contains("没有待清理"))
    }

    @Test fun journaledSystemProxyClearsAllKeysWhenNothingWasSetBefore() = runBlocking {
        val adb = RuleFakeAdb()
        val journal = DeviceRuleJournal(directory.root.toPath())
        val maintenance = DeviceRuleMaintenance(adb, journal) { 1000 }
        maintenance.applySystemProxy("serial-1", "10.0.2.2", 8888)
        val report = maintenance.cleanByJournal("serial-1")
        assertTrue(adb.global.isEmpty())
        assertTrue(report.message.contains("已清除系统代理 10.0.2.2:8888"))
    }

    @Test fun journalCleanupSkipsRulesChangedBySomeoneElse() = runBlocking {
        val adb = RuleFakeAdb()
        val journal = DeviceRuleJournal(directory.root.toPath())
        val maintenance = DeviceRuleMaintenance(adb, journal) { 1000 }
        maintenance.applySystemProxy("serial-1", "10.0.2.2", 8888)
        adb.global["http_proxy"] = "10.0.2.2:8080"
        adb.global["global_http_proxy_port"] = "8080"
        val report = maintenance.cleanByJournal("serial-1")
        assertEquals("10.0.2.2:8080", adb.global["http_proxy"])
        assertTrue(report.message.contains("已跳过"))
        assertNotNull(journal.read().single().resolvedAtMillis)
    }

    @Test fun journaledMappingsAndAccessibilityRoundTripWithoutTouchingOtherEntries() = runBlocking {
        val adb = RuleFakeAdb()
        adb.forwards += Triple("serial-1", "tcp:5555", "tcp:5555")
        adb.reverses += Triple("serial-1", "tcp:3000", "tcp:3000")
        adb.secure["enabled_accessibility_services"] = "com.other/com.other.Service"
        adb.secure["accessibility_enabled"] = "1"
        val journal = DeviceRuleJournal(directory.root.toPath())
        val maintenance = DeviceRuleMaintenance(adb, journal) { 2000 }
        maintenance.forward("serial-1", 7912, 7912)
        maintenance.reverse("serial-1", 9999, 9999)
        maintenance.enableAccessibilityService("serial-1", "com.landosol.agent/com.landosol.agent.AgentAccessibilityService")
        assertEquals(2, adb.forwards.size)
        assertEquals(2, adb.reverses.size)
        assertEquals("com.other/com.other.Service:com.landosol.agent/com.landosol.agent.AgentAccessibilityService",
            adb.secure["enabled_accessibility_services"])
        val report = maintenance.cleanByJournal("serial-1")
        assertEquals(listOf(Triple("serial-1", "tcp:5555", "tcp:5555")), adb.forwards)
        assertEquals(listOf(Triple("serial-1", "tcp:3000", "tcp:3000")), adb.reverses)
        assertEquals("com.other/com.other.Service", adb.secure["enabled_accessibility_services"])
        assertEquals("1", adb.secure["accessibility_enabled"])
        assertEquals(3, report.changes.size)
        assertTrue(report.changes.all { it.action == "已还原" })
    }

    @Test fun journaledAccessibilityWithoutPreviousStateDeletesKeys() = runBlocking {
        val adb = RuleFakeAdb()
        val journal = DeviceRuleJournal(directory.root.toPath())
        val maintenance = DeviceRuleMaintenance(adb, journal) { 3000 }
        maintenance.enableAccessibilityService("serial-1", "com.landosol.agent/com.landosol.agent.AgentAccessibilityService")
        assertEquals("1", adb.secure["accessibility_enabled"])
        maintenance.cleanByJournal("serial-1")
        assertNull(adb.secure["enabled_accessibility_services"])
        assertNull(adb.secure["accessibility_enabled"])
    }

    @Test fun addingMappingRefusesToOverwriteDifferentExistingMapping() = runBlocking {
        val adb = RuleFakeAdb()
        adb.forwards += Triple("serial-1", "tcp:7912", "tcp:5555")
        val maintenance = DeviceRuleMaintenance(adb, DeviceRuleJournal(directory.root.toPath())) { 3500 }
        try {
            maintenance.forward("serial-1", 7912, 7912)
            fail("different existing forward must not be overwritten")
        } catch (failure: IllegalStateException) {
            assertTrue(failure.message!!.contains("未覆盖"))
        }
        assertEquals(listOf(Triple("serial-1", "tcp:7912", "tcp:5555")), adb.forwards)
    }

    @Test fun forceCleanRemovesOnlyProjectFingerprintsAndKeepsOtherApplications() = runBlocking {
        val adb = RuleFakeAdb()
        adb.global["http_proxy"] = "10.0.2.2:8888"
        adb.global["global_http_proxy_host"] = "10.0.2.2"
        adb.global["global_http_proxy_port"] = "8888"
        adb.global["global_http_proxy_exclusion_list"] = "localhost"
        adb.forwards += Triple("serial-1", "tcp:7912", "tcp:7912")
        adb.forwards += Triple("serial-1", "tcp:45678", "tcp:7912")
        adb.forwards += Triple("serial-1", "tcp:5555", "tcp:5555")
        adb.forwards += Triple("other", "tcp:7912", "tcp:7912")
        adb.reverses += Triple("serial-1", "tcp:9999", "tcp:9999")
        adb.reverses += Triple("serial-1", "tcp:19991", "tcp:19991")
        adb.reverses += Triple("serial-1", "tcp:3000", "tcp:3000")
        adb.reverses += Triple("other", "tcp:9999", "tcp:9999")
        adb.secure["enabled_accessibility_services"] =
            "com.landosol.agent/com.landosol.agent.AgentAccessibilityService:com.android.talkback/com.android.talkback.TalkBackService"
        adb.secure["accessibility_enabled"] = "1"
        adb.running += "com.landosol.agent"
        val maintenance = DeviceRuleMaintenance(adb, DeviceRuleJournal(directory.root.toPath())) { 4000 }
        val report = maintenance.forceClean("serial-1")
        assertTrue(adb.global.isEmpty())
        assertEquals(listOf(Triple("serial-1", "tcp:5555", "tcp:5555"), Triple("other", "tcp:7912", "tcp:7912")), adb.forwards)
        assertEquals(listOf(Triple("serial-1", "tcp:3000", "tcp:3000"), Triple("other", "tcp:9999", "tcp:9999")), adb.reverses)
        assertEquals("com.android.talkback/com.android.talkback.TalkBackService", adb.secure["enabled_accessibility_services"])
        assertEquals("1", adb.secure["accessibility_enabled"])
        assertFalse("com.landosol.agent" in adb.running)
        assertEquals(7, report.changes.size)
        assertTrue(report.message.contains("提示"))
        assertTrue(report.message.contains("重启"))
    }

    @Test fun forceCleanLeavesForeignSystemProxyAndOtherServicesAlone() = runBlocking {
        val adb = RuleFakeAdb()
        adb.global["http_proxy"] = "10.0.2.2:8080"
        adb.global["global_http_proxy_host"] = "10.0.2.2"
        adb.global["global_http_proxy_port"] = "8080"
        adb.secure["enabled_accessibility_services"] = "com.android.talkback/com.android.talkback.TalkBackService"
        adb.secure["accessibility_enabled"] = "1"
        val maintenance = DeviceRuleMaintenance(adb, DeviceRuleJournal(directory.root.toPath())) { 5000 }
        val report = maintenance.forceClean("serial-1")
        assertEquals("10.0.2.2:8080", adb.global["http_proxy"])
        assertEquals("8080", adb.global["global_http_proxy_port"])
        assertEquals("com.android.talkback/com.android.talkback.TalkBackService", adb.secure["enabled_accessibility_services"])
        assertEquals(1, report.changes.size)
        assertEquals("已跳过", report.changes.single().action)
        assertTrue(report.message.contains("非本项目代理"))
        assertFalse(report.message.contains("重启"))
    }

    @Test fun forceCleanDisablesAccessibilityWhenOnlyProjectServiceWasBound() = runBlocking {
        val adb = RuleFakeAdb()
        adb.secure["enabled_accessibility_services"] = "com.landosol.agent/com.landosol.agent.AgentAccessibilityService"
        adb.secure["accessibility_enabled"] = "1"
        val maintenance = DeviceRuleMaintenance(adb, DeviceRuleJournal(directory.root.toPath())) { 6000 }
        val report = maintenance.forceClean("serial-1")
        assertNull(adb.secure["enabled_accessibility_services"])
        assertEquals("0", adb.secure["accessibility_enabled"])
        assertEquals(1, report.changes.size)
        assertEquals("已移除", report.changes.single().action)
    }

    @Test fun forceCleanOnCleanDeviceChangesNothing() = runBlocking {
        val adb = RuleFakeAdb()
        val maintenance = DeviceRuleMaintenance(adb, DeviceRuleJournal(directory.root.toPath())) { 7000 }
        val report = maintenance.forceClean("serial-1")
        assertTrue(report.changes.isEmpty())
        assertTrue(report.message.contains("未发现本项目残留"))
        assertTrue(adb.global.isEmpty() && adb.secure.isEmpty() && adb.forwards.isEmpty() && adb.reverses.isEmpty())
    }
}
