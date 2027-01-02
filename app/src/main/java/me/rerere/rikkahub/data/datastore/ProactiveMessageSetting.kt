/*
 * 西瓜瓣 WatermelonChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.datastore

import kotlinx.serialization.Serializable

internal const val DEFAULT_ALWAYS_RESPOND_PROMPT = """你可以结合之前的聊天内容，延续还没有聊完的话题，或者分享一些后来想到的事情。

如果之前的话题已经自然结束，也可以主动开启一个新的话题，不必拘泥于上一次的聊天内容。

你也可以看看自己手边有哪些可用的工具，根据自己的兴趣和想法，做一些自己想做的事情，再决定想和对方分享些什么。

不一定每次都要询问对方在做什么，也不需要刻意寻找一个联系对方的理由。可以分享近况、表达想念、说些琐碎的小事，或者单纯地想找对方说说话。

如果之前已经主动发过消息但还没有得到回应，请记得自己说过什么，避免重复相同的内容，也不必反复催促对方回复。

按照你自己的性格、想法和习惯，自然地与对方交流。"""

@Serializable
data class ProactiveMessageSetting(
    val enabled: Boolean = false,
    // Separate opt-in for AI-created, conversation-scoped appointments.
    val allowAiScheduledWakeup: Boolean = false,
    // Deprecated compatibility field. Proactive runs now use all enabled MCP servers of the assistant.
    val backgroundMcpServerId: String? = null,
    val minIntervalMinutes: Int = 30,
    val maxIntervalMinutes: Int = 90,
    val activeHoursEnabled: Boolean = true,
    val activeStartHour: Int = 8,
    val activeEndHour: Int = 1,
    val fullToolChancePercent: Int = 20,
    // Preserve the user’s previous percentage unless they explicitly opt into every wake.
    val toolsOnEveryWakeup: Boolean = false,
    // Internal schema marker for one-time migration of legacy defaults (dailyModelTurnLimit / toolsOnEveryWakeup).
    val toolPolicyVersion: Int = CURRENT_PROACTIVE_TOOL_POLICY_VERSION,
    val allowSilentActivity: Boolean = false,
    // Separate opt-in for automatic timeline injection, not just on-demand tool access.
    val includeAppTimeline: Boolean = false,
    // 同一条真实用户消息之后，最多允许几次主动追问；用户一回复即清零。
    val maxFollowUpMessages: Int = 2,
    val alwaysRespond: Boolean = false,
    val assistantId: String = "",
    // 是否允许 AI 根据上下文判断后强制跳转屏幕到聊天界面
    val allowForceJump: Boolean = false,
    // 主动消息是否可以按需调用应用使用情况工具；正常聊天不受影响。
    val allowProactiveAppUsage: Boolean = false,
    val jumpIdleThresholdMinutes: Int = 120, // 用户多久没回复(分钟)才允许跳转屏幕，默认2小时
    // 激进模式：每次手机切换应用/开屏锁屏/回桌面都触发AI思考
    val aggressiveModeEnabled: Boolean = false,
    // 激进模式下两次AI思考之间的最小间隔（秒），防抖+限流
    val aggressiveMinIntervalSeconds: Int = 60,
    // 激进模式下，检测到设备事件（切应用/开关屏/回桌面）后，
    // 等待多少秒的防抖时间才真正触发 AI 思考。原来硬编码 30 秒，现在可调节。
    val aggressiveDebounceSeconds: Int = 30,
    // 悬浮球：主动消息到达时以 Telegram 风格悬浮球提醒，点击直接进入聊天页
    // Deprecated compatibility field. The proactive floating bubble is no longer used.
    val floatingBubbleEnabled: Boolean = false,
    // null = pre-migration; empty = explicitly no participants. Never use an empty-list fallback.
    // Migrated once by the dispatcher/settings page; each participant pins one owned window.
    val assistantConfigs: List<AssistantProactiveConfig>? = null,
    val globalPolicy: ProactiveGlobalPolicy = ProactiveGlobalPolicy(),
    // null follows the default; an explicitly empty draft disables only the optional guidance.
    val alwaysRespondPrompt: String? = null,
)

@Serializable
data class AssistantProactiveConfig(
    val assistantId: String,
    val conversationId: String,
    val enabled: Boolean = true,
    /**
     * false = 跟随该助手**最新**的聊天窗口（[conversationId] 记的是上一次解析到的目标，
     * 调度器会把它更新到最新）；true = 固定投递到 [conversationId] 这个窗口，不跟随。
     * 旧数据没有该字段，解码为 false —— 即既有参与者自动变成"跟随最新"（设计意图）。
     */
    val pinConversation: Boolean = false,
    // Opt-in for this assistant's own cooldown/daily limit/prompt/active hours. Default false:
    // the global proactive settings are used and the per-assistant values stay dormant.
    val customEnabled: Boolean = false,
    val cooldownMinutes: Int = 30,
    // Number of admitted tasks, including PASS/failed tasks; not the number of model turns.
    val dailyLimit: Int = 4,
    val promptOverride: String? = null,
    val minIntervalMinutes: Int? = null,
    val activeHoursEnabled: Boolean? = null,
    val activeStartHour: Int? = null,
    val activeEndHour: Int? = null,
)

/** Per-assistant overrides only apply when the user explicitly enabled "另设该助手". */
val AssistantProactiveConfig.effectiveCooldownMinutes: Int
    get() = if (customEnabled) cooldownMinutes.coerceAtLeast(0) else 0

val AssistantProactiveConfig.effectiveDailyLimit: Int
    get() = if (customEnabled) dailyLimit.coerceAtLeast(1) else Int.MAX_VALUE

val AssistantProactiveConfig.effectivePromptOverride: String?
    get() = if (customEnabled) promptOverride?.takeIf { it.isNotBlank() } else null

val AssistantProactiveConfig.effectiveActiveHoursEnabled: Boolean
    get() = customEnabled && activeHoursEnabled == true

internal const val CURRENT_PROACTIVE_TOOL_POLICY_VERSION = 2
internal const val DEFAULT_PROACTIVE_DAILY_MODEL_TURN_LIMIT = 40
internal const val LEGACY_PROACTIVE_DAILY_MODEL_TURN_LIMIT = 40

@Serializable
data class ProactiveGlobalPolicy(
    val paused: Boolean = false,
    // Includes every initial, tool-continuation and finalizer network turn.
    val dailyModelTurnLimit: Int = DEFAULT_PROACTIVE_DAILY_MODEL_TURN_LIMIT,
    // Written once during migration. Empty/invalid zones fail closed in the new scheduler.
    // Travel does not reset the ledger; use this pinned zone's calendar days (including DST).
    val budgetZoneId: String = "",
)

/**
 * One-time migration for persisted settings saved before toolPolicyVersion=2:
 * preserve the existing budget and tool frequency; never opt users into broader background access.
 */
internal fun migrateLegacyProactiveMessageSetting(
    rawJson: String,
    decoded: ProactiveMessageSetting,
): ProactiveMessageSetting {
    val hasVersion = rawJson.contains("\"toolPolicyVersion\"")
    if (hasVersion && decoded.toolPolicyVersion >= CURRENT_PROACTIVE_TOOL_POLICY_VERSION) {
        return decoded
    }
    return decoded.copy(toolPolicyVersion = CURRENT_PROACTIVE_TOOL_POLICY_VERSION)
}
