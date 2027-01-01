package me.rerere.rikkahub.data.listen

import android.app.Application
import android.content.Context
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28], manifest = Config.NONE)
class ListenCoreTest {
    private val song = ListenSong("123", "共听", "歌手", durationMs = 180000)

    @Test fun restoringQueueNeverClaimsAudioIsAlreadyPlaying() {
        val saved = ListenState(queue = listOf(ListenQueueItem("a", song)), currentIndex = 0,
            playing = true, loading = true, lyrics = listOf(ListenLyric(0, "歌词")), error = "old", positionMs = 32000)
        val restored = Json.decodeFromString<ListenState>(Json.encodeToString(saved)).forRestore()
        assertEquals(32000L, restored.positionMs)
        assertFalse(restored.playing)
        assertFalse(restored.loading)
        assertTrue(restored.lyrics.isEmpty())
        assertNull(restored.error)
    }

    @Test fun lateSearchCannotRepopulateAClosedTurnAndConcurrentSnapshotsStayBounded() = runBlocking {
        val catalog = ListenTurnCatalog("a", "one")
        catalog.bind("grant")
        val late = song.copy(id = "9999")
        catalog.close()
        assertTrue(runCatching { catalog.remember(listOf(late), "grant") }.isFailure)
        assertNull(catalog.find(late.id))
        assertNull(catalog.checkpoint())

        val active = ListenTurnCatalog("a", "two")
        active.bind("second")
        val jobs = List(4) { worker ->
            async(Dispatchers.Default) {
                repeat(300) { index ->
                    active.remember(listOf(song.copy(id = (worker * 300 + index).toString())), "second")
                    val snapshot = requireNotNull(active.checkpoint())
                    assertEquals("second", snapshot.grantVersion)
                    assertTrue(snapshot.songIds.size in 1..100)
                    assertEquals(snapshot.songIds.size, snapshot.songIds.toSet().size)
                }
            }
        }
        jobs.awaitAll()
        assertEquals(100, active.checkpoint()?.songIds?.size)
        active.bind("third")
        assertTrue(runCatching { active.remember(listOf(late), "second") }.isFailure)
        assertNull(active.checkpoint())
        active.close()
    }

    @Test fun revokeAndServiceSwitchInvalidatePersistedVersionsAcrossRepositoryReloads() = fixture { repo ->
        val context = RuntimeEnvironment.getApplication() as Context
        val prefs = context.getSharedPreferences("gongdu_listen", Context.MODE_PRIVATE)
        fun reload(): String? {
            val reloaded = ListenRepository(context, OkHttpClient())
            return try { reloaded.searchGrantVersion("chat", "a") } finally { reloaded.close() }
        }
        repo.saveConfiguration("https://music.example.test", "first")
        repo.authorize("chat", "a", true)
        val original = requireNotNull(repo.searchGrantVersion("chat", "a"))
        assertEquals(original, reload())
        repo.authorize("chat", "a", false)
        assertNull(reload())
        assertFalse(prefs.contains("search_grant_a"))
        repo.authorize("chat", "a", true)
        assertNotEquals(original, reload())
        val second = requireNotNull(repo.searchGrantVersion("chat", "a"))
        prefs.edit().putString("search_grant_stale", "previous-service").commit()
        repo.saveConfiguration("https://other.example.test", "second")
        assertNull(reload())
        assertTrue(prefs.all.keys.none { it.startsWith("search_grant_") })
        repo.authorize("chat", "a", true)
        assertNotEquals(second, reload())
        assertTrue(runCatching {
            repo.enqueueForAssistant(song, "chat", "a", expectedGrantVersion = second)
        }.isFailure)
    }

    @Test fun rapidAuthorizationEditsRemainOrderedAndLogoutClearsAllRevisions() {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            assertEquals("/api/listen/login/logout", chain.request().url.encodedPath)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"ok":true}""".toResponseBody()).build()
        }.build()
        fixture(client) { repo ->
            val context = RuntimeEnvironment.getApplication() as Context
            val prefs = context.getSharedPreferences("gongdu_listen", Context.MODE_PRIVATE)
            repo.saveConfiguration("https://music.example.test", "first")
            repo.authorize("chat", "a", true)
            val original = requireNotNull(repo.searchGrantVersion("chat", "a"))
            coroutineScope {
                listOf(false, true, false, true).map { enabled ->
                    async(start = CoroutineStart.UNDISPATCHED) { repo.authorize("chat", "a", enabled) }
                }.awaitAll()
            }
            val active = requireNotNull(repo.searchGrantVersion("chat", "a"))
            assertNotEquals(original, active)
            assertEquals(active, prefs.getString("search_grant_a", null))
            repo.authorize("chat", "b", true)
            assertEquals(active, repo.searchGrantVersion("chat", "a"))
            repo.logout()
            assertTrue(prefs.all.keys.none { it.startsWith("search_grant_") })
            assertTrue(repo.config.value.authorizedAssistantIds.isEmpty())
            val reloaded = ListenRepository(context, client)
            try {
                assertNull(reloaded.searchGrantVersion("chat", "a"))
                assertNull(reloaded.searchGrantVersion("chat", "b"))
            } finally { reloaded.close() }
        }
    }

    @Test fun repeatOnlyAffectsNaturalEndAndShuffleDoesNotRepeatCurrent() {
        val queue = (0..2).map { ListenQueueItem("$it", song) }
        val state = ListenState(queue = queue, currentIndex = 1, mode = "repeat")
        assertEquals(1, nextListenIndex(state, automatic = true))
        assertEquals(2, nextListenIndex(state, automatic = false))
        repeat(30) { assertNotEquals(1, nextListenIndex(state.copy(mode = "shuffle"))) }
        assertEquals(-1, nextListenIndex(ListenState()))
    }

    @Test fun listenShareSupportsMoreThanEightLines() {
        val lines = (1..15).map { "第${it}句歌词" }
        val encoded = listenShareText(song, lines, "送给你的十五句")
        val decoded = parseListenShare(encoded)
        assertNotNull(decoded)
        assertEquals("送给你的十五句", decoded!!.message)
        assertEquals(15, decoded.lines.size)
        assertEquals("第15句歌词", decoded.lines.last())
    }

    @Test fun assistantPointingSongWhileStoppedWaitsForUserAndCannotCrossChats() = fixture { repo ->
        repo.saveConfiguration("https://music.example.test", "test-token")
        repo.authorize("chat-a", "assistant-a", true)
        repo.playForAssistant(song, "chat-a", "assistant-a", "这一首给你")
        assertEquals("chat-a", repo.state.value.conversationId)
        assertEquals("assistant", repo.state.value.current?.origin)
        assertFalse(repo.state.value.playing)
        assertFalse(repo.state.value.loading)
        assertEquals("", repo.nowPlayingContext("chat-a", "assistant-a"))
        // Same assistant stays authorized across chat windows; another assistant stays rejected.
        assertTrue(runCatching { repo.enqueueForAssistant(song, "chat-b", "assistant-b") }.isFailure)
        assertTrue(runCatching { repo.enqueueForAssistant(song, "chat-b", "assistant-a") }.isSuccess)
        repo.authorize("chat-a", "assistant-a", false)
        assertTrue(runCatching { repo.playForAssistant(song, "chat-a", "assistant-a") }.isFailure)
        assertTrue(repo.state.value.queue.size >= 1)
    }

    @Test fun authorizedAssistantCannotReplaceAnotherAssistantsQueue() = fixture { repo ->
        repo.saveConfiguration("https://music.example.test", "test-token")
        repo.authorize("one", "a", true)
        repo.playForAssistant(song, "one", "a")
        repo.authorize("two", "b", true)
        val before = repo.state.value
        val other = song.copy(id = "456")
        for (next in listOf(false, true)) {
            assertTrue(runCatching { repo.enqueueForAssistant(other, "two", "b", next) }.isFailure)
            assertEquals(before, repo.state.value)
        }
        assertTrue(runCatching { repo.playForAssistant(other, "two", "b") }.isFailure)
        assertEquals(before, repo.state.value)
        repo.enqueueForAssistant(other, "three", "a")
        assertEquals(listOf("123", "456"), repo.state.value.queue.map { it.song.id })
        assertEquals(before.current, repo.state.value.current)
    }

    @Test fun explicitUserSwitchKeepsAssistantAuthorizationAcrossChats() = fixture { repo ->
        repo.saveConfiguration("https://music.example.test", "test-token")
        repo.authorize("chat-a", "assistant-a", true)
        repo.enqueueForAssistant(song, "chat-a", "assistant-a", message = "private message")
        repo.enqueue(song.copy(id = "456"), conversationId = "chat-b")
        assertEquals("chat-b", repo.state.value.conversationId)
        assertEquals(listOf("456"), repo.state.value.queue.map { it.song.id })
        assertTrue(repo.isAuthorized("chat-a", "assistant-a"))
        assertTrue(repo.isAuthorized("chat-b", "assistant-a"))
        assertFalse(repo.isAuthorized("chat-b", "assistant-b"))
    }

    @Test fun assistantAuthorizationWorksPerAssistantWithoutRequiringEmptyQueue() = fixture { repo ->
        repo.saveConfiguration("https://music.example.test", "test-token")
        repo.authorize("chat-a", "assistant-a", true)
        repo.enqueueForAssistant(song, "chat-a", "assistant-a")
        // Another assistant can also be authorized without needing a song or empty queue.
        repo.authorize("chat-b", "assistant-b", true)
        assertTrue(repo.isAuthorized("chat-a", "assistant-a"))
        assertTrue(repo.isAuthorized("chat-b", "assistant-b"))
        // Revoking assistant-b never revokes assistant-a.
        repo.authorize("chat-b", "assistant-b", false)
        assertTrue(repo.isAuthorized("chat-a", "assistant-a"))
        assertFalse(repo.isAuthorized("chat-b", "assistant-b"))
    }

    @Test fun removingAnotherQueueItemKeepsSelectedIdentityAndConfigChangesDropQueue() = fixture { repo ->
        repo.saveConfiguration("https://music.example.test", "test-token")
        repo.authorize("chat-a", "assistant-a", true)
        repo.enqueueForAssistant(song.copy(id = "111"), "chat-a", "assistant-a")
        repo.playForAssistant(song, "chat-a", "assistant-a")
        val selected = repo.state.value.current!!.id
        val other = repo.state.value.queue.first { it.id != selected }.id
        repo.remove(other)
        assertEquals(selected, repo.state.value.current!!.id)
        repo.saveConfiguration("https://another.example.test", "new-token")
        assertTrue(repo.state.value.queue.isEmpty())
        assertFalse(repo.isAuthorized("chat-a", "assistant-a"))
        assertFalse(repo.config.value.toString().contains("new-token"))
    }

    @Test fun endpointValidationRejectsCredentialsQueryAndCleartext() = fixture { repo ->
        for (url in listOf("http://music.example.test", "https://user:password@music.example.test", "https://music.example.test?token=secret")) {
            assertTrue(runCatching { repo.saveConfiguration(url, "test-token") }.isFailure)
        }
        assertTrue(runCatching { repo.saveConfiguration("https://music.example.test", "bad\nheader") }.isFailure)
    }

    @Test fun delayedOldSourceCannotReplaceNewAssistantSelection() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val client = delayedSourceClient(started, release)
        fixture(client) { repo ->
            repo.saveConfiguration("https://music.example.test", "test-token")
            repo.authorize("chat-a", "assistant-a", true)
            coroutineScope {
                val previous = async(Dispatchers.Default) { runCatching { repo.play(song, conversationId = "chat-a") } }
                try {
                    assertTrue("old URL lookup started", started.await(5, TimeUnit.SECONDS))
                    repo.playForAssistant(song.copy(id = "456"), "chat-a", "assistant-a")
                } finally { release.countDown() }
                previous.await().getOrThrow()
            }
            assertEquals("456", repo.state.value.current?.song?.id)
            assertFalse(repo.state.value.playing)
            assertFalse(repo.state.value.loading)
        }
    }

    @Test fun turnSnapshotRequiresActiveChatAndDoesNotSurviveRegrant() {
        val started = CountDownLatch(1); val release = CountDownLatch(1)
        fixture(delayedSourceClient(started, release)) { repo ->
            repo.saveConfiguration("https://music.example.test", "test-token")
            repo.authorize("a", "assistant", true)
            val user = me.rerere.ai.ui.UIMessage.user("trigger"); val history = listOf(user)
            assertNull(repo.captureTurn("a", "assistant", user.id))
            coroutineScope {
                val previous = async(Dispatchers.Default) { runCatching { repo.play(song, conversationId = "a") } }
                try {
                    assertTrue(started.await(5, TimeUnit.SECONDS))
                    assertNotNull(repo.captureTurn("b", "assistant", user.id)); assertNull(repo.captureTurn("a", "other", user.id))
                    val snapshot = requireNotNull(repo.captureTurn("a", "assistant", user.id))
                    assertNotEquals(history, snapshot.attach(history))
                    repo.authorize("a", "assistant", false); assertSame(history, snapshot.attach(history))
                    repo.authorize("a", "assistant", true); assertSame(history, snapshot.attach(history))
                    repo.clear(); assertNull(repo.captureTurn("a", "assistant", user.id))
                } finally { release.countDown() }
                previous.await()
            }
        }
    }

    @Test fun revokingAnotherAssistantPreservesLoadingAndCurrentTurn() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        fixture(delayedSourceClient(started, release)) { repo ->
            repo.saveConfiguration("https://music.example.test", "test-token")
            repo.authorize("one", "a", true)
            repo.authorize("two", "b", true)
            repo.playForAssistant(song, "one", "a")
            coroutineScope {
                val playback = async(Dispatchers.Default) { repo.toggle() }
                try {
                    assertTrue(started.await(5, TimeUnit.SECONDS))
                    val user = me.rerere.ai.ui.UIMessage.user("正在听什么")
                    val history = listOf(user)
                    val turn = requireNotNull(repo.captureTurn("three", "a", user.id))
                    repo.authorize("two", "b", false)
                    assertTrue(repo.state.value.loading)
                    assertNotEquals(history, turn.attach(history))
                    repo.authorize("one", "a", false)
                    assertFalse(repo.state.value.loading)
                    assertSame(history, turn.attach(history))
                } finally {
                    repo.clear()
                    release.countDown()
                }
                playback.await()
            }
        }
    }

    @Test fun changingConfigurationDuringUrlLookupCannotStartOldAudio() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        fixture(delayedSourceClient(started, release)) { repo ->
            repo.saveConfiguration("https://music.example.test", "test-token")
            coroutineScope {
                val previous = async(Dispatchers.Default) { runCatching { repo.play(song, conversationId = "chat-a") } }
                try {
                    assertTrue("old URL lookup started", started.await(5, TimeUnit.SECONDS))
                    repo.saveConfiguration("https://other.example.test", "new-token")
                } finally { release.countDown() }
                assertTrue(previous.await().isFailure)
            }
            assertTrue(repo.state.value.queue.isEmpty())
            assertFalse(repo.state.value.playing)
            assertFalse(repo.state.value.loading)
        }
    }

    @Test fun sourceClientUsesBearerAndNormalizedSongContract() = runBlocking {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = RuntimeEnvironment.getApplication() as Context
        context.getSharedPreferences("gongdu_listen", Context.MODE_PRIVATE).edit().clear().commit()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            assertEquals("Bearer private-token", chain.request().header("Authorization"))
            assertEquals("/api/listen/search", chain.request().url.encodedPath)
            assertEquals("歌名", chain.request().url.queryParameter("q"))
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"ok":true,"songs":[{"id":"123","title":"共听","artist":"歌手"}]}"""
                    .toResponseBody("application/json".toMediaType())).build()
        }.build()
        val repo = ListenRepository(context, client)
        try {
            repo.saveConfiguration("https://music.example.test", "private-token")
            assertEquals("共听", repo.search("歌名").single().title)
        } finally {
            repo.close()
            Dispatchers.resetMain()
        }
    }

    private fun delayedSourceClient(started: CountDownLatch, release: CountDownLatch): OkHttpClient =
        OkHttpClient.Builder().addInterceptor { chain ->
            assertEquals("/api/listen/url", chain.request().url.encodedPath)
            started.countDown()
            check(release.await(5, TimeUnit.SECONDS)) { "source release timeout" }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"url":"https://cdn.example.test/track.mp3"}"""
                    .toResponseBody("application/json".toMediaType())).build()
        }.build()

    private fun fixture(
        client: OkHttpClient = OkHttpClient.Builder().addInterceptor { error("Unexpected network call") }.build(),
        block: suspend (ListenRepository) -> Unit,
    ) = runBlocking {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = RuntimeEnvironment.getApplication() as Context
        context.getSharedPreferences("gongdu_listen", Context.MODE_PRIVATE).edit().clear().commit()
        val repo = ListenRepository(context, client)
        try { block(repo) } finally { repo.close(); Dispatchers.resetMain() }
    }
}
