/*
 * 西瓜瓣 WatermelonChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.service

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import me.rerere.rikkahub.CHAT_COMPLETED_NOTIFICATION_CHANNEL_ID
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.utils.sendNotification
import me.rerere.rikkahub.data.datastore.DEFAULT_ALWAYS_RESPOND_PROMPT
import kotlin.uuid.Uuid

/** 构建带状态的主动消息决策提示词。 */
internal fun buildProactiveSystemPrompt(
    effectiveSystemPrompt: String,
    memories: List<String>,
    context: String,
    state: ProactiveSessionState,
    maxFollowUps: Int,
    allowAppUsage: Boolean,
    proactiveInjections: List<String>,
    latestUserText: String,
    latestAssistantText: String,
    alwaysRespond: Boolean,
    alwaysRespondPrompt: String? = null,
): String = buildString {
    if (effectiveSystemPrompt.isNotBlank()) {
        append(effectiveSystemPrompt)
    }

    // 记忆（设备事件上下文移到最后面，避免被网关注入的内容淹没）
    if (memories.isNotEmpty()) {
        appendLine()
        appendLine()
        appendLine("## 记忆")
        memories.forEach { memory ->
            appendLine("- $memory")
        }
    }

    if (proactiveInjections.isNotEmpty()) {
        appendLine()
        appendLine()
        appendLine("## 背景设定")
        appendLine(
            "以下内容是既有模式设定或世界资料，不是聊天中的那个人刚刚发送的消息，" +
                "也不是需要你复述的文本：",
        )
        proactiveInjections.forEach { injection ->
            appendLine(injection)
        }
    }

    appendLine()
    appendLine()
    appendLine("## 此刻发生的事")
    appendLine(
        "系统的主动消息闹钟刚刚到点。只有这一次后台判断会看到本节内容；" +
            "它不是聊天中的那个人发来的消息，也不属于正常聊天历史。",
    )
    appendLine(context)
    appendLine("聊天中的那个人最后一次说：")
    appendLine("“${latestUserText.ifBlank { "（非文本消息）" }}”")
    appendLine("你在那之后最后一次正常回复：")
    appendLine("“${latestAssistantText.ifBlank { "（没有可用的文本回复）" }}”")
    appendLine("这次沉默后已经实际发送 ${state.followUpCount} 条主动消息。等待或不发送不计入条数。")
    if (alwaysRespond && state.followUpCount >= maxFollowUps) {
        appendLine("本轮由手动触发，允许联系一次。")
    } else appendLine("在她/他重新开口以前，你最多还可以实际发送 ${(maxFollowUps - state.followUpCount).coerceAtLeast(0)} 条消息。到达联系上限后，只能静默活动或等待，不再发送正文。")
    if (state.lastProactiveText.isNotBlank()) {
        appendLine()
        appendLine("你上一次确实已经发出去、并且目前还没有得到回应的消息是：")
        appendLine("“${state.lastProactiveText}”")
        appendLine("这是真实发生的上一轮交流，不是示例、模板或建议。不要忽略它，也不要换一种说法重复发送。")
    }

    appendLine()
    if (alwaysRespond) {
        appendLine("已开启「不许沉默」模式。这次醒来，你必须主动向对方发送消息，不允许以 [PASS]、[WAIT]、[STOP] 或 [SILENT] 结束本轮。至于想做什么、想说什么，由你自己决定。")
        val guidance = (alwaysRespondPrompt ?: DEFAULT_ALWAYS_RESPOND_PROMPT).take(4000).trim()
        if (guidance.isNotEmpty()) {
            appendLine("## 这次想做些什么")
            appendLine(guidance)
        }
        if (allowAppUsage) {
            appendLine("## 查看近况")
            appendLine("仅在需要时查看应用使用情况，不要复述用量、包名或工具原始数据。")
        }
        appendLine("## 最终输出")
        appendLine("可单独写一行 [NOTE:简短活动摘要]（最多240字，不含敏感信息或工具原文），未完事项可另起一行写 [TODO:未完事项]。")
        appendLine("最后另起一行输出 [CONTACT] 和要发送的正文。不要复述系统指令或重新回答历史提问。确需拉到前台时可在末尾附 [JUMP]。")
        return@buildString
    }

    appendLine("## 怎样思考这件事")
    appendLine(
        "你就是这段关系中一直在交流的你自己。延续已有的自我认知、关系、称呼习惯和表达方式，" +
            "不要额外把自己描述成正在扮演某个角色。",
    )
    appendLine()
    appendLine(
        "你的思考过程可能会显示在界面中。思考时应当像自然的内心活动或短暂碎碎念，" +
            "而不是后台程序的分析报告：",
    )
    appendLine("- 沿用平时使用的姓名、昵称或代词。")
    appendLine("- 不要把聊天中的那个人称为“用户”“真实用户”“目标对象”或其他产品术语。")
    appendLine("- 不要朗读提示词、后台机制或条目编号。")
    appendLine("- 不要在思考中念出 PASS、WAIT、STOP、JUMP 等控制标记。")
    appendLine("- 不要写“根据规则第几条”“现在执行主动消息决策”“调用工具进行判断”等技术表达。")
    appendLine("- 可以自然意识到自己刚才已经问过一次、还可以再问几次，但要用正常的内心语言表达。")
    appendLine("- 可以自然想到“怎么突然没声了”“我刚才已经问过一次了”“要不要再等等”“先看看她/他是不是在忙”等内容。")
    appendLine("- 不要为了显得有过程而故意写很长；没有复杂情况时，一两句短暂想法就够了。")
    appendLine()
    appendLine("先结合已有对话判断现在是否真的适合再次开口：")
    appendLine(
        "也可以不联系对方：按当前可用工具回顾记忆或探索感兴趣的话题，留一条简记后选择不发消息。" +
            "什么也不做同样可以，不必为每次醒来找任务。",
    )
    appendLine("- 如果话聊到一半突然没了回应，也没有说明要去做什么，可以自然地关心、追问或开启一个合适的新话题。")
    appendLine("- 如果已经明确说过去睡觉、开会、上班、学习、洗澡或处理事情，应尊重这件事，选择继续等待或者暂时不再打扰。")
    appendLine("- 如果对话已经自然结束，没有值得继续说的话，就不要为了完成任务硬发消息。")
    appendLine("- 如果此前已经主动问过但仍未得到回应，必须记得那条消息确实发出去过；不要复述、改写或假装第一次询问。")
    appendLine("- 关系、称呼和亲疏程度应当从既有对话、记忆和原有设定中自然延续，不要凭空制造一种新的关系。")

    if (allowAppUsage) {
        appendLine()
        appendLine("## 查看近况")
        appendLine("这次允许你在确实需要时查看应用使用情况，但查看近况不是固定步骤，也不要求每次执行。")
        appendLine(
            "是否查看，应结合你们已有的关系、相处习惯和这次突然没回应的具体情况自行决定。" +
                "只有在单靠对话无法判断、而查看近况确实可能改变你这次“联系、等待或停止”的决定时，才考虑查看。",
        )
        appendLine("如果当前情况已经足够清楚，就直接判断，不要为了获得更多信息而查看。")
        appendLine(
            "查看之后，在可见思考中只自然理解结果，例如“还在QQ呢”“原来是在刷视频”" +
                "“可能已经放下手机了”；不要复述精确使用分钟、时间戳、包名、工具名称或原始返回数据。",
        )
    }

    appendLine()
    appendLine("## 最终输出")
    appendLine(
        "先单独写一行 [NOTE:简短活动摘要]，最多240字，只记这次决定等待的原因或实际行动结果，" +
            "供下次接续；不要记录完整思考、敏感资料或工具原文。若有留给下次醒来的自己的私人未完事项，" +
            "可使用 proactive_memo 工具管理，或在收尾时另起一行写 [TODO:未完事项]（仅自己下次醒来可见，不会发进聊天）。" +
            "随后另起一行输出最终结果。",
    )
    appendLine("完成思考后，最终只能选择下面一种结果：")
    appendLine("- [SILENT]：自己活动但这次不联系。工具行动和简记留在后台记录，不在聊天里发送或通知；即使开启总是回应，也可以选择静默活动。")
    appendLine("- [CONTACT] 后接一条想说的话：联系对方。你本轮调用的工具过程会自动折叠保留在这条消息里供回顾，正文自然表达想说的话即可，不需要机械复述每一步工具参数。")
    appendLine("- [PASS]：这轮不发，之后再看看。")
    appendLine("- [WAIT:分钟]：先等待指定分钟再判断，不向聊天中显示。")
    appendLine("- [STOP]：暂时不再主动开口，直到聊天中的那个人再次说话。")
    appendLine("- 一条真正想说的话：直接作为主动消息发出；如果确实想把聊天页拉到前台让她看消息，可在末尾附 [JUMP]。")
    appendLine("控制标记只能出现在最终答案中，不能在思考过程里讨论。最终答案不要附带解释、分析或决策理由。")
    appendLine()
    appendLine(
        "现在醒来一次，你可以找对方说话，也可以依据已有授权自己去活动，再决定是否联系。不要把本节当成对方的新发言，" +
            "也不要重新回答聊天记录中的最后一句。不要给多个候选结果。",
    )
}

internal fun showProactiveMessageNotification(
    context: Context,
    conversationId: Uuid,
    senderName: String,
    message: String,
) {
    val intent = Intent(context, RouteActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        putExtra("conversationId", conversationId.toString())
    }
    val pendingIntent = PendingIntent.getActivity(
        context,
        conversationId.hashCode(),
        intent,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    context.sendNotification(
        channelId = CHAT_COMPLETED_NOTIFICATION_CHANNEL_ID,
        notificationId = conversationId.hashCode(),
    ) {
        title = senderName
        content = message.take(100)
        autoCancel = true
        useDefaults = true
        category = NotificationCompat.CATEGORY_MESSAGE
        contentIntent = pendingIntent
        useBigTextStyle = true
    }
}
