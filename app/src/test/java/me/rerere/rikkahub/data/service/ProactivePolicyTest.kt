package me.rerere.rikkahub.data.service

import me.rerere.rikkahub.data.datastore.ProactiveMessageSetting
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class ProactivePolicyTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val setting = ProactiveMessageSetting(toolsOnEveryWakeup = false)
    private fun time(value: String) = Instant.parse(value).toEpochMilli()

    @Test fun `overnight active range includes midnight but excludes end`() {
        assertTrue(isProactiveActiveTime(setting, time("2026-09-19T16:30:00Z"), zone))
        assertFalse(isProactiveActiveTime(setting, time("2026-09-19T17:00:00Z"), zone))
        assertTrue(isProactiveActiveTime(setting, time("2026-09-19T00:00:00Z"), zone))
    }

    @Test fun `quiet time advances to local morning exactly`() {
        assertEquals(time("2026-09-20T00:00:00Z"), nextProactiveActiveTime(
            setting, time("2026-09-19T18:20:34Z"), zone,
        ))
    }

    @Test fun `same day active time preserves exact timestamp`() {
        val now = time("2026-09-19T04:25:34Z")
        assertEquals(now, nextProactiveActiveTime(setting, now, zone))
    }

    @Test fun `daytime range advances evening to next day`() {
        assertEquals(time("2026-09-20T01:00:00Z"), nextProactiveActiveTime(
            setting.copy(activeStartHour = 9, activeEndHour = 17), time("2026-09-19T12:00:00Z"), zone,
        ))
    }

    @Test fun `disabled and equal endpoints are all day`() {
        val now = time("2026-09-19T20:00:00Z")
        assertEquals(now, nextProactiveActiveTime(setting.copy(activeHoursEnabled = false), now, zone))
        assertEquals(now, nextProactiveActiveTime(setting.copy(activeStartHour = 8, activeEndHour = 8), now, zone))
    }

    @Test fun `tool tier has exact boundary and configurable endpoints`() {
        assertTrue(useFullProactiveTools(setting, 19))
        assertFalse(useFullProactiveTools(setting, 20))
        assertFalse(useFullProactiveTools(setting.copy(fullToolChancePercent = 0), 0))
        assertTrue(useFullProactiveTools(setting.copy(fullToolChancePercent = 100), 99))
    }

    @Test fun `default settings preserve tool frequency and keep timeline opt-in`() {
        val decoded = kotlinx.serialization.json.Json.decodeFromString<ProactiveMessageSetting>("{\"enabled\":true}")
        assertFalse(decoded.includeAppTimeline)
        assertFalse(decoded.allowProactiveAppUsage)
        assertEquals(20, decoded.fullToolChancePercent)
        assertFalse(decoded.toolsOnEveryWakeup)
        assertFalse(decoded.allowSilentActivity)
        assertTrue(useFullProactiveTools(decoded.copy(toolsOnEveryWakeup = true), 99))
        assertFalse(useFullProactiveTools(decoded.copy(toolsOnEveryWakeup = false), 99))
        assertEquals(40, decoded.globalPolicy.dailyModelTurnLimit)
        assertNull(decoded.backgroundMcpServerId)
    }

    @Test fun `legacy settings preserve budget and frequency`() {
        val legacyJson = """{"enabled":true,"toolsOnEveryWakeup":false,"globalPolicy":{"dailyModelTurnLimit":40}}"""
        val decoded = kotlinx.serialization.json.Json.decodeFromString<ProactiveMessageSetting>(legacyJson)
        val migrated = me.rerere.rikkahub.data.datastore.migrateLegacyProactiveMessageSetting(legacyJson, decoded)
        assertFalse(migrated.toolsOnEveryWakeup)
        assertEquals(40, migrated.globalPolicy.dailyModelTurnLimit)
        assertEquals(2, migrated.toolPolicyVersion)

        // Once migrated to toolPolicyVersion=2, an explicit user opt-out stays respected.
        val v2Json = """{"enabled":true,"toolsOnEveryWakeup":false,"toolPolicyVersion":2,"globalPolicy":{"dailyModelTurnLimit":40}}"""
        val v2Decoded = kotlinx.serialization.json.Json.decodeFromString<ProactiveMessageSetting>(v2Json)
        val v2Result = me.rerere.rikkahub.data.datastore.migrateLegacyProactiveMessageSetting(v2Json, v2Decoded)
        assertFalse(v2Result.toolsOnEveryWakeup)
        assertEquals(40, v2Result.globalPolicy.dailyModelTurnLimit)
    }

    @Test fun `background tools preserve approval and foreground boundaries`() {
        for (blocked in listOf("ask_user", "request_voice_call", "verify_fingerprint", "tap", "take_screenshot",
            "ssh_exec", "app_lock", "read_sms", "set_torch", "camera_capture", "share")) {
            assertFalse(blocked, canExecuteProactiveTool(blocked))
        }
        for (blocked in listOf("generate_image", "text_to_speech", "mcp_0123456789abcdef_share", "plg_0123456789abcdef_tap")) {
            assertFalse(blocked, canExecuteProactiveTool(blocked))
        }
        assertFalse(backgroundApprovalAllows(true, false, false))
        assertFalse(backgroundApprovalAllows(false, true, false))
        assertTrue(backgroundApprovalAllows(false, false, false))
        for (allowed in listOf("get_app_usage", "memory_tool", "local_moments_list", "schedule_proactive_wakeup", "activity_history")) {
            assertTrue(allowed, canExecuteProactiveTool(allowed))
        }
    }
}
