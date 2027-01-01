package me.rerere.rikkahub.service

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDateTime
import me.rerere.rikkahub.data.ai.transformers.readGroupDeviceSnapshot
import me.rerere.rikkahub.data.ai.transformers.isExtraInfoInjectionPart
import me.rerere.rikkahub.data.datastore.SystemToolsSetting
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.ModelType
import me.rerere.ai.ui.GroupReceipt
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.mcp.McpServerConfig
import me.rerere.rikkahub.data.ai.mcp.McpCommonOptions
import me.rerere.rikkahub.data.ai.mcp.McpTool
import me.rerere.rikkahub.data.ai.tools.ToolNaming
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.ConversationConfig
import me.rerere.rikkahub.data.model.GroupContextLimits
import me.rerere.rikkahub.data.model.groupContextLimits
import me.rerere.rikkahub.data.model.toMessageNode
import org.junit.Assert.*
import org.junit.Test
import kotlin.uuid.Uuid

class GroupTurnTest {
    private val a = Assistant(name = "A")
    private val b = Assistant(name = "B")
    private val card = Assistant(name = "Room", groupMembers = listOf(a.id, b.id),
        groupEpochs = mapOf(a.id to Uuid.random(), b.id to Uuid.random()))
    private val user = UIMessage.user("hi").copy(groupAudience = card.audience())
    private val first = UIMessage.assistant("first").copy(groupAudience = card.audience(), groupSpeaker = a.id, groupSpeakerName = "A")

    @Test fun continuationRequiresLoadedGroupAndVisibleRealInput() {
        val empty = Conversation(assistantId = card.id, messageNodes = emptyList())
        val chat = empty.copy(messageNodes = listOf(user.toMessageNode(), first.toMessageNode()))
        assertFalse(canContinueGroup(card, empty))
        assertFalse(canContinueGroup(card, chat.copy(messageNodesLoaded = false)))
        assertFalse(canContinueGroup(a, chat.copy(assistantId = a.id)))
        assertFalse(canContinueGroup(card, chat.copy(assistantId = b.id)))
        assertFalse(canContinueGroup(card.copy(groupEpochs = emptyMap()), chat))
        val pat = me.rerere.ai.ui.UIMessageAnnotation.AvatarInteraction("user", "assistant", first.id.toString())
        val gesture = user.copy(annotations = listOf(pat))
        assertFalse(canContinueGroup(card, empty.copy(messageNodes = listOf(gesture.toMessageNode()))))
        assertTrue(canContinueGroup(card, chat))
    }

    @Test fun continuationUsesOnlyProjectedHistoryAndOneEphemeralTrigger() {
        val mention = user.copy(groupMentionIds = listOf(a.id))
        val raw = listOf(UIMessage.user("private"), mention, first)
        val view = groupHistory(raw, card, a)
        val request = groupContinuationRequest(view)
        assertEquals(view, request.dropLast(1))
        assertEquals(MessageRole.USER, request.last().role)
        assertTrue(request.last().toText().startsWith("<group_continue>"))
        assertTrue(request.all { it.groupMentionIds.isEmpty() && it.getTools().isEmpty() })
        assertTrue(request.none { it.toText().contains("private") })
        assertTrue(raw.none { it.toText().contains("<group_continue>") })
        assertEquals(listOf(a.id), mention.groupMentionIds)
        assertEquals(2, view.size)
    }

    @Test fun continuationCustomPromptDoesNotReplaceSharedPromptOrControlRules() {
        val edited = card.copy(systemPrompt = "共同场景", groupContinuationPrompt = "聊聊晚霞")
        val restored = Json.decodeFromString<Assistant>(Json.encodeToString(edited))
        assertEquals("共同场景", restored.systemPrompt)
        assertTrue(groupContinuationRule(restored).contains("聊聊晚霞"))
        assertTrue(groupContinuationRule(restored).contains("[SKIP]"))
        assertEquals(groupContinuationRule(card), groupContinuationRule(edited.copy(groupContinuationPrompt = "  ")))
    }

    @Test fun continuationYieldsToPeerAndStopsAtQueueEvenDuringFirstPass() {
        val peer = first.copy(id = Uuid.random(), groupSpeaker = b.id, groupSpeakerName = "B")
        assertEquals(1, lastGroupSpeaker(listOf(user, first, peer), card))
        assertEquals(0, lastGroupSpeaker(listOf(user, first, peer),
            card.copy(groupEpochs = card.groupEpochs + (b.id to Uuid.random()))))
        for (mode in listOf("fixed", "random", "rotate")) {
            for (prior in 0..1) {
                val floor = GroupFloor.continuation(2, mode, prior, true, 4, java.util.Random(2))
                assertEquals(1 - prior, floor.next(false))
                assertTrue(floor.maySkip())
                floor.finish(true, false)
                assertEquals(-1, floor.next(true))
            }
        }
    }

    @Test fun continuationCanEndSilentlyOrAtItsOwnCap() {
        for (free in listOf(true, false)) for (quiet in listOf(true, false)) {
            val floor = GroupFloor.continuation(2, "fixed", 0, free, 5, java.util.Random(7))
            val attempts = if (free && !quiet) 5 else 2
            repeat(attempts) { i ->
                assertEquals(1 - i % 2, floor.next(false))
                assertTrue(floor.maySkip())
                floor.finish(!quiet, quiet)
            }
            assertEquals(-1, floor.next(false))
            assertEquals(if (quiet) 0 else attempts, floor.count())
        }
    }

    @Test fun newMessageCancelsWaitingContinuationWithoutConsumingPendingInput() = runBlocking {
        val queue = MessageQueue()
        try {
            withTimeout(3000L) {
                val waiting = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                    interruptOnGroupInput<Unit>(queue) { kotlinx.coroutines.awaitCancellation() }
                }
                val input = requireNotNull(queue.enqueue(user.parts))
                waiting.join()
                assertTrue(waiting.isCancelled)
                assertSame(input, queue.state.value.messages.single())
                var sent = false
                val stale = launch { interruptOnGroupInput(queue) { sent = true } }
                stale.join()
                assertTrue(stale.isCancelled)
                assertFalse(sent)
                assertSame(input, queue.takeNext())
                queue.complete(input.id, "ok")
                assertEquals("ok", interruptOnGroupInput(queue) { "ok" })
            }
        } finally { queue.clear() }
    }

    @Test fun groupSnapshotIsOptInAndDoesNotRereadOnFollowUp() {
        var clockReads = 0
        var batteryReads = 0
        val on = SystemToolsSetting(extraInfoInjectionEnabled = true, timeContextInjectionEnabled = true,
            batteryContextInjectionEnabled = true)
        fun read(settings: SystemToolsSetting) = readGroupDeviceSnapshot(settings,
            { clockReads++; "13:00" }, { batteryReads++; "电量：40%\n状态：未充电\n温度：24°C" })
        assertNull(read(on.copy(extraInfoInjectionEnabled = false)).forRequest(on, false))
        val other = on.copy(timeContextInjectionEnabled = false, batteryContextInjectionEnabled = false,
            notificationsContextInjectionEnabled = true, screenTextContextInjectionEnabled = true,
            locationContextInjectionEnabled = true, weatherContextInjectionEnabled = true)
        assertNull(read(other).forRequest(on, false))
        assertEquals(0, clockReads + batteryReads)
        val once = read(on)
        repeat(2) { assertEquals("13:00；电量40% 未充电 24°C", once.forRequest(on, false)) }
        assertEquals("13:00", once.forRequest(on, true))
        assertNull(once.forRequest(on.copy(extraInfoInjectionEnabled = false), false))
        assertNull(once.forRequest(other, false))
        assertEquals(1, clockReads)
        assertEquals(1, batteryReads)
    }

    @Test fun disabledAndFailedSourcesDoNotLeakIntoRequests() {
        val on = SystemToolsSetting(extraInfoInjectionEnabled = true, timeContextInjectionEnabled = true,
            batteryContextInjectionEnabled = true)
        val partial = readGroupDeviceSnapshot(on, { "10:00" }, { error("private error") })
        assertEquals("10:00", partial.forRequest(on, false))
        val battery = readGroupDeviceSnapshot(on.copy(timeContextInjectionEnabled = false), { "wrong" }, { "70%" })
        assertEquals("70%", battery.forRequest(on, false))
        assertNull(battery.forRequest(on, true))
        val failure = runCatching {
            readGroupDeviceSnapshot(on, { throw kotlinx.coroutines.CancellationException("stop") }, { "70%" })
        }.exceptionOrNull()
        assertTrue(failure is kotlinx.coroutines.CancellationException)
    }

    @Test fun groupHintStaysOnCurrentRealUserOnlyAndOutOfStoredHistory() {
        val earlier = user.copy(id = Uuid.random())
        val raw = listOf(earlier, user, first)
        val request = groupHistory(raw, card, b, inputId = user.id, hint = "14:00")
        assertEquals(3, request.size)
        assertEquals(1, request.flatMap { it.parts }.count { it.isExtraInfoInjectionPart() })
        assertTrue(request[1].toText().contains("14:00"))
        assertFalse(request.last().toText().contains("14:00"))
        assertFalse(groupHistory(raw, card, b, inputId = first.id, hint = "14:00").any { it.toText().contains("14:00") })
        assertFalse(groupHistory(raw, card, b, inputId = null, hint = "14:00").any { it.toText().contains("14:00") })
        assertTrue(raw.none { it.toText().contains("14:00") })
        assertFalse(floorContext(card, listOf("A", "B"), raw).contains("14:00"))
        val rejoined = card.copy(groupEpochs = card.groupEpochs + (b.id to Uuid.random()))
        assertTrue(groupHistory(raw, rejoined, b, inputId = user.id, hint = "14:00").isEmpty())
    }

    @Test fun replyIntervalUsesOwnFinishTimeAndNeverMistakesAPeerForTheUser() {
        val actor = a.copy(enableTimeReminder = true, timeReminderIntervalMinutes = 5)
        val sent = first.copy(createdAt = LocalDateTime(2026, 12, 1, 12, 0), finishedAt = LocalDateTime(2026, 12, 1, 12, 2))
        val peer = first.copy(id = Uuid.random(), groupSpeaker = b.id, createdAt = LocalDateTime(2026, 12, 1, 12, 6))
        val later = user.copy(createdAt = LocalDateTime(2026, 12, 1, 12, 7))
        val turn = listOf(sent, peer, later)
        assertEquals("距你上次群回复5分钟", groupGapHint(turn, card, actor))
        assertNull(groupGapHint(turn, card, actor.copy(enableTimeReminder = false)))
        assertNull(groupGapHint(turn, card, actor.copy(timeReminderIntervalMinutes = 6)))
        assertNull(groupGapHint(turn, card, b.copy(enableTimeReminder = true, timeReminderIntervalMinutes = 5)))
        assertNull(groupGapHint(listOf(sent, peer), card, actor))
        assertNull(groupGapHint(turn + later.copy(id = Uuid.random()), card, actor))
        assertNull(groupGapHint(listOf(sent.copy(groupAudience = emptyList()), later), card, actor))
    }

    @Test fun groupedToolLabelsKeepVisibilityAndDisambiguateSameName() {
        val room = card.copy(groupToolVisibility = mapOf("x" to "action", "y" to "public"))
        val left = ToolNaming.buildMcpToolName(Uuid.random(), "read")
        val right = ToolNaming.buildMcpToolName(Uuid.random(), "read")
        val summary = groupToolSummary(room, linkedMapOf("one" to "x", "two" to "x", left to "y", right to null))
        assertEquals("仅动作：one、two；公开参数与结果：$left；私密：$right", summary)
    }

    @Test fun mediaOnlyAndMixedInputsKeepTextMentionsButDoNotUseTranscriptsForRouting() {
        val image = UIMessagePart.Image("file:///upload/photo.png")
        val audio = UIMessagePart.Audio("file:///upload/file.mp3")
        val voice = UIMessagePart.VoiceMessage("/voice_messages/test.wav", 700, "@A hello")
        val roster = listOf(a.id to "A", b.id to "B")
        val mixed = listOf(image, UIMessagePart.Text("@B 看图"), voice)
        for (part in listOf(image, audio, voice)) assertTrue(isGroupInput(listOf(part)))
        assertTrue(isGroupInput(mixed))
        assertEquals(listOf(b.id), groupInputMentions(MessageRole.USER, mixed, roster))
        assertTrue(groupInputMentions(MessageRole.USER, listOf(voice), roster).isEmpty())
        val stickerMeta = JsonObject(mapOf(me.rerere.rikkahub.data.files.STICKER_NAME to JsonPrimitive("@A")))
        val stickerParts = listOf(image.copy(metadata = stickerMeta), UIMessagePart.Text("[表情包] @A", metadata = stickerMeta))
        assertTrue(groupInputMentions(MessageRole.USER, stickerParts, roster).isEmpty())
        assertEquals(listOf(b.id), groupInputMentions(MessageRole.USER, stickerParts + UIMessagePart.Text("@B 你好"), roster))
        assertTrue(groupInputMentions(MessageRole.USER, listOf(UIMessagePart.Text("![@A](https://example.org/a.png)")), roster).isEmpty())
        assertFalse(isGroupInput(emptyList()))
        assertFalse(isGroupInput(listOf(UIMessagePart.Text("  "))))
        assertFalse(isGroupInput(listOf(image, UIMessagePart.Audio(""))))
        assertFalse(isGroupInput(listOf(image, UIMessagePart.Video("unsupported"))))
        assertFalse(isGroupInput(listOf(UIMessagePart.Document("file:///x", "x"))))
        assertEquals("[图片]", groupInputTitle(user.copy(parts = listOf(image))))
        assertEquals("[语音]", groupInputTitle(user.copy(parts = listOf(voice))))
        assertEquals("@B 看图", groupInputTitle(user.copy(parts = mixed)))
    }

    @Test fun photosRespectCurrentMemberVisionAndDoNotEnterPlanner() {
        val photos = listOf("first.png", "second.png").map { UIMessagePart.Image("file:///upload/$it") }
        val line = user.copy(parts = listOf(UIMessagePart.Text("look")) + photos)
        val raw = listOf(line)
        val vision = groupHistory(raw, card, a, true).single()
        assertEquals(photos, vision.parts.filterIsInstance<UIMessagePart.Image>())
        assertEquals(photos.last(), groupHistory(raw, card, b.copy(maxContextImages = 1), true)
            .single().parts.filterIsInstance<UIMessagePart.Image>().single())
        val plain = groupHistory(raw, card, b).single()
        assertTrue(plain.toText().contains("look") && plain.toText().contains("图片未传入模型"))
        assertTrue(plain.parts.none { it is UIMessagePart.Image })
        assertFalse(floorContext(card, listOf("A", "B"), raw).contains(".png"))
        val sticker = user.copy(parts = listOf(photos.first().copy(metadata = JsonObject(mapOf("group_sticker" to JsonPrimitive(true))))))
        assertEquals("[表情包]", groupInputTitle(sticker))
        assertTrue(groupHistory(listOf(sticker), card, b).single().toText().contains("表情包"))
        assertNull(groupHistory(listOf(sticker), card, a, true).single().parts.filterIsInstance<UIMessagePart.Image>().single().metadata)
    }

    @Test fun missingFilesAndRejoinedMembersNeverExposeRecordingOrPath() {
        val voice = UIMessagePart.VoiceMessage("/secret/record.wav", 1500, "voice fallback")
        val image = UIMessagePart.Image("file:///secret/img.png")
        val input = user.copy(parts = listOf(voice, image))
        val missing = groupHistory(listOf(input), card, a, true, userMediaAvailable = { false }).single()
        assertTrue(missing.parts.all { it is UIMessagePart.Text })
        assertTrue(missing.toText().contains("voice fallback"))
        assertFalse(missing.toText().contains("secret"))
        assertEquals(listOf(image), groupProjection(input, card, a, forAttachments = true))
        assertTrue(groupProjection(input, card, a, forAttachments = true, userMediaAvailable = { false }).isEmpty())
        assertTrue(groupProjection(first.copy(parts = listOf(voice)), card, b).isEmpty())
        assertFalse(floorContext(card, listOf("A", "B"), listOf(input)).contains("voice fallback"))
        val rejoined = card.copy(groupEpochs = card.groupEpochs + (b.id to Uuid.random()))
        assertTrue(groupHistory(listOf(input), rejoined, b, true, userMediaAvailable = { error("must not read") }).isEmpty())
        assertEquals(listOf(voice, image), input.parts)
    }

    @Test fun usageIsPerSpeakerAndRegenerationAndNeverEntersTheNextRequest() {
        val usage = GroupReplyUsage()
        assertNull(usage.result())
        usage.record(TokenUsage(20, 5, 4, 26))
        usage.record(TokenUsage(35, 6, 9, 0))
        assertEquals(TokenUsage(55, 11, 13, 67), usage.result())
        val saved = first.copy(usage = usage.result())
        val restored = Json.decodeFromString<UIMessage>(Json.encodeToString(saved))
        assertEquals(usage.result(), restored.usage)
        assertNull(groupHistory(listOf(user, restored), card, b).last().usage)
        assertNull(GroupReplyUsage().result())
        usage.record(null)
        assertNull(usage.result())
        assertNull(GroupReplyUsage().apply { record(TokenUsage()) }.result())
    }

    @Test fun groupCapsOnlyTightenEachMemberAndRoundTripWithoutChangingOtherFields() {
        val original = ConversationConfig(temperature = 0.62f, maxTokens = 777, streamOutput = false)
        val cap = GroupContextLimits(30, 3, 1)
        val loaded = Json.decodeFromString<ConversationConfig>(Json.encodeToString(cap.applyTo(original)))
        assertEquals(cap, loaded.groupContextLimits())
        assertEquals(original, GroupContextLimits().applyTo(loaded))
        val alice = a.copy(contextMessageSize = 100, maxContextImages = 2, maxContextVoices = 0)
        assertEquals(alice.copy(contextMessageSize = 30, maxContextVoices = 1), cap.forMember(alice))
        assertEquals(alice, GroupContextLimits().forMember(alice))
        assertEquals(100, alice.contextMessageSize)
        assertEquals(GroupContextLimits(), Json.decodeFromString<ConversationConfig>("{}").groupContextLimits())
    }

    @Test fun roomCapsAreAppliedToVisibleMessagesAndImageBrowser() {
        val history = (1..42).map { n -> user.copy(id = Uuid.random(), parts = listOf(
            UIMessagePart.Text("line-$n"), UIMessagePart.Image("file:///upload/$n.png"))) }
        val unrestricted = GroupContextLimits().forMember(a)
        assertEquals(42, groupHistory(history, card, unrestricted, true).size)
        val limited = GroupContextLimits(3, 1, 2).forMember(a)
        val request = groupHistory(history, card, limited, true)
        val browser = groupAttachmentHistory(history, card, limited) { true }
        for (messages in listOf(request, browser)) {
            assertEquals(3, messages.size)
            assertEquals("file:///upload/42.png", messages.flatMap { it.parts }.filterIsInstance<UIMessagePart.Image>().single().url)
        }
        val rejoined = card.copy(groupEpochs = card.groupEpochs + (a.id to Uuid.random()))
        assertTrue(groupAttachmentHistory(history, rejoined, limited) { error("not visible") }.isEmpty())
        assertEquals(42, history.flatMap { it.parts }.filterIsInstance<UIMessagePart.Image>().size)
    }

    @Test fun cardsAndMembersSerializeAsOrdinaryAssistants() {
        val restored = Json.decodeFromString<Assistant>(Json.encodeToString(card))
        assertEquals(card, restored)
        assertNull(Json.decodeFromString<Assistant>("{}").groupMembers)
        assertNull(a.audience())
        assertEquals(first, Json.decodeFromString<UIMessage>(Json.encodeToString(first)))
    }

    @Test fun correctSpeakerWithoutPrivateMessages() {
        val history = listOf(UIMessage.user("private"), user, first)
        val left = groupHistory(history, card, a)
        val right = groupHistory(history, card, b)
        assertEquals(2, left.size)
        assertEquals(2, right.size)
        assertEquals(MessageRole.ASSISTANT, left.last().role)
        assertEquals(MessageRole.USER, right.last().role)
        assertTrue(right.last().toText().contains("A"))
        assertTrue(right.none { it.groupSpeaker != null || it.groupAudience != null })
    }

    @Test fun orderDoesNotChangeVisibilityButRejoiningDoes() {
        val reordered = card.copy(groupMembers = listOf(b.id, a.id))
        assertEquals(2, groupHistory(listOf(user, first), reordered, b).size)
        val rejoined = card.copy(groupEpochs = card.groupEpochs + (b.id to Uuid.random()))
        assertTrue(groupHistory(listOf(user, first), rejoined, b).isEmpty())
        assertTrue(runCatching { groupHistory(listOf(user), card, Assistant()) }.isFailure)
    }

    @Test fun regularConversationNodesSupportPerSpeakerRegenerationAndSeparateThreads() {
        val node = first.toMessageNode()
        val thread = Conversation(assistantId = card.id, messageNodes = listOf(user.toMessageNode(), node))
        val replacement = first.copy(id = Uuid.random())
        val after = thread.updateCurrentMessages(listOf(replacement), mapOf(replacement.id to node.id))
        assertEquals(2, after.messageNodes.size)
        assertEquals(2, after.messageNodes.last().messages.size)
        assertEquals(replacement, after.currentMessages.last())
        assertTrue(Conversation(assistantId = card.id, messageNodes = emptyList()).currentMessages.isEmpty())
    }

    @Test fun sameToolNameNeverGrantsAnotherMembersBinding() {
        val spec = McpTool(name = "read")
        val opts = McpCommonOptions(tools = listOf(spec))
        val left = McpServerConfig.SseTransportServer(commonOptions = opts)
        val right = McpServerConfig.SseTransportServer(commonOptions = opts)
        val servers = listOf(left, right)
        val alice = a.copy(mcpServers = setOf(left.id))
        val bob = b.copy(mcpServers = setOf(right.id))
        assertTrue(groupAllows(alice, servers, left.id, "read"))
        assertFalse(groupAllows(bob, servers, left.id, "read"))
        assertTrue(groupAllows(bob, servers, right.id, "read"))
        assertFalse(groupAllows(alice, servers, right.id, "read"))
        assertFalse(groupAllows(a, servers, left.id, "read"))
        assertFalse(groupAllows(alice, listOf(left.copy(commonOptions = opts.copy(enable = false))), left.id, "read"))
        val off = opts.copy(tools = listOf(spec.copy(enable = false)))
        assertFalse(groupAllows(alice, listOf(left.copy(commonOptions = off)), left.id, "read"))
    }

    @Test fun onlyPublicTextReachesNextSpeaker() {
        val raw = UIMessagePart.Tool("id", "read", "{}", listOf(UIMessagePart.Text("private receipt")))
        val public = groupPublicParts("answer", listOf(UIMessagePart.Image("file:///example.png")))
        assertEquals(2, public.size)
        val next = groupHistory(listOf(user, first.copy(parts = public + raw)), card, b).last()
        assertTrue(next.toText().contains("answer"))
        assertFalse(next.toText().contains("private receipt"))
        assertTrue(next.parts.all { it is UIMessagePart.Text })
    }

    @Test fun gallerySignatureAndRepeatGuardArePerSpeaker() {
        val name = ToolNaming.buildPluginToolName("com.orangechat.plugin.photo-gallery", "comment_photo")
        val args = signedGroupArguments(name, JsonObject(mapOf("author" to JsonPrimitive("B"))), "A")
        assertEquals(JsonPrimitive("A"), args["author"])
        val call = UIMessagePart.Tool("one", name, args.toString())
        val guard = GroupCallGuard()
        assertTrue(guard.claim(call, args))
        assertFalse(guard.claim(call, args))
        assertFalse(guard.claim(call.copy(toolCallId = "two"), args))
        assertTrue(GroupCallGuard().claim(call, args))
    }

    @Test fun firstApprovalDecisionWinsAndDoesNotReachNextSpeaker() = runBlocking {
        val firstRequest = GroupToolPrompt("A", "read")
        val nextRequest = GroupToolPrompt("B", "read")
        firstRequest.decide(false)
        firstRequest.decide(true)
        nextRequest.decide(true)
        assertFalse(firstRequest.await())
        assertTrue(nextRequest.await())
    }

    private val gallery = groupPluginKey("com.orangechat.plugin.photo-gallery")
    private fun record(mode: String) = GroupReceipt(gallery, mode, "查看照片", """{"query":"ARG_MARK"}""",
        listOf(UIMessagePart.Text("RESULT_MARK"), UIMessagePart.Image("file:///mock-photo.jpg")), "done")
    private fun room(mode: String) = card.copy(groupToolVisibility = mapOf(gallery to mode))

    @Test fun privateReceiptNeverOpensWhenRuleIsRelaxedOrMemberRejoins() {
        val line = first.copy(groupReceipts = listOf(record("private")))
        val restored = Json.decodeFromString<UIMessage>(Json.encodeToString(line))
        assertEquals(line, restored)
        val other = groupHistory(listOf(user, restored), room("public"), b, true).last()
        assertTrue(other.toText().contains("first"))
        assertFalse(Json.encodeToString(other).contains("MARK"))
        assertFalse(other.toText().contains("查看照片"))
        assertTrue(other.groupReceipts.isEmpty())
        assertTrue(other.parts.none { it is UIMessagePart.Image })
        val owner = groupHistory(listOf(user, restored), room("private"), a, true).last()
        assertTrue(owner.toText().contains("RESULT_MARK"))
        val rejoin = card.copy(groupEpochs = card.groupEpochs + (a.id to Uuid.random()))
        assertTrue(groupProjection(restored, rejoin, a).isEmpty())
    }

    @Test fun actionOnlyDoesNotLeakIntoPromptOrAttachmentBrowser() {
        for (modes in listOf("action" to "public", "public" to "action", "action" to "action")) {
            val line = first.copy(groupReceipts = listOf(record(modes.first)))
            val group = room(modes.second)
            val other = groupHistory(listOf(user, line), group, b, true).last()
            assertTrue(other.toText().contains("查看照片"))
            assertFalse(Json.encodeToString(other).contains("MARK"))
            assertTrue(other.parts.none { it is UIMessagePart.Image })
            assertTrue(groupProjection(line, group, b, forAttachments = true).none { it is UIMessagePart.Image })
        }
    }

    @Test fun publicImagesAndArgumentsReachVisionNotTextOnlyAndNeverBecomeToolCalls() {
        val line = first.copy(groupReceipts = listOf(record("public")))
        val group = room("public")
        val other = groupHistory(listOf(user, line), group, b, true).last()
        assertTrue(other.toText().contains("ARG_MARK"))
        assertTrue(other.toText().contains("RESULT_MARK"))
        assertEquals(1, other.parts.filterIsInstance<UIMessagePart.Image>().size)
        assertTrue(other.getTools().isEmpty() && other.groupReceipts.isEmpty())
        assertTrue(groupProjection(line, group, b, true).any { it is UIMessagePart.Image })
        val plain = groupHistory(listOf(user, line), group, b).last()
        assertTrue(plain.parts.none { it is UIMessagePart.Image })
        assertTrue(plain.toText().contains("图片未传入模型"))
        val restricted = groupHistory(listOf(user, line), room("private"), b, true).last()
        assertFalse(restricted.toText().contains("查看照片"))
        assertTrue(restricted.parts.none { it is UIMessagePart.Image })
    }

    @Test fun sourceAndMemberKeysAreIndependentAndSurviveSerialization() {
        val server = Uuid.random()
        val left = groupMcpKey(card, a.id, server)
        val right = groupMcpKey(card, b.id, server)
        val group = card.copy(groupToolVisibility = mapOf(left to "private", right to "public"))
        assertEquals(group, Json.decodeFromString<Assistant>(Json.encodeToString(group)))
        val name = ToolNaming.buildMcpToolName(server, "read")
        assertEquals(left, groupSource(group, a.copy(mcpServers = setOf(server)), name))
        assertEquals("private", groupMode(group, left))
        assertEquals("public", groupMode(group, right))
        assertEquals("action", groupMode(card, right))
        assertEquals("private", groupMode(group, null))
        assertEquals(gallery, groupSource(group, b,
            ToolNaming.buildPluginToolName("com.orangechat.plugin.photo-gallery", "view_photo")))
        assertEquals("action", groupMode(group, gallery))
    }

    @Test fun failedAndRejectedCallsStayLocalAndImageLimitsUseNewestFirst() {
        val group = room("public")
        for (state in listOf("started", "denied")) {
            val line = first.copy(groupReceipts = listOf(record("public").copy(state = state)))
            assertEquals(listOf(UIMessagePart.Text("first")), groupProjection(line, group, b))
        }
        val one = first.copy(groupReceipts = listOf(record("public")))
        val two = first.copy(id = Uuid.random(), groupReceipts = listOf(record("public").copy(
            output = listOf(UIMessagePart.Image("file:///newest.jpg")))))
        val history = groupHistory(listOf(user, one, two), group, b.copy(maxContextImages = 1), true)
        assertEquals("file:///newest.jpg", history.flatMap { it.parts }.filterIsInstance<UIMessagePart.Image>().single().url)
    }

    @Test fun sharedPayloadOmitsKnownSensitiveFields() {
        val text = groupSharedText("""{"nested":{"api_key":"HIDDEN","ok":"shown"},"authorization":"HIDDEN"}""")
        assertFalse(text.contains("HIDDEN"))
        assertTrue(text.contains("shown"))
    }

    @Test fun plannerSeesOnlyCommonFinalTextNotReceiptsOrPortraits() {
        val line = first.copy(groupReceipts = listOf(record("public"), record("private")),
            parts = listOf(UIMessagePart.Text("public line"), UIMessagePart.Image("file:///secret.jpg"),
                UIMessagePart.Tool("x", "lookup", "private arguments")))
        val older = UIMessage.user("old epoch").copy(groupAudience = listOf(card.groupEpochs.getValue(a.id)))
        val result = floorContext(card, listOf("A", "B"), listOf(UIMessage.user("private chat"), older, user, line))
        assertTrue(result.contains("public line"))
        assertTrue(result.contains("hi"))
        for (marker in listOf("old epoch", "private", "secret.jpg", "ARG_MARK", "RESULT_MARK", "查看照片")) {
            assertFalse(result.contains(marker))
        }
    }

    @Test fun plannerWindowIsLimitedAndRotationUsesActualFirstSpeaker() {
        val lines = (1..8).map { user.copy(parts = listOf(UIMessagePart.Text("line-$it"))) }
        val result = floorContext(card, listOf("A", "B"), lines)
        assertFalse(result.contains("line-2"))
        assertTrue(result.contains("line-3") && result.contains("line-8"))
        val second = first.copy(groupSpeaker = b.id, groupSpeakerName = "B")
        assertEquals(1, previousOpener(listOf(user, second, first, user), card))
        assertEquals(-1, previousOpener(listOf(user), card))
    }

    @Test fun v6DefaultsAndNewGroupSettingsRoundTrip() {
        val old = Json.decodeFromString<Assistant>("{}")
        assertEquals("fixed", old.groupOrder)
        assertNull(old.groupPlannerId)
        assertFalse(old.groupFreeReply || old.groupAllowSilence)
        val edited = card.copy(groupPlannerId = Uuid.random(), groupOrder = "random", groupFreeReply = true,
            groupReplyLimit = 6, groupAllowSilence = true)
        assertEquals(edited, Json.decodeFromString<Assistant>(Json.encodeToString(edited)))
    }

    @Test fun plannerCannotInjectAQueueOrOverrideRegeneration() {
        for (bad in listOf("0", "01", "3", "2,1", "A", "1 followed by B")) {
            assertEquals(-1, GroupFloor.parseChoice(bad, 2))
        }
        val chosen = GroupFloor.parseChoice(" 2 ", 2)
        val floor = GroupFloor(2, "fixed", -1, chosen, -1, true, false, 4, java.util.Random(1))
        for (i in 0 until 4) {
            assertEquals(1 - i % 2, floor.next(false))
            assertEquals(i >= 2, floor.maySkip())
            floor.finish(true, false)
        }
        assertEquals(-1, floor.next(false))
        val retry = GroupFloor(2, "random", -1, chosen, 0, true, true, 4, java.util.Random(1))
        assertEquals(0, retry.next(false))
        assertFalse(retry.maySkip())
        retry.finish(true, false)
        assertEquals(-1, retry.next(false))
    }

    @Test fun voluntarySilenceAndQueuedInputEndTheRound() {
        for (silence in listOf(false, true)) {
            val floor = GroupFloor(2, "rotate", 0, -1, -1, true, silence, 4, java.util.Random(2))
            assertEquals(1, floor.next(false))
            floor.finish(!silence, silence)
            assertEquals(0, floor.next(false))
            floor.finish(!silence, silence)
            assertEquals(-1, floor.next(!silence))
            assertTrue(floor.completedNormally())
        }
        val floor = GroupFloor(2, "random", -1, -1, -1, true, false, 7, java.util.Random(3))
        repeat(2) { assertTrue(floor.next(false) >= 0); floor.finish(true, false) }
        assertTrue(floor.next(false) >= 0 && floor.maySkip())
        floor.finish(false, true)
        assertEquals(-1, floor.next(false))
        assertEquals(2, floor.count())
    }

    @Test fun mentionsOnlyAddressSelectedMembersInOrderOnce() {
        val list = listOf(a.id to "A", b.id to "B")
        val ids = mentionedMembers("@B，@A @B hi", list)
        assertEquals(listOf(b.id, a.id), ids)
        val queued = user.copy(groupMentionIds = ids)
        assertEquals(queued, Json.decodeFromString<UIMessage>(Json.encodeToString(queued)))
        assertTrue(groupHistory(listOf(queued), card, b).single().groupMentionIds.isEmpty())
        val floor = GroupFloor(2, listOf(1, 1))
        assertEquals(1, floor.next(false))
        assertFalse(floor.maySkip())
        floor.finish(true, false)
        assertEquals(-1, floor.next(false))
    }

    @Test fun editsReplaceOrClearMentionsAndPreserveOriginalAudience() {
        val roster = listOf(a.id to "A", b.id to "B")
        val old = user.copy(groupMentionIds = listOf(a.id))
        fun edit(text: String): UIMessage {
            val parts = listOf(UIMessagePart.Text(text))
            return old.copy(parts = parts, groupMentionIds = groupInputMentions(old.role, parts, roster))
        }
        val changed = edit("> @A\n＠B hello @B")
        assertEquals(listOf(1), checkedMentionTargets(card, changed))
        assertEquals(listOf(0), checkedMentionTargets(card, old))
        assertTrue(checkedMentionTargets(card, edit("hi everyone")).isEmpty())
        assertTrue(groupInputMentions(MessageRole.ASSISTANT, changed.parts, roster).isEmpty())
        val rejoined = card.copy(groupEpochs = card.groupEpochs + (b.id to Uuid.random()))
        assertTrue(runCatching { checkedMentionTargets(rejoined, changed) }.isFailure)
        assertTrue(runCatching { checkedMentionTargets(card.copy(groupMembers = listOf(a.id)), changed) }.isFailure)
    }

    @Test fun plannerAvailabilityMatchesChatModelAndProvider() {
        val model = Model(modelId = "planner")
        val provider = ProviderSetting.OpenAI(models = listOf(model))
        assertEquals(model, groupPlanner(model.id, listOf(provider))?.first)
        assertNull(groupPlanner(null, listOf(provider)))
        assertNull(groupPlanner(model.id, emptyList()))
        assertNull(groupPlanner(model.id, listOf(provider.copy(enabled = false))))
        assertNull(groupPlanner(model.id, listOf(provider.copy(models = listOf(model.copy(type = ModelType.IMAGE))))))
    }

    @Test fun ignoreQuotedMentionsMailAndCode() {
        val list = listOf(a.id to "A", b.id to "B")
        assertTrue(mentionedMembers("> @A\nname@B.org `@B` @AB", list).isEmpty())
        assertEquals(listOf(b.id), mentionedMembers("```\n@A\n```\n＠B 你好", list))
        assertEquals(1, GroupFloor.directAddress("B，你怎么看A？", listOf("A", "B")))
    }

    @Test fun avatarMustBelongToActiveMemberAndCurrentBranch() {
        val event = me.rerere.ai.ui.UIMessageAnnotation.AvatarInteraction("user", "assistant", first.id.toString())
        val people = listOf(a, b)
        assertEquals(a, checkedPatTarget(card, listOf(user, first), people, event))
        assertNull(checkedPatTarget(card, listOf(user), people, event))
        assertNull(groupPatMember(card, first, listOf(a.copy(enableAvatarInteractions = false), b)))
        val rejoined = card.copy(groupEpochs = card.groupEpochs + (a.id to Uuid.random()))
        assertNull(groupPatMember(rejoined, first, people))
        val gesture = user.copy(annotations = listOf(event), parts = listOf(UIMessagePart.Text("你拍了拍A")))
        assertTrue(groupHistory(listOf(gesture), card, b).single().toText().contains("用户拍了拍A"))
    }

    @Test fun patUsesActorAndRecipientCardsAndIsNeverReplayedAsATool() {
        val left = a.copy(assistantInteractionAction = "摸了摸", assistantInteractionSuffix = "的头")
        val right = b.copy(userInteractionAction = "戳了戳", userInteractionSuffix = "的肩膀")
        assertEquals("A摸了摸用户的头", groupPatText(left, null, "用户"))
        val text = groupPatText(left, right, "用户")
        assertEquals("A戳了戳B的肩膀", text)
        assertTrue(runCatching { groupPatText(left, left, "用户") }.isFailure)
        assertTrue(runCatching { groupPatText(left, right.copy(enableAvatarInteractions = false), "用户") }.isFailure)
        val event = GroupReceipt(GROUP_PAT, "public", "拍一拍", "local-anchor", listOf(UIMessagePart.Text(text)), "done")
        val msg = first.copy(groupReceipts = listOf(event))
        val view = groupHistory(listOf(user, msg), card, b).last()
        assertTrue(view.toText().contains(text))
        assertFalse(view.toText().contains("local-anchor"))
        assertTrue(view.getTools().isEmpty() && view.groupReceipts.isEmpty())
        assertNull(event.copy(state = "denied").patNotice())
    }
}
