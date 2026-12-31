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

    @Test fun `default settings enable full tools and keep timeline opt-in`() {
        val decoded = kotlinx.serialization.json.Json.decodeFromString<ProactiveMessageSetting>("{\"enabled\":true}")
        assertFalse(decoded.includeAppTimeline)
        assertFalse(decoded.allowProactiveAppUsage)
        assertEquals(20, decoded.fullToolChancePercent)
        assertTrue(decoded.toolsOnEveryWakeup)
        assertTrue(useFullProactiveTools(decoded, 99))
        assertFalse(useFullProactiveTools(decoded.copy(toolsOnEveryWakeup = false), 99))
        assertEquals(200, decoded.globalPolicy.dailyModelTurnLimit)
        assertNull(decoded.backgroundMcpServerId)
    }

    @Test fun `legacy persisted settings migrate once to 200 daily turns and full tools`() {
        val legacyJson = """{"enabled":true,"toolsOnEveryWakeup":false,"globalPolicy":{"dailyModelTurnLimit":40}}"""
        val decoded = kotlinx.serialization.json.Json.decodeFromString<ProactiveMessageSetting>(legacyJson)
        val migrated = me.rerere.rikkahub.data.datastore.migrateLegacyProactiveMessageSetting(legacyJson, decoded)
        assertTrue(migrated.toolsOnEveryWakeup)
        assertEquals(200, migrated.globalPolicy.dailyModelTurnLimit)
        assertEquals(2, migrated.toolPolicyVersion)

        // Once migrated to toolPolicyVersion=2, an explicit user opt-out stays respected.
        val v2Json = """{"enabled":true,"toolsOnEveryWakeup":false,"toolPolicyVersion":2,"globalPolicy":{"dailyModelTurnLimit":40}}"""
        val v2Decoded = kotlinx.serialization.json.Json.decodeFromString<ProactiveMessageSetting>(v2Json)
        val v2Result = me.rerere.rikkahub.data.datastore.migrateLegacyProactiveMessageSetting(v2Json, v2Decoded)
        assertFalse(v2Result.toolsOnEveryWakeup)
        assertEquals(40, v2Result.globalPolicy.dailyModelTurnLimit)
    }

    @Test fun `proactive tool policy blocks foreground HITL and high-risk system control only`() {
        for (blocked in listOf("ask_user", "request_voice_call", "verify_fingerprint", "tap", "take_screenshot",
            "ssh_exec", "app_lock", "read_sms", "set_torch", "camera_capture", "share")) {
            assertFalse(blocked, canExecuteProactiveTool(blocked))
        }
        for (allowed in listOf("generate_image", "text_to_speech", "get_app_usage", "memory_tool",
            "local_moments_list", "schedule_proactive_wakeup", "activity_history",
            "mcp_0123456789abcdef_share", "plg_0123456789abcdef_tap")) {
            assertTrue(allowed, canExecuteProactiveTool(allowed))
        }
    }
}
