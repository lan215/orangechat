package me.rerere.rikkahub.service

import android.app.Application
import android.os.Looper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.ImageGenerationParams
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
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
import me.rerere.rikkahub.data.ai.executionCheckpointState
import me.rerere.rikkahub.data.ai.transformers.speechText
import me.rerere.rikkahub.data.ai.withExecutionCheckpoint
import me.rerere.rikkahub.data.ai.tools.loading.AssistantToolLoadingConfig
import me.rerere.rikkahub.data.ai.tools.loading.ToolLoadScope
import me.rerere.rikkahub.data.ai.tools.loading.ToolLoadSession
import me.rerere.rikkahub.data.ai.tools.loading.ToolLoadingMode
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.listen.ListenRepository
import me.rerere.rikkahub.data.listen.ListenSearchCheckpoint
import me.rerere.rikkahub.data.listen.ListenTurnCatalog
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.toMessageNode
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.di.appModule
import me.rerere.rikkahub.di.dataSourceModule
import me.rerere.rikkahub.di.repositoryModule
import me.rerere.rikkahub.plugin.di.pluginModule
import me.rerere.rikkahub.testing.TestAndroidKeyStore
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.security.Security
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.uuid.Uuid

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ChatServiceSessionCacheTest {
    private lateinit var app: Application
    private lateinit var database: AppDatabase
    private lateinit var repository: ConversationRepository
    private lateinit var chat: ChatService
    private lateinit var scope: AppScope
    private val keyStore = TestAndroidKeyStore.TestProvider()
    private val model = Model(modelId = "fixture-listen", abilities = listOf(ModelAbility.TOOL))
    private val assistant = Assistant(
        name = "fixture", chatModelId = model.id, streamOutput = false, localTools = emptyList(),
        toolLoading = AssistantToolLoadingConfig(mode = ToolLoadingMode.ON_DEMAND),
    )
    private val conversation = Conversation(assistantId = assistant.id, title = "listen", messageNodes = emptyList())
    private val cid = conversation.id.toString()
    private val aid = assistant.id.toString()
    private val scripted = ArrayDeque<UIMessage>()
    private var onSearch: () -> Unit = {}
    private val provider = object : Provider<ProviderSetting> {
        override suspend fun listModels(providerSetting: ProviderSetting): List<Model> = emptyList()
        override suspend fun generateText(
            providerSetting: ProviderSetting, messages: List<UIMessage>, params: TextGenerationParams,
        ) = MessageChunk(
            id = "fixture-${Uuid.random()}", model = params.model.modelId,
            choices = listOf(UIMessageChoice(0, null,
                (if (params.tools.isNotEmpty()) scripted.removeFirstOrNull() else null) ?: UIMessage.assistant("done"), "stop")),
        )
        override suspend fun streamText(
            providerSetting: ProviderSetting, messages: List<UIMessage>, params: TextGenerationParams,
        ): Flow<MessageChunk> = flow { emit(generateText(providerSetting, messages, params)) }
        override suspend fun generateImage(
            providerSetting: ProviderSetting, params: ImageGenerationParams,
        ): ImageGenerationResult = error("not used")
    }

    @Before
    fun setUp() {
        stopKoin()
        Security.addProvider(keyStore)
        app = ApplicationProvider.getApplicationContext()
        if (runCatching { androidx.work.WorkManager.getInstance(app) }.isFailure) {
            androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build())
        }
        database = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        database.openHelper.writableDatabase.execSQL(
            "CREATE TABLE message_fts(text TEXT, node_id TEXT, message_id TEXT, conversation_id TEXT, title TEXT, update_at TEXT)",
        )
        startKoin {
            androidContext(app)
            allowOverride(true)
            modules(appModule, dataSourceModule, repositoryModule, pluginModule, module {
                single<AppDatabase> { database }
                single<ListenRepository> {
                    ListenRepository(app, OkHttpClient.Builder().addInterceptor { chain ->
                        check(chain.request().url.encodedPath.endsWith("/search"))
                        onSearch()
                        okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                            .code(200).message("fixture")
                            .body("""{"ok":true,"songs":[{"id":"321","title":"sample","artist":"test"}]}""".toResponseBody())
                            .build()
                    }.build())
                }
                single<me.rerere.workspace.WorkspaceManager> {
                    me.rerere.workspace.WorkspaceManager(File(app.filesDir, "workspaces-cache-test"))
                }
                single<ProviderManager> { ProviderManager(OkHttpClient(), app).also { it.registerProvider("openai", provider) } }
            })
        }
        val koin = GlobalContext.get()
        scope = koin.get()
        repository = koin.get()
        chat = koin.get()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @After
    fun tearDown() {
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
        GlobalContext.getOrNull()?.getOrNull<ListenRepository>()?.close()
        stopKoin()
        if (::database.isInitialized) database.close()
        Security.removeProvider(keyStore.name)
    }

    private suspend fun configureListen(): Settings {
        val store = GlobalContext.get().get<SettingsStore>()
        store.settingsFlowRaw.first()
        val settings = Settings(
            assistantId = assistant.id, assistants = listOf(assistant), chatModelId = model.id,
            providers = listOf(ProviderSetting.OpenAI(name = "fixture", apiKey = "synthetic", models = listOf(model))),
            forceConfirmToolCalls = true,
        )
        store.update(settings)
        repository.insertConversation(conversation)
        val listen = GlobalContext.get().get<ListenRepository>()
        listen.saveConfiguration("https://example.invalid", "test")
        listen.authorize(cid, aid, true)
        return settings
    }

    @Test
    fun searchResultsAreSharedAcrossStepRebuildsOnlyDuringOneAuthorizedTurn() = runBlocking {
        val settings = configureListen()
        val listen = GlobalContext.get().get<ListenRepository>()
        val share = Json.parseToJsonElement("""{"action":"share","song_id":"321"}""")
        for (scope in ToolLoadScope.entries) {
            val session = ToolLoadSession(aid, cid, "run", scope, assistant.toolLoading.copy(pinnedGroups = setOf("builtin:gongdu")))
            val catalog = ListenTurnCatalog(aid, cid)
            suspend fun step(turn: ListenTurnCatalog = catalog): me.rerere.ai.core.Tool {
                val candidates = chat.buildAvailableToolCandidates(
                    settings, assistant, conversation.id, conversation, false, listenCatalog = turn,
                )
                return session.resolveStepSnapshot(candidates, 10).mountedTools.single { it.name == "music_tool" }
            }
            val first = step()
            val search = first.execute(Json.parseToJsonElement("""{"action":"search","query":"sample"}""")).toString()
            assertTrue(search, search.contains("321"))
            val same = first.execute(share).toString()
            assertFalse(same, same.contains("error"))
            assertEquals(same, step().execute(share).toString())
            assertTrue(step(ListenTurnCatalog(aid, cid)).execute(share).toString().contains("error"))
            val saved = requireNotNull(catalog.checkpoint())
            listen.authorize(cid, aid, false)
            assertTrue(first.execute(share).toString().contains("error"))
            listen.authorize(cid, aid, true)
            assertTrue(step().execute(share).toString().contains("error"))
            val oldSong = me.rerere.rikkahub.data.listen.ListenSong("321", "sample", "test")
            assertTrue(runCatching {
                listen.enqueueForAssistant(oldSong, cid, aid, expectedGrantVersion = saved.grantVersion)
            }.isFailure)
            assertTrue(runCatching {
                listen.playForAssistant(oldSong, cid, aid, expectedGrantVersion = saved.grantVersion)
            }.isFailure)
            assertTrue(listen.state.value.queue.isEmpty())
            val last = step()
            last.execute(Json.parseToJsonElement("""{"action":"search","query":"sample"}"""))
            assertTrue(catalog.checkpoint() != null)
            catalog.close()
            assertTrue(catalog.checkpoint() == null)
            assertTrue(last.execute(share).toString().contains("error"))
        }
    }

    @Test
    fun revokingDuringSearchRejectsTheReplyAfterRegrant() = runBlocking {
        val settings = configureListen()
        val listen = GlobalContext.get().get<ListenRepository>()
        val catalog = ListenTurnCatalog(aid, cid)
        val search = chat.buildAvailableToolCandidates(
            settings, assistant, conversation.id, conversation, false, listenCatalog = catalog,
        ).single { it.tool.name == "music_tool" }.tool
        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        onSearch = {
            entered.complete(Unit)
            check(release.await(10, TimeUnit.SECONDS))
        }
        val result = async(Dispatchers.Default) {
            search.execute(Json.parseToJsonElement("""{"action":"search","query":"sample"}""")).toString()
        }
        try {
            withTimeout(10_000) { entered.await() }
            listen.authorize(cid, aid, false)
            listen.authorize(cid, aid, true)
        } finally { release.countDown() }
        assertTrue(result.await().contains("error"))
        assertTrue(catalog.checkpoint() == null)
        assertTrue(catalog.find("321") == null)
    }

    @Test
    fun pendingDynamicMusicToolSurvivesSessionEvictionAndRoomReload() = runBlocking {
        approveMusicAfterEviction("""{"action":"search","query":"sample"}""")
    }

    @Test
    fun fencedMusicSearchSurvivesSessionEvictionAndRoomReload() = runBlocking {
        approveMusicAfterEviction("```json\n" + """{"action":"search","query":"sample"}""" + "\n```")
    }

    @Test
    fun restoreAllowsExtraSearchFieldsButStillRequiresApprovalEvidenceAndTheOriginalGrant() = runBlocking {
        configureListen()
        val listen = GlobalContext.get().get<ListenRepository>()
        val grant = requireNotNull(listen.searchGrantVersion(cid, aid))
        val checkpoint = ListenSearchCheckpoint(grant, listOf("321"))
        fun restored(input: String, state: String = "completed"): ListenTurnCatalog {
            val result = """{"songs":[{"id":"321","title":"sample","artist":"test","future_field":{"value":1}},
                {"id":"322","title":"unknown","artist":"test"}],"future":true}"""
            val call = UIMessagePart.Tool("search", "music_tool", input, output = listOf(UIMessagePart.Text(result)))
                .withExecutionCheckpoint(state)
            val data = listOf(UIMessage.user("q"), UIMessage(role = MessageRole.ASSISTANT, parts = listOf(call)))
            return ListenTurnCatalog(aid, cid).apply { restore(checkpoint, data) }
        }
        val raw = """{"action":"search","query":"sample"}"""
        for (text in listOf(raw, "```JSON\n$raw\n```", "```\n$raw\n```")) {
            val catalog = restored(text)
            assertEquals("sample", catalog.find("321")?.title)
            assertTrue(catalog.find("322") == null)
        }
        assertTrue(restored(raw, "failed").find("321") == null)
        assertTrue(restored("""{"action":"share"}""").find("321") == null)
        listen.authorize(cid, aid, false)
        listen.authorize(cid, aid, true)
        assertTrue(restored(raw).find("321") == null)
    }

    @Test
    fun completedAnswerPreservesLiteralBracketSuffixWhenSavedAfterPreview() = runBlocking {
        configureListen()
        val raw = "[whispers]日志示例[sad"
        scripted += UIMessage.assistant(raw)
        val id = conversation.id
        chat.addConversationReference(id)
        try {
            chat.initializeConversation(id)
            waitForIdle(chat.sendMessage(id, listOf(UIMessagePart.Text("show log"))))
            val saved = repository.getConversationById(id)!!.currentMessages.last()
            assertEquals("日志示例[sad", saved.toText())
            assertEquals(raw, saved.speechText())
        } finally {
            chat.removeConversationReference(id)
        }
    }

    private suspend fun waitForIdle(job: Job?) = withTimeout(20_000) {
        while (job?.isCompleted == false || chat.getOrCreateSession(conversation.id).getJob()?.isCompleted == false) {
            shadowOf(Looper.getMainLooper()).idle()
            delay(20)
        }
    }

    private suspend fun approveMusicAfterEviction(searchArgs: String) {
        configureListen()
        fun request(id: String, name: String, args: String) = UIMessage(
            role = MessageRole.ASSISTANT, parts = listOf(UIMessagePart.Tool(id, name, args)),
        )
        scripted += request("load", "load_tools", """{"tools":["music_tool"]}""")
        scripted += request("search", "music_tool", searchArgs)
        scripted += request("share", "music_tool", """{"action":"share","song_id":"321"}""")
        val id = conversation.id
        chat.addConversationReference(id)
        chat.initializeConversation(id)
        waitForIdle(chat.sendMessage(id, listOf(UIMessagePart.Text("share sample"))))
        for (step in listOf("load", "search", "share")) {
            val calls = repository.getConversationById(id)!!.currentMessages.last().getTools()
            assertEquals("pending $step, actual $calls", step, calls.singleOrNull { it.isPending }?.toolCallId)
            if (step != "load") {
                val old = chat.getOrCreateSession(id)
                chat.removeConversationReference(id)
                // Title/suggestion jobs may briefly hold another reference after the reply job ends.
                withTimeout(10_000) {
                    while (old.isInUse) {
                        shadowOf(Looper.getMainLooper()).idle()
                        delay(20)
                    }
                }
                repeat(7) { chat.getOrCreateSession(Uuid.random()) }
                chat.addConversationReference(id)
                chat.initializeConversation(id)
                assertFalse(old === chat.getOrCreateSession(id))
            }
            chat.handleToolApproval(id, step, approved = true)
            waitForIdle(chat.getOrCreateSession(id).getJob())
            val saved = repository.getConversationById(id)!!.currentMessages.flatMap { it.getTools() }.single { it.toolCallId == step }
            assertEquals(saved.toString(), "completed", saved.executionCheckpointState)
            assertFalse(saved.toString(), saved.output.toString().contains("error"))
            assertFalse(saved.metadata.orEmpty().containsKey("orange_tool_load_checkpoint"))
            if (step == "search") assertTrue(saved.output.toString().contains("321"))
        }
        chat.removeConversationReference(id)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `conversationSession honors custom idle timeout and tracks lastAccessed`() = runTest {
        var idleCalls = 0
        val initial = Conversation(
            assistantId = Uuid.random(),
            messageNodes = listOf(UIMessage.user("hi").toMessageNode()),
        )
        val session = ConversationSession(
            id = initial.id,
            initial = initial,
            scope = backgroundScope,
            idleTimeoutMs = 30_000L,
            debugLog = {},
            onIdle = { idleCalls++ },
        )
        try {
            session.touch(42L)
            assertEquals(42L, session.lastAccessed)
            session.acquire()
            session.release()
            advanceTimeBy(10_000L)
            runCurrent()
            assertEquals(0, idleCalls)
            advanceTimeBy(20_000L)
            runCurrent()
            assertEquals(1, idleCalls)
        } finally {
            session.cleanup()
            runCurrent()
        }
    }

    @Test
    fun `chatService keeps recent idle sessions warm and evicts oldest beyond cap`() = runBlocking {
        withTimeout(15_000L) {
            val assistantId = Uuid.random()
            val ids = (0 until 8).map { index ->
                val conv = Conversation(
                    assistantId = assistantId,
                    title = "chat-$index",
                    messageNodes = listOf(UIMessage.user("msg-$index").toMessageNode()),
                )
                repository.insertConversation(conv)
                conv.id
            }

            // Open and close 8 chats sequentially; chat 0..1 become oldest idle sessions.
            for (id in ids) {
                chat.addConversationReference(id)
                chat.initializeConversation(id, updateSelectedAssistant = false)
                chat.removeConversationReference(id)
            }

            // Oldest 2 idle sessions (ids[0], ids[1]) were evicted beyond MAX_IDLE_CACHED_SESSIONS = 6.
            assertFalse(chat.getConversationFlow(ids[0]).value.messageNodesLoaded)
            assertFalse(chat.getConversationFlow(ids[1]).value.messageNodesLoaded)

            val pinned = ids[2]
            val sessionPinned = chat.getOrCreateSession(pinned)
            sessionPinned.acquire()
            val activeJob = CompletableDeferred<Unit>()
            try {
                // Re-open 7 more chats after pinned; pinned is in-use and must NEVER be evicted.
                chat.initializeConversation(pinned, updateSelectedAssistant = false)
                for (idx in listOf(3, 4, 5, 6, 7, 0, 1)) {
                    chat.addConversationReference(ids[idx])
                    chat.initializeConversation(ids[idx], updateSelectedAssistant = false)
                    chat.removeConversationReference(ids[idx])
                }
                assertTrue(sessionPinned.isInUse)
                assertTrue(chat.getConversationFlow(pinned).value.messageNodesLoaded)
                // Most recent idle session (ids[1]) remains warm without DB reload.
                assertTrue(chat.getConversationFlow(ids[1]).value.messageNodesLoaded)
                // Older unvisited idle session (ids[3]) was evicted by LRU.
                assertFalse(chat.getConversationFlow(ids[3]).value.messageNodesLoaded)
            } finally {
                activeJob.complete(Unit)
                sessionPinned.release()
            }
        }
    }
}
