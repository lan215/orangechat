package me.rerere.rikkahub.data.reading

import android.app.Application
import androidx.room.Room
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.ai.tools.ToolInvocationContext
import me.rerere.rikkahub.data.ai.transformers.TransformerContext
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.fts.MessageFtsManager
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.FilesRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28], manifest = Config.NONE)
class ReadContextTransformerTest {
    private val context = RuntimeEnvironment.getApplication()
    private val repo = ReadRepository(context)
    private val assistant = Assistant()
    private val id = assistant.id.toString()
    private val ctx = TransformerContext(context, Model(), assistant, Settings(assistants = listOf(assistant)))
    private val book = ReadBook("a".repeat(64), "窗边的书", "测试作者", "txt", listOf(
        ReadChapter("第一章", listOf("月光落在窗台上。", "她翻开下一页。")),
    ))

    @Before
    fun openReader() = runBlocking {
        repo.importParsed(book)
        repo.authorizeStudy("chat", id, true)
        repo.openBook(book.id, "chat", id)
        repo.updateProgress(book.id, 0, 1)
        repo.setActive("chat", true)
    }

    @After
    fun closeRepository() = repo.close()

    @Test
    fun automaticPageContextStaysInTheActiveReadingChat() = runBlocking {
        val messages = listOf(UIMessage.user("早安"))
        assertEquals(messages, ReadContextTransformer(repo, "other", id).transform(ctx, messages))

        repo.setActive("chat", false)
        assertEquals(messages, ReadContextTransformer(repo, "chat", id).transform(ctx, messages))
    }

    @Test
    fun closingBookStopsAutomaticReadingContextEvenWithAnAssistantBookmark() = runBlocking {
        val messages = listOf(UIMessage.system("原有提示"), UIMessage.user("早安"))
        val transformer = ReadContextTransformer(repo, "chat", id)
        repo.addAnnotation(book.id, "chat", id, 0, 0, 0, 2, "记住这句话")
        repo.assistantOpenBook(book.id, "chat", id)
        val reading = transformer.transform(ctx, messages)
        assertTrue(reading.first().toText().contains("月光落在窗台上。"))

        repo.closeBook("chat")
        assertEquals(messages, transformer.transform(ctx, messages))
        assertEquals(messages, ReadContextTransformer(repo, "other", id).transform(ctx, messages))
    }

    @Test
    fun afterClosingAssistantCanStillRequestBooksAndReadInAnotherChatUntilRevoked() = runBlocking {
        repo.closeBook("chat")
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val scope = AppScope()
        try {
            val conversations = ConversationRepository(db.conversationDao(), db.messageNodeDao(), db.favoriteDao(), db,
                FilesManager(context, FilesRepository(db.managedFileDao()), scope), MessageFtsManager(db))
            val other = Conversation(assistantId = assistant.id, messageNodes = emptyList())
            db.conversationDao().insert(conversations.conversationToConversationEntity(other))
            startKoin { modules(module { single { repo }; single { conversations } }) }
            val caller = ToolInvocationContext(id, other.id.toString())
            val tool = readingTools(caller).single { it.name == "reading_tool" }
            val books = tool.execute(buildJsonObject { put("action", "list_books") })
            assertTrue((books.single() as UIMessagePart.Text).text.contains(book.title))

            val section = tool.execute(buildJsonObject {
                put("action", "read_section")
                put("book_id", book.id)
            })
            val text = (section.single() as UIMessagePart.Text).text
            assertTrue(text.contains("月光落在窗台上。"))
            assertFalse(text.contains("她翻开下一页。"))

            val messages = listOf(UIMessage.user("早安"))
            assertEquals(messages, ReadContextTransformer(repo, other.id.toString(), id).transform(ctx, messages))
            repo.authorizeStudy("chat", id, false)
            assertTrue(readingTools(caller).isEmpty())
        } finally {
            stopKoin()
            scope.cancel()
            db.close()
        }
    }
}
