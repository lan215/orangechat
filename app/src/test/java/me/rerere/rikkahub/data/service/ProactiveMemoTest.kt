package me.rerere.rikkahub.data.service

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.buildProactiveMemoTools
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class ProactiveMemoTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private fun store(role: String = "bear", chat: String = "home") = ProactiveMemoStore(context, role, chat)

    @Before fun reset() {
        store("bear", "home").clear()
        store("other", "home").clear()
    }

    @Test fun `memos support add update complete drop expiry deduplication and prompt isolation`() {
        val t0 = 1_700_000_000_000L
        val s = store()
        val added = s.add(
            title = "下次经过絮语森林再去看看胆小的精灵",
            context = "它藏在石桥下面",
            sharePlan = "先保密，等它愿意回家再给惊喜",
            expireDays = 2,
            now = t0,
        )
        // Duplicate open title refreshes instead of duplicating.
        val refreshed = s.add(
            title = "下次经过絮语森林再去看看胆小的精灵",
            context = "它喜欢松果",
            expireDays = 2,
            now = t0 + 1000L,
        )
        assertEquals(added.id, refreshed.id)
        assertEquals(1, s.openMemos(t0 + 2000L).size)
        assertEquals("它喜欢松果", s.openMemos(t0 + 2000L).single().context)

        val prompt = s.formatForProactivePrompt(t0 + 2000L)
        assertTrue(prompt.contains("<proactive_unfinished_memos>"))
        assertTrue(prompt.contains("絮语森林"))
        assertTrue(prompt.contains("先保密"))
        assertEquals("", store("other", "home").formatForProactivePrompt(t0 + 2000L))

        val second = s.add(title = "帮山那边送信", expireDays = 10, now = t0)
        assertNotNull(s.markStatus(second.id, ProactiveMemo.STATUS_DONE, "已经送到了", now = t0 + 5000L))
        assertEquals(1, s.openMemos(t0 + 5000L).size)

        // After 2 days, the first memo expires automatically.
        val afterThreeDays = t0 + TimeUnit.DAYS.toMillis(3)
        assertTrue(s.openMemos(afterThreeDays).isEmpty())
        assertEquals("", s.formatForProactivePrompt(afterThreeDays))
    }

    @Test fun `proactive_memo tool supports full CRUD lifecycle`() = runBlocking {
        val now = 1_700_000_000_000L
        val tool = buildProactiveMemoTools(context, "bear", "home", now = { now }).single()
        assertEquals("proactive_memo", tool.name)

        val addRes = tool.execute(buildJsonObject {
            put("action", "add")
            put("title", "去迎风小镇看朋友")
            put("context", "还没去论坛回帖")
            put("share_plan", "回来再说")
            put("expire_days", 5)
        }).single() as UIMessagePart.Text
        val memoId = Json.parseToJsonElement(addRes.text).jsonObject["memo"]!!.jsonObject["id"]!!.jsonPrimitive.content

        val listRes = tool.execute(buildJsonObject { put("action", "list") }).single() as UIMessagePart.Text
        assertEquals(1, Json.parseToJsonElement(listRes.text).jsonObject["open"]!!.jsonArray.size)

        tool.execute(buildJsonObject {
            put("action", "update")
            put("id", memoId)
            put("context", "已经回复了帖子，下次去看结果")
        })
        assertEquals("已经回复了帖子，下次去看结果", store().openMemos(now).single().context)

        tool.execute(buildJsonObject {
            put("action", "complete")
            put("id", memoId)
            put("note", "搞定啦")
        })
        assertTrue(store().openMemos(now).isEmpty())
    }

    @Test fun `TODO protocol lines are parsed and stripped from visible chat reply`() {
        val silent = parseProactiveDecision(
            "[NOTE:去森林陪了精灵一会儿]\n[TODO:下次再带松果去絮语森林]\n[SILENT]",
            false,
        )
        assertFalse(silent.shouldSend)
        assertTrue(silent.silentActivity)
        assertEquals(listOf("下次再带松果去絮语森林"), silent.pendingTodos)

        val contact = parseProactiveDecision(
            "[NOTE:逛了一圈]\n[TODO:明天去看看信寄到了没有]\n[CONTACT] 刚出门散了会儿步～",
            false,
        )
        assertTrue(contact.shouldSend)
        assertEquals("刚出门散了会儿步～", contact.message)
        assertFalse(contact.message.contains("TODO"))
        assertEquals(listOf("明天去看看信寄到了没有"), contact.pendingTodos)
    }
}
