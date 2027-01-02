package me.rerere.rikkahub.data.service

import android.app.Application
import android.content.Intent
import android.os.Looper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.ImageGenerationParams
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.Provider
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.ImageGenerationResult
import me.rerere.ai.ui.MessageChunk
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessageChoice
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.ai.transformers.speechText
import me.rerere.rikkahub.data.datastore.AssistantProactiveConfig
import me.rerere.rikkahub.data.datastore.ProactiveGlobalPolicy
import me.rerere.rikkahub.data.datastore.ProactiveMessageSetting
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.toMessageNode
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.di.appModule
import me.rerere.rikkahub.di.dataSourceModule
import me.rerere.rikkahub.di.repositoryModule
import me.rerere.rikkahub.plugin.di.pluginModule
import me.rerere.rikkahub.service.ChatService
import me.rerere.rikkahub.testing.TestAndroidKeyStore
import me.rerere.rikkahub.utils.JsonInstant
import java.security.Security
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import java.util.Collections
import kotlin.uuid.Uuid

/** Real service entry, production Koin graph, real DataStore/Room/ChatService; only the network is fake. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ProactiveMessageServiceIntegrationTest {
    private lateinit var app: Application
    private lateinit var database: AppDatabase
    private lateinit var settings: SettingsStore
    private lateinit var repository: ConversationRepository
    private lateinit var chat: ChatService
    private lateinit var scope: AppScope
    private lateinit var controller: ServiceController<ProactiveMessageTriggerService>
    private val keyStoreProvider = TestAndroidKeyStore.TestProvider()
    private val provider = RecordingProvider()
    private var startId = 0

    @Before fun setUp() {
        stopKoin()
        Security.addProvider(keyStoreProvider)
        app = ApplicationProvider.getApplicationContext()
        if (runCatching { androidx.work.WorkManager.getInstance(app) }.isFailure) {
            androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build())
        }
        database = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).allowMainThreadQueries().build()
        // Production repository indexing uses this table; no native tokenizer is needed in a JVM fixture.
        database.openHelper.writableDatabase.execSQL(
            "CREATE TABLE message_fts(text TEXT, node_id TEXT, message_id TEXT, conversation_id TEXT, title TEXT, update_at TEXT)",
        )
        startKoin {
            androidContext(app)
            allowOverride(true)
            modules(appModule, dataSourceModule, repositoryModule, pluginModule, module {
                single<AppDatabase> { database }
                // Robolectric ApplicationInfo can expose a null nativeLibraryDir, while the
                // production WorkspaceRepository eagerly wraps it in File(...).
                single<me.rerere.workspace.WorkspaceManager> {
                    me.rerere.workspace.WorkspaceManager(java.io.File(app.filesDir, "workspaces-test"))
                }
                single<ProviderManager> {
                    ProviderManager(OkHttpClient(), app).also { it.registerProvider("openai", provider) }
                }
            })
        }
        val koin = GlobalContext.get()
        scope = koin.get()
        settings = koin.get()
        repository = koin.get()
        // Prewarm on the real Robolectric main thread, as production startup does.
        chat = koin.get()
        controller = Robolectric.buildService(ProactiveMessageTriggerService::class.java).create()
        ProactiveTaskExecutor.initialize(app)
    }

    @After fun tearDown() {
        // Observe only the lifecycle Job so non-cancellable service cleanup finishes before Room closes.
        // This is not an injected fake or a bypass of onStartCommand / generation / persistence.
        if (::controller.isInitialized) {
            val field = ProactiveMessageTriggerService::class.java.getDeclaredField("serviceJob").apply { isAccessible = true }
            val serviceJob = field.get(controller.get()) as Job
            controller.destroy()
            runBlocking { withTimeout(20_000) { serviceJob.join() } }
        }
        if (::chat.isInitialized) chat.cleanup()
        if (::scope.isInitialized) {
            val scopeJob = scope.coroutineContext[Job]
            scope.cancel()
            val deadline = System.nanoTime() + 10_000_000_000L
            while (scopeJob?.isCompleted == false && System.nanoTime() < deadline) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
            check(scopeJob?.isCompleted != false) { "AppScope did not finish after the main looper was drained" }
        }
        stopKoin()
        if (::database.isInitialized) database.close()
        Security.removeProvider(keyStoreProvider.name)
    }

    private data class Target(val assistant: Assistant, val conversation: Conversation, val model: Model)

    private suspend fun installTargets(count: Int): List<Target> {
        settings.settingsFlowRaw.first()
        val targets = (1..count).map { index ->
            val model = Model(modelId = "integration-model-$index")
            val assistant = Assistant(name = "participant-$index", chatModelId = model.id,
                localTools = emptyList(), enableMessageReactions = false, enableAvatarInteractions = false)
            Target(assistant, Conversation(assistantId = assistant.id, messageNodes = listOf(
                UIMessage.user("original-user-$index").toMessageNode(),
                UIMessage.assistant("original-reply-$index").toMessageNode(),
            )), model)
        }
        val foreground = Assistant(name = "foreground-not-enrolled", chatModelId = targets.first().model.id)
        val providers = targets.mapIndexed { index, target -> ProviderSetting.OpenAI(
            name = "provider-$index", apiKey = "synthetic", models = listOf(target.model),
        ) }
        settings.update(Settings(assistantId = foreground.id, assistants = listOf(foreground) + targets.map { it.assistant },
            chatModelId = targets.first().model.id, providers = providers,
            proactiveMessageSetting = ProactiveMessageSetting(enabled = true, activeHoursEnabled = false,
                fullToolChancePercent = 0, maxFollowUpMessages = 1,
                assistantConfigs = targets.map { AssistantProactiveConfig(it.assistant.id.toString(), it.conversation.id.toString()) },
                globalPolicy = ProactiveGlobalPolicy(budgetZoneId = "UTC", dailyModelTurnLimit = 40))))
        targets.forEach { repository.insertConversation(it.conversation) }
        return targets
    }

    private fun trigger(source: String = "manual") {
        val intent = Intent(app, ProactiveMessageTriggerService::class.java).apply {
            action = ProactiveMessageService.ACTION_PROACTIVE_MESSAGE
            putExtra(ProactiveMessageService.EXTRA_TRIGGER_SOURCE, source)
            putExtra(ProactiveMessageTriggerService.EXTRA_FORCE_TRIGGER, source == "manual")
        }
        assertEquals(android.app.Service.START_NOT_STICKY, controller.get().onStartCommand(intent, 0, ++startId))
    }

    private suspend fun awaitCondition(description: String, predicate: suspend () -> Boolean) {
        withTimeout(20_000) {
            while (!predicate()) {
                // Service runs on real IO; pump only the main-thread work it posts (Settings/ChatService).
                shadowOf(Looper.getMainLooper()).idle()
                delay(20)
            }
        }
        assertTrue(description, predicate())
    }

    private suspend fun awaitBody(target: Target, body: String = "body:${target.model.modelId}") {
        awaitCondition("Room must contain the provider body for ${target.assistant.name}") {
            repository.getConversationById(target.conversation.id)?.currentMessages?.any {
                it.role == MessageRole.ASSISTANT && it.toText().trim() == body
            } == true
        }
    }

    private suspend fun enableWakeupTools(target: Target) {
        settings.update { current -> current.copy(
            forceConfirmToolCalls = false,
            providers = current.providers.map { provider ->
                provider.withModelsForProactiveTest(target.model.id)
            },
            proactiveMessageSetting = current.proactiveMessageSetting.copy(
                allowAiScheduledWakeup = true, toolsOnEveryWakeup = true,
            ),
        ) }
    }

    private fun ProviderSetting.withModelsForProactiveTest(modelId: Uuid): ProviderSetting = when (this) {
        is ProviderSetting.OpenAI -> copy(models = models.map {
            if (it.id == modelId) it.copy(abilities = listOf(me.rerere.ai.provider.ModelAbility.TOOL)) else it
        })
        else -> this
    }

    @Test fun batchedToolsRunPastOldEightCapEvenWithForceConfirmAndKeepToolCardsInChat() = runBlocking {
        val target = installTargets(1).single()
        enableWakeupTools(target)
        // Even with foreground forceConfirmToolCalls=true, proactive runs execute allowed tools directly.
        settings.update { it.copy(forceConfirmToolCalls = true, autoApproveAllTools = false) }
        var observedResults = emptyList<UIMessagePart.Tool>()
        provider.respond = { messages, params ->
            when (provider.requests.size) {
                1 -> {
                    val names = params.tools.map { it.name }.toSet()
                    assertTrue("schedule_proactive_wakeup" in names)
                    assertTrue("activity_history" in names)
                    assertTrue("proactive_memo" in names)
                    assertTrue("generate_image" in names)
                    assertTrue("write_files" in names)
                    assertFalse("ask_user" in names)
                    assertFalse("request_voice_call" in names)
                    UIMessage(role = MessageRole.ASSISTANT, parts = listOf(UIMessagePart.Text("recording game steps")) +
                        (1..10).map {
                            UIMessagePart.Tool("call-$it", "proactive_memo", """{"action":"add","title":"探索任务-$it"}""")
                        })
                }
                2 -> {
                    assertTrue(params.tools.any { it.name == "schedule_proactive_wakeup" })
                    UIMessage(role = MessageRole.ASSISTANT, parts = listOf(
                        UIMessagePart.Tool("call-11", "schedule_proactive_wakeup", """{"action":"cancel"}"""),
                    ))
                }
                else -> {
                    observedResults = messages.flatMap { it.getTools() }
                    UIMessage.assistant("[NOTE:玩了11步]\n[TODO:下次继续去森林]\n[CONTACT] 我回来啦。")
                }
            }
        }
        trigger()
        awaitBody(target, "我回来啦。")
        val saved = repository.getConversationById(target.conversation.id)!!
        // The wake can see all receipts. Only non-private tools belong in the chat bubble.
        assertEquals(target.conversation.currentMessages.size + 1, saved.currentMessages.size)
        val published = saved.currentMessages.last()
        assertEquals("我回来啦。", published.toText().trim())
        assertEquals(listOf("schedule_proactive_wakeup"), published.getTools().map { it.toolName })
        assertFalse(JsonInstant.encodeToString(published).contains("探索任务-"))
        assertTrue(published.getTools().all { it.isExecuted })
        assertEquals(11, observedResults.size)
        val records = ProactiveActivityStore(app, target.assistant.id.toString(), target.conversation.id.toString()).snapshot()
        assertEquals(11, records.single { it.outcome == "决定发送主动消息" }.toolDetails.size)
        val memos = ProactiveMemoStore(app, target.assistant.id.toString(), target.conversation.id.toString()).openMemos()
        assertTrue(memos.any { it.title == "下次继续去森林" })
        assertEquals(10, memos.count { it.title.startsWith("探索任务-") })
        assertEquals(3, provider.requests.size)
    }

    @Test fun lastAutomaticTurnRequestsOnlyTextEvenOnTheFirstStep() = runBlocking {
        val target = installTargets(1).single()
        enableWakeupTools(target)
        settings.update { current ->
            val proactive = current.proactiveMessageSetting
            current.copy(proactiveMessageSetting = proactive.copy(
                globalPolicy = proactive.globalPolicy.copy(dailyModelTurnLimit = 1),
            ))
        }
        val assistantId = target.assistant.id.toString()
        val conversationId = target.conversation.id.toString()
        ProactiveWakeupStore(app).put(ProactiveWakeup(assistantId, conversationId,
            System.currentTimeMillis() - 1000, "收尾"))
        var advertisedTools = emptyList<String>()
        provider.respond = { _, params ->
            advertisedTools = params.tools.map { it.name }
            if ("proactive_memo" in advertisedTools) {
                UIMessage(role = MessageRole.ASSISTANT, parts = listOf(
                    UIMessagePart.Tool("unwanted", "proactive_memo", """{"action":"add","title":"不应执行"}"""),
                ))
            } else UIMessage.assistant("[CONTACT] 今天先到这里。")
        }
        trigger("automatic")
        val store = ProactiveTaskStore(app)
        awaitCondition("final automatic turn must reach a terminal state") {
            store.snapshot().tasks.any { it.status in setOf(
                ProactiveTaskStatus.Sent, ProactiveTaskStatus.Failed, ProactiveTaskStatus.Cancelled,
            ) }
        }
        assertTrue(advertisedTools.isEmpty())
        assertTrue(ProactiveMemoStore(app, assistantId, conversationId).openMemos().isEmpty())
        assertEquals(1, provider.requests.size)
        assertEquals(1, store.snapshot().days.values.sumOf { it.modelTurns })
        assertEquals("今天先到这里。", repository.getConversationById(target.conversation.id)!!.currentMessages.last().toText())
    }

    @Test fun proactiveOnDemandModeMountsCompactSurfaceThenLoadsDeferredGroupDynamically() = runBlocking {
        val target = installTargets(1).single()
        enableWakeupTools(target)
        settings.update { current ->
            current.copy(
                assistants = current.assistants.map { assistant ->
                    if (assistant.id == target.assistant.id) {
                        assistant.copy(
                            toolLoading = me.rerere.rikkahub.data.ai.tools.loading.AssistantToolLoadingConfig(
                                mode = me.rerere.rikkahub.data.ai.tools.loading.ToolLoadingMode.ON_DEMAND,
                            ),
                        )
                    } else {
                        assistant
                    }
                },
                proactiveMessageSetting = current.proactiveMessageSetting.copy(
                    fullToolChancePercent = 100,
                    toolsOnEveryWakeup = true,
                ),
            )
        }
        val observedToolNames = mutableListOf<Set<String>>()
        var step0SystemPrompt = ""
        provider.respond = { messages, params ->
            val names = params.tools.map { it.name }.toSet()
            observedToolNames += names
            when (provider.requests.size) {
                1 -> {
                    step0SystemPrompt = messages.firstOrNull { it.role == MessageRole.SYSTEM }?.toText().orEmpty()
                    assertTrue("search_tools" in names)
                    assertTrue("load_tools" in names)
                    assertTrue("proactive_memo" in names)
                    assertTrue("activity_history" in names)
                    // Non-core builtin groups must stay unmounted at cold start in ON_DEMAND mode.
                    assertFalse("generate_image" in names)
                    assertFalse("write_files" in names)
                    assertTrue(step0SystemPrompt.contains("<tool_catalog>"))
                    UIMessage(
                        role = MessageRole.ASSISTANT,
                        parts = listOf(
                            UIMessagePart.Tool(
                                "od-load-1",
                                me.rerere.rikkahub.data.ai.tools.loading.TOOL_NAME_LOAD_TOOLS,
                                """{"tools":["generate_image"]}""",
                            ),
                        ),
                    )
                }
                2 -> {
                    assertTrue("generate_image" in names)
                    assertFalse("write_files" in names)
                    UIMessage(
                        role = MessageRole.ASSISTANT,
                        parts = listOf(
                            UIMessagePart.Tool(
                                "od-memo-1",
                                "proactive_memo",
                                """{"action":"add","title":"按需加载验证成功"}""",
                            ),
                        ),
                    )
                }
                else -> UIMessage.assistant("[NOTE:按需加载后完成活动]\n[CONTACT] 按需加载测试完成啦。")
            }
        }
        trigger()
        awaitBody(target, "按需加载测试完成啦。")
        assertEquals(3, provider.requests.size)
        assertFalse("generate_image" in observedToolNames[0])
        assertTrue("generate_image" in observedToolNames[1])
        val archive = ProactiveRunArchive(app, target.assistant.id.toString(), target.conversation.id.toString())
        awaitCondition("archive must record completed run") {
            archive.recentSummary().contains("按需加载后完成活动")
        }
        // Meta-tools (load_tools / search_tools) must NOT pollute business recentSummary(),
        // while full archive.read(runId) still preserves complete audit records.
        assertFalse(archive.recentSummary().contains("load_tools"))
        val runsJson = archive.list()["runs"] as kotlinx.serialization.json.JsonArray
        val runId = (runsJson.first() as kotlinx.serialization.json.JsonObject)["run_id"]
            .let { (it as kotlinx.serialization.json.JsonPrimitive).content }
        val fullDetail = (archive.read(runId)["content"] as kotlinx.serialization.json.JsonPrimitive).content
        assertTrue(fullDetail.contains("load_tools"))
    }

    @Test fun requiredContactRepairsWaitOnceWithoutTools() = runBlocking {
        val target = installTargets(1).single()
        enableWakeupTools(target)
        settings.update { it.copy(proactiveMessageSetting = it.proactiveMessageSetting.copy(
            alwaysRespond = true, alwaysRespondPrompt = "分享一本书",
        )) }
        provider.respond = { messages, params ->
            if (provider.requests.size == 1) {
                check(messages.any { it.role == MessageRole.SYSTEM && it.toText().contains("分享一本书") })
                UIMessage.assistant("[NOTE:打算晚点聊]\n[WAIT:30]")
            } else {
                check(params.tools.isEmpty())
                UIMessage.assistant("[CONTACT] 今晚读书吗？")
            }
        }
        trigger()
        awaitBody(target, "今晚读书吗？")
        assertEquals(2, provider.requests.size)
        assertEquals(target.conversation.currentMessages.size + 1,
            repository.getConversationById(target.conversation.id)!!.currentMessages.size)
    }

    @Test fun requiredContactNeverPublishesRepeatedControlMarkers() = runBlocking {
        val target = installTargets(1).single()
        enableWakeupTools(target)
        settings.update { it.copy(proactiveMessageSetting = it.proactiveMessageSetting.copy(alwaysRespond = true)) }
        provider.respond = { _, _ -> UIMessage.assistant(if (provider.requests.size == 1) "[SILENT]" else "[STOP]") }
        trigger()
        awaitCondition("missing response") {
            ProactiveTaskStore(app).snapshot().tasks.any { it.outcome == "empty_response" }
        }
        assertEquals(2, provider.requests.size)
        assertEquals(target.conversation.currentMessages, repository.getConversationById(target.conversation.id)!!.currentMessages)
    }

    @Test fun silentToolActivityPersistsDetailsWithoutChatMessageOrFollowupIncrement() = runBlocking {
        val target = installTargets(1).single()
        enableWakeupTools(target)
        settings.update { it.copy(proactiveMessageSetting = it.proactiveMessageSetting.copy(alwaysRespond = false)) }
        provider.respond = { _, _ ->
            if (provider.requests.size == 1) UIMessage(role = MessageRole.ASSISTANT, parts = listOf(
                UIMessagePart.Tool("silent-call", "schedule_proactive_wakeup", """{"action":"cancel"}"""),
            )) else UIMessage.assistant("[NOTE:自己整理了约定]\n[SILENT]")
        }
        trigger()
        val store = ProactiveActivityStore(app, target.assistant.id.toString(), target.conversation.id.toString())
        awaitCondition("silent result must be durable") { store.snapshot().any { it.note == "自己整理了约定" } }
        assertEquals(target.conversation.currentMessages, repository.getConversationById(target.conversation.id)!!.currentMessages)
        assertEquals(1, store.snapshot().single { it.note == "自己整理了约定" }.toolDetails.size)
        assertEquals(0, ProactiveMessageStateStore(app, "${target.assistant.id}_${target.conversation.id}")
            .synchronizeWithUser(target.conversation.currentMessages.first().id.toString()).followUpCount)
        awaitCondition("silent run must complete rather than fail") {
            ProactiveTaskStore(app).snapshot().tasks.any { it.status == ProactiveTaskStatus.Completed && it.outcome == "silent" }
        }
        val archive = ProactiveRunArchive(app, target.assistant.id.toString(), target.conversation.id.toString())
        try {
            awaitCondition("next wake must see a durable archive summary") { archive.recentSummary().contains("自己整理了约定") }
        } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
            val serviceArchive = ProactiveRunArchive(controller.get(), target.assistant.id.toString(), target.conversation.id.toString())
            val failures = org.robolectric.shadows.ShadowLog.getLogs().filter {
                it.msg.contains("Could not finalize proactive run archive")
            }.joinToString { "${it.msg}: ${it.throwable}" }
            throw AssertionError("Archive not finalized; app=${app.filesDir}; service=${controller.get().filesDir}; " +
                "appRuns=${archive.list()}; serviceRuns=${serviceArchive.list()}; failures=$failures", timeout)
        }
        assertTrue(chat.buildProactiveActivityTools(target.assistant, target.conversation).any { it.name == "activity_history" })
        val nextTools = chat.buildAvailableTools(settings.settingsFlow.value, target.assistant, target.conversation.id,
            target.conversation, allowAppUsage = false)
        assertTrue(nextTools.any { it.name == "activity_history" })
    }

    @Test fun automaticWakeCanActAfterContactCapButCannotPublishAnotherMessage() = runBlocking {
        val target = installTargets(1).single()
        enableWakeupTools(target)
        val stateStore = ProactiveMessageStateStore(app, "${target.assistant.id}_${target.conversation.id}")
        val state = stateStore.synchronizeWithUser(target.conversation.currentMessages.first().id.toString())
        stateStore.recordSent(state, listOf(Uuid.random().toString()), "already contacted")
        ProactiveWakeupStore(app).put(ProactiveWakeup(target.assistant.id.toString(), target.conversation.id.toString(),
            System.currentTimeMillis() - 1000, "继续自己活动"))
        provider.respond = { _, _ ->
            if (provider.requests.size == 1) UIMessage(role = MessageRole.ASSISTANT, parts = listOf(
                UIMessagePart.Tool("after-cap", "schedule_proactive_wakeup", """{"action":"cancel"}"""),
            )) else UIMessage.assistant("[NOTE:活动完成但联系额度已用完]\n[CONTACT] 又来啦。")
        }
        trigger("automatic")
        val store = ProactiveActivityStore(app, target.assistant.id.toString(), target.conversation.id.toString())
        awaitCondition("activity may finish after contact cap") { store.snapshot().any { it.note == "活动完成但联系额度已用完" } }
        assertEquals(target.conversation.currentMessages, repository.getConversationById(target.conversation.id)!!.currentMessages)
        assertEquals(1, store.snapshot().single { it.note == "活动完成但联系额度已用完" }.toolDetails.size)
    }

    @Test fun deletingConversationClearsItsArchiveAndMemosWhileUndoKeepsThem() = runBlocking {
        val target = installTargets(1).single()
        fun archive() = ProactiveRunArchive(app, target.assistant.id.toString(), target.conversation.id.toString())
        fun memos() = ProactiveMemoStore(app, target.assistant.id.toString(), target.conversation.id.toString())
        archive().finish("remember-this-run", "silent", "在河边散步")
        memos().add("下次再去河边看海鸥")
        val snapshot = chat.deleteConversation(target.conversation, retainAttachments = true)
        chat.restoreConversation(snapshot)
        repository.releaseDeletedConversationAttachments(snapshot)
        assertTrue(archive().recentSummary().contains("在河边散步"))
        assertEquals(1, memos().openMemos().size)
        chat.deleteConversation(snapshot)
        assertEquals("", archive().recentSummary())
        assertTrue(memos().openMemos().isEmpty())
    }

    @Test fun legacyStartupPreservesWaitAndFirstAutomaticDrainMigratesItBeforeClaim() = runBlocking {
        val target = installTargets(1).single()
        settings.update { current -> current.copy(proactiveMessageSetting = current.proactiveMessageSetting.copy(
            assistantId = target.assistant.id.toString(), assistantConfigs = null,
            minIntervalMinutes = 1, maxIntervalMinutes = 1,
        )) }
        val now = System.currentTimeMillis()
        assertTrue(ProactiveMessageService.persistDurableNextSlot(app, now, 120))
        val due = requireNotNull(ProactiveMessageService.durableNextSlot(app))
        ProactiveMessageService.scheduleNext(app, settings.settingsFlow.value.proactiveMessageSetting)
        assertEquals(due, ProactiveMessageService.getNextTriggerTime(app))
        val executor = ProactiveTaskExecutor(app, settings, repository, chat)
        var claimed = false
        executor.drain("automatic") { claimed = true }
        assertFalse(claimed)
        assertNull(ProactiveMessageService.durableNextSlot(app))
        assertEquals(due, executor.store.snapshot().nextSlots.getValue(target.assistant.id.toString()).dueAtMillis)
        executor.drain("manual") { claimed = true }
        assertTrue(claimed)
    }

    @Test fun contactCleansSpeechControlsAndPreservesOnlyDeliveryForReplay() = runBlocking {
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val notifications = shadowOf(app.getSystemService(android.app.NotificationManager::class.java))
        val target = installTargets(1).single()
        enableWakeupTools(target)
        val delivery = "[whispers] 晚安[short pause]啦[[voice emotion=happy]]。[[/voice]]"
        provider.respond = { _, _ -> UIMessage.assistant("[CONTACT] $delivery\n[NOTE:记得喝水]") }
        trigger()
        awaitCondition("new contact") {
            repository.getConversationById(target.conversation.id)!!.currentMessages.size >
                target.conversation.currentMessages.size
        }
        val saved = repository.getConversationById(target.conversation.id)!!.currentMessages.last()
        assertEquals("晚安啦。", saved.toText())
        assertEquals(delivery, saved.speechText())
        val id = target.conversation.id.hashCode()
        awaitCondition("contact notification") { notifications.getNotification(id) != null }
        val extras = notifications.getNotification(id).extras
        assertEquals("晚安啦。", extras.getCharSequence(android.app.Notification.EXTRA_TEXT))
        assertEquals("晚安啦。", extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT))
    }

    @Test fun reasoningOnlyTurnCleansTheFinalContactWithoutLosingElevenLabsDelivery() = runBlocking {
        val target = installTargets(1).single()
        enableWakeupTools(target)
        provider.respond = { _, params ->
            if (provider.requests.size == 1) {
                UIMessage(role = MessageRole.ASSISTANT, parts = listOf(UIMessagePart.Reasoning("先想想")))
            } else {
                check(params.tools.isEmpty())
                UIMessage.assistant("[CONTACT] [whispers]早呀[laughs]！")
            }
        }
        trigger()
        awaitCondition("finalized contact") {
            repository.getConversationById(target.conversation.id)!!.currentMessages.size >
                target.conversation.currentMessages.size
        }
        val saved = repository.getConversationById(target.conversation.id)!!.currentMessages.last()
        assertEquals(2, provider.requests.size)
        assertEquals("先想想", saved.parts.filterIsInstance<UIMessagePart.Reasoning>().single().reasoning)
        assertEquals("早呀！", saved.parts.filterIsInstance<UIMessagePart.Text>().single().text)
        assertEquals("[whispers]早呀[laughs]！", saved.speechText())
    }

    @Test fun nonForegroundEnrolledAssistantUsesItsProviderAndPersistsInItsRoomWindow() = runBlocking {
        val target = installTargets(1).single()
        assertNotEquals(target.assistant.id, settings.settingsFlow.value.assistantId)
        trigger()
        awaitBody(target)
        assertEquals(listOf(target.model.modelId), provider.requests.map { it.modelId })
        val saved = repository.getConversationById(target.conversation.id)!!
        assertEquals(target.assistant.id, saved.assistantId)
        assertEquals(listOf(target.conversation.currentMessages.first().id),
            saved.currentMessages.filter { it.role == MessageRole.USER }.map { it.id })
    }

    @Test fun dueAppointmentUsesOriginalWindowDuringQuietHoursAndHonorsNonStreaming() = runBlocking {
        val target = installTargets(1).single()
        val agreed = Conversation(assistantId = target.assistant.id, messageNodes = listOf(
            UIMessage.user("约定在这个会话").toMessageNode(),
        ))
        repository.insertConversation(agreed)
        val hour = java.time.ZonedDateTime.now().hour
        settings.update { current -> current.copy(
            assistants = current.assistants.map { if (it.id == target.assistant.id) it.copy(streamOutput = false) else it },
            proactiveMessageSetting = current.proactiveMessageSetting.copy(allowAiScheduledWakeup = true,
                activeHoursEnabled = true, activeStartHour = (hour + 3) % 24, activeEndHour = (hour + 4) % 24),
        ) }
        val appointment = ProactiveWakeup(target.assistant.id.toString(), agreed.id.toString(),
            System.currentTimeMillis() - 1000L, "约定时间")
        val ledger = ProactiveWakeupStore(app)
        ledger.put(appointment)
        trigger("automatic")
        awaitBody(target.copy(conversation = agreed))
        awaitCondition("appointment must be marked sent") {
            ledger.snapshot().any { it.appointment.token == appointment.token && it.status == ProactiveWakeupStatus.Sent }
        }
        assertEquals(0, provider.streamingRequests)
        assertEquals(target.conversation.currentMessages, repository.getConversationById(target.conversation.id)!!.currentMessages)
    }

    @Test fun laterAppointmentDoesNotPostponeAnotherParticipantsAlarm() = runBlocking {
        val (first, peer) = installTargets(2)
        val policy = settings.settingsFlow.value.proactiveMessageSetting.copy(allowAiScheduledWakeup = true)
        val now = System.currentTimeMillis()
        val appointment = ProactiveWakeup(first.assistant.id.toString(), first.conversation.id.toString(),
            now + 600_000L, "稍后唤醒")
        ProactiveWakeupStore(app).put(appointment)
        val peerSlot = now + 120_000L
        ProactiveTaskStore(app).setNextSlot(ProactiveTask(assistantId = peer.assistant.id.toString(),
            conversationId = peer.conversation.id.toString(), trigger = "automatic", anchorUserMessageId = "",
            createdAtMillis = now), peerSlot)
        ProactiveMessageService.scheduleNext(app, policy)
        assertEquals(peerSlot, ProactiveMessageService.getNextTriggerTime(app))
    }

    @Test fun oneManualIntentDispatchesBothAssistantsToTheirOwnProvidersAndRoomWindows() = runBlocking {
        val targets = installTargets(2)
        trigger()
        targets.forEach { awaitBody(it) }
        assertEquals(targets.map { it.model.modelId }.toSet(), provider.requests.map { it.modelId }.toSet())
        assertEquals(2, provider.requests.size)
        assertEquals(2, provider.requests.map { it.providerId }.distinct().size)
        targets.forEach { target ->
            val saved = repository.getConversationById(target.conversation.id)!!
            assertEquals(target.assistant.id, saved.assistantId)
            assertFalse(saved.currentMessages.any { it.toText() == "body:${targets.first { other -> other != target }.model.modelId}" })
        }
    }

    @Test fun manualBypassesStopAndFollowupLimitWithoutCreatingAnotherUserMessage() = runBlocking {
        val target = installTargets(1).single()
        val stateStore = ProactiveMessageStateStore(app, "${target.assistant.id}_${target.conversation.id}")
        var state = stateStore.synchronizeWithUser(target.conversation.currentMessages.first().id.toString())
        state = stateStore.recordSent(state, listOf(Uuid.random().toString()), "old proactive reply")
        stateStore.stopUntilUserReturns(state)
        val stopped = stateStore.synchronizeWithUser(target.conversation.currentMessages.first().id.toString())
        assertTrue(stopped.stopUntilUserReturns)
        assertEquals(1, stopped.followUpCount)
        trigger()
        awaitBody(target)
        val saved = repository.getConversationById(target.conversation.id)!!
        assertEquals(target.conversation.currentMessages.filter { it.role == MessageRole.USER }.map { it.id },
            saved.currentMessages.filter { it.role == MessageRole.USER }.map { it.id })
        assertEquals(1, provider.requests.size)
    }

    @Test fun blockedCommitPendingRecoveryDoesNotHoldPeerServiceDispatch() = runBlocking {
        val targets = installTargets(2)
        val pending = targets.first()
        val peer = targets.last()
        val host = ProactiveHostSnapshot(settings.settingsFlow.value.proactiveMessageSetting,
            targets.map { it.assistant.id.toString() }.toSet(),
            targets.associate { it.conversation.id.toString() to it.assistant.id.toString() },
            targets.associate { it.conversation.id.toString() to it.conversation.currentMessages.first().id.toString() })
        val store = ProactiveTaskStore(app)
        val task = ProactiveTask(assistantId = pending.assistant.id.toString(),
            conversationId = pending.conversation.id.toString(), trigger = "manual",
            anchorUserMessageId = pending.conversation.currentMessages.first().id.toString(),
            createdAtMillis = System.currentTimeMillis())
        assertTrue(store.enqueue(task))
        assertEquals(task.taskId, store.claimNext(host, System.currentTimeMillis(), manualBatch = true)?.taskId)
        val committed = UIMessage.assistant("recovered-body").copy(id = Uuid.parse(proactiveCommitMessageId(task.taskId, 0)))
        assertTrue(store.beginCommit(task.taskId, host, System.currentTimeMillis(),
            listOf(committed.id.toString()), JsonInstant.encodeToString(listOf(committed))))
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val blocker = launch(Dispatchers.IO) {
            chat.getOrCreateSession(pending.conversation.id).withStateLock {
                entered.complete(Unit)
                release.await()
            }
        }
        try {
            withTimeout(5_000) { entered.await() }
            trigger() // Recovery enters the real session lock, outside the dispatcher mutex.
            awaitCondition("first service run must enter durable CP recovery") {
                store.pendingCommits().singleOrNull()?.outcome == "commit_in_progress"
            }
            trigger() // A separate onStartCommand must dispatch the unrelated peer now.
            awaitBody(peer)
            assertFalse("peer must finish while CP is still blocked", release.isCompleted)
            assertEquals(listOf(peer.model.modelId), provider.requests.map { it.modelId })
        } finally {
            release.complete(Unit)
            blocker.join()
        }
        awaitBody(pending, "recovered-body")
    }

    private data class Request(val modelId: String, val providerId: Uuid)
    private class RecordingProvider : Provider<ProviderSetting> {
        val requests = Collections.synchronizedList(mutableListOf<Request>())
        var streamingRequests = 0
        var respond: ((List<UIMessage>, TextGenerationParams) -> UIMessage)? = null
        override suspend fun listModels(providerSetting: ProviderSetting): List<Model> = emptyList()
        override suspend fun generateText(providerSetting: ProviderSetting, messages: List<UIMessage>, params: TextGenerationParams): MessageChunk {
            requests += Request(params.model.modelId, providerSetting.id)
            return MessageChunk(id = "synthetic-${requests.size}", model = params.model.modelId,
                choices = listOf(UIMessageChoice(0, null,
                    respond?.invoke(messages, params) ?: UIMessage.assistant("body:${params.model.modelId}"), "stop")))
        }
        override suspend fun streamText(providerSetting: ProviderSetting, messages: List<UIMessage>, params: TextGenerationParams): Flow<MessageChunk> = flow {
            streamingRequests++
            emit(generateText(providerSetting, messages, params))
        }
        override suspend fun generateImage(providerSetting: ProviderSetting, params: ImageGenerationParams): ImageGenerationResult = error("not used")
    }
}
