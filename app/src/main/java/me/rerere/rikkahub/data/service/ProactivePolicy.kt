package me.rerere.rikkahub.data.service

import me.rerere.rikkahub.data.datastore.ProactiveMessageSetting
import java.time.Instant
import java.time.ZoneId

internal const val PROACTIVE_MAX_TOOL_STEPS = 32
internal const val PROACTIVE_MAX_ACTIVITY_DETAILS = 64

/**
 * Built-in tools that cannot safely run unattended in the background:
 * - Foreground HITL / incoming popup tools (`ask_user`, `request_voice_call`, `verify_fingerprint`)
 * - Screen automation via Accessibility Service
 * - SSH remote host execution / transfers
 * - Intrusive physical phone / system state mutation tools
 *
 * Matched against exact built-in names only so MCP (`mcp_*`) and plugin (`plg_*`) tools
 * with similar short names are never accidentally blocked.
 */
internal val PROACTIVE_BLOCKED_TOOLS: Set<String> = setOf(
    // Foreground interactive / biometric / call popups
    "ask_user",
    "request_voice_call",
    "verify_fingerprint",
    // Screen automation
    "tap",
    "long_press",
    "swipe",
    "read_window_tree",
    "find_node",
    "click_node",
    "set_text",
    "scroll",
    "global_action",
    "take_screenshot",
    // SSH
    "ssh_exec",
    "save_ssh_host",
    "list_ssh_hosts",
    "delete_ssh_host",
    "ssh_forget_host_key",
    "ssh_exec_saved",
    "ssh_upload",
    "ssh_download",
    // Intrusive physical device / system control
    "app_lock",
    "app_switch",
    "camera_capture",
    "read_sms",
    "set_wallpaper",
    "share",
    "set_torch",
    "set_brightness",
    "set_volume",
    "vibrate",
    "wake_screen",
    "set_alarm",
    "set_timer",
    "control_music",
    "show_toast",
    "post_notification",
    "scan_media",
)

internal fun isProactiveToolAllowed(toolName: String): Boolean = toolName !in PROACTIVE_BLOCKED_TOOLS

internal fun isProactiveActiveTime(setting: ProactiveMessageSetting, millis: Long, zone: ZoneId): Boolean {
    if (!setting.activeHoursEnabled) return true
    val hour = Instant.ofEpochMilli(millis).atZone(zone).hour
    val start = setting.activeStartHour.coerceIn(0, 23)
    val end = setting.activeEndHour.coerceIn(0, 23)
    return when {
        start == end -> true
        start < end -> hour in start until end
        else -> hour >= start || hour < end
    }
}

internal fun nextProactiveActiveTime(setting: ProactiveMessageSetting, millis: Long, zone: ZoneId): Long {
    if (isProactiveActiveTime(setting, millis, zone)) return millis
    val local = Instant.ofEpochMilli(millis).atZone(zone)
    var next = local.toLocalDate().atTime(setting.activeStartHour.coerceIn(0, 23), 0).atZone(zone)
    if (next.toInstant().toEpochMilli() <= millis) next = next.plusDays(1)
    return next.toInstant().toEpochMilli()
}

internal fun useFullProactiveTools(setting: ProactiveMessageSetting, roll: Int): Boolean =
    setting.toolsOnEveryWakeup || roll.coerceIn(0, 99) < setting.fullToolChancePercent.coerceIn(0, 100)

// V10 background boundary applies to both the advertised catalog and execution.
internal fun canExecuteProactiveTool(toolName: String): Boolean =
    isProactiveToolAllowed(toolName) && !toolName.startsWith("mcp_") && !toolName.startsWith("plg_") &&
        toolName != "generate_image" && toolName != "text_to_speech"

internal fun backgroundApprovalAllows(needsApproval: Boolean, forceConfirm: Boolean, autoApprove: Boolean): Boolean =
    autoApprove || (!needsApproval && !forceConfirm)

/** The reserved last turn must ask for text, not advertise tools the loop is forbidden to execute. */
internal fun proactiveToolsForStep(tools: List<me.rerere.ai.core.Tool>, step: Int, limit: Int) =
    if (step < limit) tools else emptyList()
