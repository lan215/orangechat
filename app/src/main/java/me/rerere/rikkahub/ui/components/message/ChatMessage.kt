/*
 * 西瓜瓣 WatermelonChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.ui.components.message

import me.rerere.rikkahub.service.patNotice
import me.rerere.rikkahub.service.GROUP_PAT
import me.rerere.ai.ui.GroupReceipt
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Icon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Brain01
import me.rerere.hugeicons.stroke.Image02
import me.rerere.hugeicons.stroke.MagicWand01
import me.rerere.hugeicons.stroke.Message02
import me.rerere.hugeicons.stroke.QuillWrite01
import me.rerere.hugeicons.stroke.Search01
import me.rerere.rikkahub.ui.components.ui.ChainOfThought
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.ArrowUp01
import me.rerere.rikkahub.data.ai.transformers.interactionTranscript
import me.rerere.rikkahub.data.ai.transformers.speechTranscript
import me.rerere.rikkahub.data.service.withoutPrivateMemoCards
import me.rerere.rikkahub.data.interaction.withoutVideoCallTranscriptText
import me.rerere.rikkahub.data.interaction.withoutJumpControl
import me.rerere.rikkahub.utils.quotedBubbleSelection
import kotlinx.datetime.toJavaLocalDateTime
import java.time.format.DateTimeFormatter
import me.rerere.rikkahub.data.datastore.ChatDisplayMode
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import me.rerere.rikkahub.ui.theme.ModalBottomSheet
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.isEmptyUIMessage
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.ChatFontFamily
import me.rerere.rikkahub.data.interaction.MessageReaction
import me.rerere.rikkahub.data.interaction.avatarInteraction
import me.rerere.rikkahub.data.interaction.avatarInteractionText
import me.rerere.rikkahub.data.interaction.reactionSegments
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.ui.components.ai.visibleTextParts
import me.rerere.rikkahub.ui.components.richtext.buildMarkdownPreviewHtml
import me.rerere.rikkahub.ui.components.ui.toComposeColor
import me.rerere.rikkahub.ui.context.LocalDisplaySettings
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.utils.JsonInstant
import me.rerere.rikkahub.utils.base64Encode
import java.util.Locale

private fun GroupReceipt.displayAction(): String = when (action) {
    "source_message_search" -> "搜索历史消息"
    "search_memory", "search_memories", "breath_search" -> "查询记忆"
    "manage_mail" -> "管理邮件"
    "get_photo" -> "查看照片"
    "list_stickers" -> "查看表情包"
    "view_sticker" -> "查看表情包"
    else -> action.ifBlank { "工具" }
}

private fun groupRecordIcon(name: String) = when (name) {
    "搜索历史消息" -> HugeIcons.Search01
    "查询记忆" -> HugeIcons.Brain01
    "发送邮件", "回复邮件" -> HugeIcons.QuillWrite01
    "阅读邮件", "读取邮件", "查看邮件列表", "管理邮件" -> HugeIcons.Message02
    "绘图" -> HugeIcons.MagicWand01
    "浏览图库", "展示照片", "查看照片", "查看聊天图片", "发送表情包", "查看表情包" -> HugeIcons.Image02
    else -> getToolIcon(name, null)
}

// A summary is visible without opening the individual receipt. Never promote private payloads.
internal fun GroupReceipt.rowPreview(): String? {
    if (!showsInlineImages() || source == GROUP_PAT) return null
    val first = output.filterIsInstance<UIMessagePart.Text>().firstOrNull { it.text.isNotBlank() }
        ?.text?.trim().orEmpty()
    if (first.isEmpty()) return if (output.any { it is UIMessagePart.Image }) "图片已在聊天中显示" else null
    // Prefer a short human-readable field, not a raw JSON object or an encoded attachment.
    val text = when (first.first()) {
        '{' -> {
            if (first.length > 8192) return "查看返回内容"
            val json = runCatching { JsonInstant.parseToJsonElement(first) }.getOrNull()
            listOf("title", "summary", "message", "answer", "text").firstNotNullOfOrNull { key ->
                json.getStringContent(key)?.trim()?.takeIf { it.isNotEmpty() }
            } ?: return "查看返回内容"
        }
        '[' -> return "查看返回内容"
        else -> first
    }
    if (text.startsWith("data:", ignoreCase = true) || text.startsWith('{') || text.startsWith('[')) return "查看返回内容"
    val line = text.lineSequence().first()
    return if (line.length <= 128) line else line.take(if (line[127].isHighSurrogate()) 127 else 128) + "…"
}

// Read-only group receipts, never executable tool calls. Keep timeline images and pats outside the fold.
@Composable
internal fun GroupToolRecords(
    speaker: String,
    records: List<GroupReceipt>,
    renderImages: @Composable (List<UIMessagePart.Image>, Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val tools = records.filterNot { it.source == GROUP_PAT }
    if (tools.isNotEmpty()) {
        var open by remember(speaker) { mutableStateOf(false) }
        val prefix = if (speaker.isBlank()) "" else "$speaker · "
        ReceiptToggle("${prefix}工具记录（${tools.size}）", open) { open = !open }
        if (open) {
            // A single selection for the entire timeline. Discard it on collapse or replacement.
            var selected by remember(speaker, tools) { mutableStateOf<Int?>(null) }
            ChainOfThought(steps = tools.indices.toList(), collapsedVisibleCount = tools.size) { index ->
                val receipt = tools[index]
                val name = receipt.displayAction()
                val status = when (receipt.state) {
                    "done" -> ""
                    "denied" -> " · 未执行"
                    else -> " · 结果未确认"
                }
                val preview = remember(receipt) { receipt.rowPreview() }
                ChainOfThoughtStep(
                    icon = {
                        Icon(groupRecordIcon(name), null, Modifier.size(16.dp),
                            tint = LocalContentColor.current.copy(alpha = 0.7f))
                    },
                    label = {
                        Column {
                            Text("$name$status", style = MaterialTheme.typography.titleSmall,
                                color = colors.secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (preview != null) Text(preview, style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    },
                    onClick = { selected = index },
                )
            }
            selected?.let { index ->
                val receipt = tools.getOrNull(index) ?: return@let
                GroupReceiptPreviewSheet(
                    receipt = receipt,
                    name = receipt.displayAction(),
                    showImages = !receipt.showsInlineImages(),
                    renderImages = { renderImages(it, false) },
                    onDismissRequest = { selected = null },
                )
            }
        }
    }
    records.forEach { receipt ->
        if (receipt.source == GROUP_PAT) {
            val notice = receipt.patNotice() ?: when (receipt.state) {
                "denied" -> "拍一拍未执行"
                else -> "拍一拍结果未确认"
            }
            Text(notice, Modifier.fillMaxWidth().padding(vertical = 6.dp), textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        } else if (receipt.showsInlineImages()) {
            val images = receipt.output.filterIsInstance<UIMessagePart.Image>()
            if (images.isNotEmpty()) renderImages(images, true)
        }
    }
}

// Measure the actual width/font rather than guessing line count from Chinese characters.
@Composable
internal fun ReceiptText(value: String) {
    var expanded by remember(value) { mutableStateOf(false) }
    var overflow by remember(value) { mutableStateOf(false) }
    val preview = remember(value) {
        if (value.length <= 600) value else value.take(if (value[599].isHighSurrogate()) 599 else 600) + "…"
    }
    if (expanded) ReceiptToggle("收起全文", true) { expanded = false }
    Text(
        text = if (expanded) value else preview,
        style = MaterialTheme.typography.bodySmall,
        maxLines = if (expanded) Int.MAX_VALUE else 5,
        overflow = if (expanded) TextOverflow.Clip else TextOverflow.Ellipsis,
        onTextLayout = { layout ->
            if (!expanded) overflow = layout.hasVisualOverflow || (layout.lineCount > 0 && layout.isLineEllipsized(layout.lineCount - 1))
        },
    )
    if (!expanded && (overflow || preview != value)) ReceiptToggle("展开全文", false) { expanded = true }
}

private fun GroupReceipt.showsInlineImages() = state == "done" && visibility == "public"

@Composable
private fun ReceiptToggle(title: String, expanded: Boolean, toggle: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
    Row(
        modifier = Modifier.clickable(role = Role.Button, onClickLabel = if (expanded) "收起" else "展开", onClick = toggle)
            .heightIn(min = 32.dp).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, modifier = Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodySmall,
            color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(if (expanded) HugeIcons.ArrowUp01 else HugeIcons.ArrowDown01,
            contentDescription = null, modifier = Modifier.size(12.dp), tint = muted)
    }
}

@Composable
fun ChatMessage(
    node: MessageNode,
    inlineCards: Map<String, me.rerere.ai.ui.UIMessageAnnotation.ChatInteraction> = emptyMap(),
    conversationId: kotlin.uuid.Uuid? = null,
    readOnly: Boolean = false,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
    model: Model? = null,
    assistant: Assistant? = null,
    lastMessage: Boolean = false,
    onFork: () -> Unit,
    onRegenerate: () -> Unit,
    onEdit: () -> Unit,
    onShare: () -> Unit,
    onDeleteToolCalls: (() -> Unit)? = null,
    onDelete: () -> Unit,
    onUpdate: (MessageNode) -> Unit,
    isFavorite: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
    onTranslate: ((UIMessage, Locale) -> Unit)? = null,
    onClearTranslation: (UIMessage) -> Unit = {},
    onToolApproval: ((toolCallId: String, approved: Boolean, reason: String) -> Unit)? = null,
    onToolAnswer: ((toolCallId: String, answer: String) -> Unit)? = null,
    reactions: List<MessageReaction> = emptyList(),
    reactionPresets: List<String> = emptyList(),
    onReact: ((String, String) -> Unit)? = null,
    onAvatarInteraction: ((UIMessage) -> Unit)? = null,
    avatarPulse: String? = null,
    onQuote: ((String) -> Unit)? = null,
    hasAssistantResponse: Boolean? = null,
    hasUserRead: Boolean? = null,
    hideVideoCallTranscriptText: Boolean = false,
    showGroupRecords: Boolean = false,
    onMention: (() -> Unit)? = null,
) {
    val sourceMessage = node.messages[node.selectIndex]
    // Also cover messages saved by older versions, without rewriting history or user input.
    val spoken = remember(sourceMessage, loading) {
        speechTranscript(sourceMessage.withoutPrivateMemoCards(), streaming = loading)
    }
    val renderedMessage = interactionTranscript(spoken, streaming = loading).withoutJumpControl().let { original ->
        if (original.role == MessageRole.USER && original.parts.any {
                it is UIMessagePart.Text && it.text.startsWith("\u2063[orange-watch-auto]")
            }
        ) {
            original.copy(
                parts = original.parts.filterNot {
                    it is UIMessagePart.Text && it.text.startsWith("\u2063[orange-watch-auto]")
                }
            )
        } else {
            original
        }
    }
    val message = if (hideVideoCallTranscriptText) {
        renderedMessage.withoutVideoCallTranscriptText()
    } else renderedMessage
    val records = if (showGroupRecords && sourceMessage.groupSpeaker != null) sourceMessage.groupReceipts else emptyList()
    if (records.isEmpty() && message.parts.isEmptyUIMessage() && !loading &&
        message.annotations.none { it is me.rerere.ai.ui.UIMessageAnnotation.VideoCallGift }
    ) return
    if (message.avatarInteraction() != null) {
        Text(
            text = message.avatarInteractionText(),
            modifier = modifier.fillMaxWidth().padding(vertical = 6.dp),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    val avatarGesture = avatarInteractionModifier(
        avatarPulse,
        onAvatarInteraction?.let { callback -> { callback(message) } },
        onMention = onMention,
    )
    val visibleText = remember(message.parts, message.role) { message.visibleTextParts() }
    val settings = LocalDisplaySettings.current
    val everyday = settings.chatDisplayMode == ChatDisplayMode.EVERYDAY
    val timestamp = remember(message.createdAt, message.role, everyday, hasAssistantResponse, hasUserRead) {
        val time = message.createdAt.toJavaLocalDateTime().format(DateTimeFormatter.ofPattern("HH:mm"))
        val read = when (message.role) {
            MessageRole.USER -> hasAssistantResponse
            MessageRole.ASSISTANT -> hasUserRead
            else -> null
        }
        if (everyday && read != null) "$time ${if (read) "已读" else "未读"}" else time
    }
    message.annotations.filterIsInstance<me.rerere.ai.ui.UIMessageAnnotation.ChatInteraction>().firstOrNull()?.let { card ->
        Column(modifier.fillMaxWidth()) {
            if (!everyday) {
                if (message.role == MessageRole.ASSISTANT) {
                    ChatMessageAssistantAvatar(
                        message = message, model = model, assistant = assistant, loading = loading,
                        modifier = Modifier.fillMaxWidth(), interactionModifier = avatarGesture,
                    )
                } else if (message.role == MessageRole.USER) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        ChatMessageUserAvatar(
                            message = message, avatar = settings.userAvatar, nickname = settings.userNickname,
                            interactionModifier = avatarGesture,
                        )
                    }
                }
            }
            if (everyday) ChatBubbleRow(
                enabled = true,
                isUser = message.role == MessageRole.USER,
                avatar = { ChatBubbleAvatar(message.role == MessageRole.USER, model, assistant, avatarGesture) },
                timestamp = timestamp,
            ) {
                RichChatCard(card, conversationId, readOnly,
                    senderName = if (card.actor == "user") settings.userNickname.ifBlank { "我" }
                        else assistant?.name?.takeIf { it.isNotBlank() } ?: model?.displayName ?: "AI")
            } else {
                RichChatCard(card, conversationId, readOnly,
                    modifier = Modifier.padding(top = 10.dp),
                    senderName = if (card.actor == "user") settings.userNickname.ifBlank { "我" }
                        else assistant?.name?.takeIf { it.isNotBlank() } ?: model?.displayName ?: "AI")
                val headerShowsTime = settings.showDateBelowName && when (message.role) {
                    MessageRole.USER -> settings.showUserAvatar
                    MessageRole.ASSISTANT -> settings.showModelName && (model != null || assistant?.useAssistantAvatar == true)
                    else -> false
                }
                if (!headerShowsTime) {
                    Text(
                        text = timestamp,
                        modifier = Modifier.align(if (message.role == MessageRole.USER) Alignment.End else Alignment.Start)
                            .padding(horizontal = 4.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                    )
                }
            }
            if (message.role == MessageRole.USER && !everyday) {
                Column(Modifier.align(Alignment.End).padding(top = 4.dp)) {
                    InteractionMessageActions(spoken, node, readOnly, model, onUpdate, onRegenerate,
                        onEdit, onDelete, onShare, onFork, isFavorite, onToggleFavorite)
                }
            }
        }
        return
    }
    val quoteAuthor = if (message.role == MessageRole.USER) settings.userNickname.ifBlank { "我" }
        else assistant?.name?.takeIf { it.isNotBlank() } ?: model?.displayName ?: "AI"
    val quoteSelection = onQuote?.let { callback ->
        { text: String -> callback(quotedBubbleSelection(quoteAuthor, text)) }
    }
    // OrangeChatTheme v2：用户没显式选字体时，用主题主字体；显式 SERIF/MONOSPACE/CUSTOM 仍优先。
    val orangeMainFont = me.rerere.rikkahub.ui.theme.LocalOrangeThemeSpec.current?.typography?.mainFamily
    val textStyle = LocalTextStyle.current.copy(
        fontSize = LocalTextStyle.current.fontSize * settings.fontSizeRatio,
        color = settings.chatTextColor?.let { it.toComposeColor() } ?: Color.Unspecified,
        lineHeight = LocalTextStyle.current.lineHeight * settings.fontSizeRatio,
        fontFamily = when (settings.chatFontFamily) {
            ChatFontFamily.DEFAULT -> orangeMainFont ?: FontFamily.Default
            ChatFontFamily.SERIF -> FontFamily.Serif
            ChatFontFamily.MONOSPACE -> FontFamily.Monospace
            ChatFontFamily.CUSTOM -> {
                val fontPath = settings.customFontPath
                if (fontPath.isNotBlank() && java.io.File(fontPath).exists()) {
                    FontFamily(Font(java.io.File(fontPath)))
                } else {
                    orangeMainFont ?: FontFamily.Default
                }
            }
        }
    )
    var showActionsSheet by remember { mutableStateOf(false) }
    var showProcessSheet by remember(message.id) { mutableStateOf(false) }
    var showReactionPicker by remember(message.id) { mutableStateOf(false) }
    var reactionTargetSegment by remember(message.id) { mutableStateOf<String?>(null) }
    var longPressedSegment by remember(message.id) { mutableStateOf<String?>(null) }
    var showSelectCopySheet by remember { mutableStateOf(false) }
    val navController = LocalNavController.current
    val context = LocalContext.current
    val colorScheme = MaterialTheme.colorScheme
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = if (message.role == MessageRole.USER) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (records.isNotEmpty()) {
            androidx.compose.runtime.key(sourceMessage.id) {
                GroupToolRecords(
                    speaker = sourceMessage.groupSpeakerName?.takeIf { it.isNotBlank() } ?: assistant?.name.orEmpty(),
                    records = records,
                ) { images, inline ->
                    MessagePartsBlock(assistant = assistant, model = model, role = MessageRole.ASSISTANT,
                        parts = images, annotations = emptyList(), loading = false,
                        bubbleAvatar = { if (inline) ChatBubbleAvatar(false, model, assistant, avatarGesture) })
                }
            }
        }
        if (!everyday && !message.parts.isEmptyUIMessage()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                ChatMessageAssistantAvatar(
                    message = message,
                    model = model,
                    assistant = assistant,
                    loading = loading,
                    modifier = Modifier.weight(1f),
                    interactionModifier = avatarGesture,
                )
                ChatMessageUserAvatar(
                    message = message,
                    avatar = settings.userAvatar,
                    nickname = settings.userNickname,
                    modifier = Modifier.weight(1f),
                    interactionModifier = avatarGesture,
                )
            }
        }
        ProvideTextStyle(textStyle) {
            if (everyday && records.isEmpty() && message.role == MessageRole.ASSISTANT &&
                // A gift-only record has no hidden process to open; keep loading/process entries intact.
                (loading || message.annotations.none { it is UIMessageAnnotation.VideoCallGift } ||
                    message.parts.any { it is UIMessagePart.Reasoning || it is UIMessagePart.Tool }) &&
                (!hideVideoCallTranscriptText || message.parts.any { it is UIMessagePart.Reasoning || it is UIMessagePart.Tool }) && message.parts.none {
                (it is UIMessagePart.Text && it.text.isNotBlank())
                    || it is UIMessagePart.Image || it is UIMessagePart.Audio
                    || it is UIMessagePart.VoiceMessage || it is UIMessagePart.Video || it is UIMessagePart.Document
                    || (it is UIMessagePart.Tool && (it.singleDisplayedToolImage() != null || it.displayedChart() != null))
            }) {
                ChatBubbleRow(
                    enabled = true,
                    isUser = false,
                    avatar = { ChatBubbleAvatar(false, model, assistant, avatarGesture) },
                    onDoubleClick = { showActionsSheet = true },
                    timestamp = timestamp,
                ) {
                    Text(if (loading) "正在回复…" else "查看思考和工具记录", Modifier.padding(8.dp), color = colorScheme.onSurfaceVariant)
                }
            }
            MessagePartsBlock(
                listenConversationId = conversationId?.toString(),
                listenReadOnly = readOnly,
                afterTools = { tools ->
                    tools.filter { it.toolName == "music_tool" && it.isExecuted }.forEach { tool ->
                        tool.output.filterIsInstance<UIMessagePart.Text>().forEach { part ->
                            me.rerere.rikkahub.data.listen.parseListenShare(part.text)?.let { share ->
                                ListenSongCard(share, conversationId?.toString(), readOnly)
                            }
                        }
                    }
                    tools.mapNotNull { me.rerere.rikkahub.data.interaction.interactionToolId(it) }.distinct().forEach { id ->
                        inlineCards[id]?.let { card ->
                            ChatBubbleRow(everyday, false, avatar = { ChatBubbleAvatar(false, model, assistant, avatarGesture) }, timestamp = timestamp) {
                                RichChatCard(card, conversationId, readOnly, senderName = assistant?.name?.takeIf { it.isNotBlank() } ?: "AI")
                            }
                        }
                    }
                },
                assistant = assistant,
                role = message.role,
                parts = message.parts,
                annotations = message.annotations,
                loading = loading,
                model = model,
                conversationId = conversationId?.toString(),
                onToolApproval = onToolApproval,
                onToolAnswer = onToolAnswer,
                onUserMessageClick = if (!readOnly && message.role == MessageRole.USER) onEdit else null,
                reactions = reactions,
                reactionPresets = reactionPresets,
                onReact = onReact,
                bubbleAvatar = { ChatBubbleAvatar(message.role == MessageRole.USER, model, assistant, avatarGesture) },
                onBubbleLongClick = {
                    val fallbackText = visibleText.joinToString("\n") { it.text }.ifBlank { "[附件消息]" }
                    longPressedSegment = fallbackText
                },
                onBubbleDoubleClick = { showActionsSheet = true },
                onBubbleQuote = quoteSelection,
                onBubbleSegmentLongClick = { segment -> longPressedSegment = segment },
                timestamp = timestamp,
            )
 
            message.annotations.filterIsInstance<me.rerere.ai.ui.UIMessageAnnotation.VideoCallGift>()
                .lastOrNull()?.let { gift ->
                    // The gift belongs to this same reply; do not add a second sender row.
                    VideoCallGiftCard(gift)
                }
            message.translation?.let { translation ->
                CollapsibleTranslationText(
                    content = translation,
                    onClickCitation = {}
                )
            }
        }
 
        if (visibleText.isEmpty()) {
            MessageReactionBar("", reactions, reactionPresets, onReact)
        }

        val showActions = if (lastMessage) {
            !loading
        } else {
            message.parts.isEmptyUIMessage().not()
        }
 
        AnimatedVisibility(
            visible = showActions && !everyday,
            enter = slideInVertically { it / 2 } + fadeIn(),
            exit = slideOutVertically { it / 2 } + fadeOut()
        ) {
            Column(
                modifier = Modifier.animateContentSize()
            ) {
                ChatMessageActionButtons(
                    readOnly = readOnly,
                    message = spoken,
                    onRegenerate = onRegenerate,
                    node = node,
                    onUpdate = onUpdate,
                    onOpenActionSheet = {
                        showActionsSheet = true
                    },
                    onTranslate = onTranslate,
                    onClearTranslation = onClearTranslation
                )
            }
        }
 
        if (everyday && !readOnly && node.messages.size > 1) {
            ChatMessageBranchSelector(node = node, onUpdate = onUpdate)
        }
        if (!everyday) {
            ProvideTextStyle(textStyle) { ChatMessageNerdLine(message = message) }
        }
    }
    longPressedSegment?.let { segment ->
        SegmentLongPressActionSheet(
            segment = segment,
            readOnly = readOnly,
            reactionPresets = reactionPresets,
            onCopy = null,
            onQuote = quoteSelection,
            onEdit = if (!readOnly) onEdit else null,
            onQuickReact = onReact,
            onOpenReactionPicker = onReact?.let {
                { target ->
                    reactionTargetSegment = target
                    showReactionPicker = true
                }
            },
            onShare = onShare,
            onDeleteToolCalls = if (!readOnly) onDeleteToolCalls else null,
            onMoreActions = { showActionsSheet = true },
            onDismissRequest = { longPressedSegment = null },
        )
    }

    if (showActionsSheet) {
        ChatMessageActionsSheet(
            readOnly = readOnly,
            message = message,
            onEdit = onEdit,
            onDelete = onDelete,
            onShare = onShare,
            onDeleteToolCalls = onDeleteToolCalls,
            onFork = onFork,
            model = model,
            onSelectAndCopy = {
                showSelectCopySheet = true
            },
            isFavorite = isFavorite,
            onToggleFavorite = onToggleFavorite,
            onReact = onReact?.let { { reactionTargetSegment = null; showReactionPicker = true } },
            onMessageActions = {
                if (everyday) {
                    Column {
                        ChatMessageActionButtons(
                            readOnly = readOnly,
                            message = spoken,
                            node = node,
                            onUpdate = onUpdate,
                            onRegenerate = { showActionsSheet = false; onRegenerate() },
                            onOpenActionSheet = { showActionsSheet = false },
                            onTranslate = onTranslate,
                            onClearTranslation = onClearTranslation,
                            showMoreButton = false,
                        )
                    }
                }
            },
            onShowProcess = if (everyday && message.parts.any {
                it is UIMessagePart.Reasoning || it is UIMessagePart.Tool
            }) ({ showProcessSheet = true }) else null,
            onWebViewPreview = {
                val textContent = visibleText.joinToString("\n\n") { it.text }.trim()
                if (textContent.isNotBlank()) {
                    val htmlContent = buildMarkdownPreviewHtml(
                        context = context,
                        markdown = textContent,
                        colorScheme = colorScheme
                    )
                    navController.navigate(Screen.WebView(content = htmlContent.base64Encode()))
                }
            },
            onDismissRequest = {
                showActionsSheet = false
            }
        )
    }

    if (showReactionPicker && onReact != null) {
        val targetSegments = reactionTargetSegment?.takeIf { it.isNotBlank() }?.let { listOf(it) }
            ?: reactionSegments(message, (assistant ?: Assistant()).let {
                if (everyday) it.copy(splitBubbleByLine = true, splitUserBubbleByLine = true) else it
            })
        MessageReactionPicker(
            segments = targetSegments,
            presets = reactionPresets,
            onDismiss = {
                showReactionPicker = false
                reactionTargetSegment = null
            },
            onSelect = { emoji, quote ->
                onReact(emoji, quote)
                showReactionPicker = false
                reactionTargetSegment = null
            },
        )
    }
 
    if (showProcessSheet) {
        ModalBottomSheet(onDismissRequest = { showProcessSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            CompositionLocalProvider(LocalDisplaySettings provides settings.copy(
                chatDisplayMode = ChatDisplayMode.STANDARD,
                showThinkingContent = true,
            )) {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("思考和工具记录", style = MaterialTheme.typography.titleMedium)
                    MessagePartsBlock(
                        assistant = assistant,
                        role = message.role,
                        model = model,
                        parts = message.parts.filter { it is UIMessagePart.Reasoning || it is UIMessagePart.Tool },
                        annotations = emptyList(),
                        loading = loading,
                        conversationId = conversationId?.toString(),
                        onToolApproval = onToolApproval,
                        onToolAnswer = onToolAnswer,
                    )
                }
            }
        }
    }

    if (showSelectCopySheet) {
        ChatMessageCopySheet(
            message = message,
            onDismissRequest = {
                showSelectCopySheet = false
            }
        )
    }
}
