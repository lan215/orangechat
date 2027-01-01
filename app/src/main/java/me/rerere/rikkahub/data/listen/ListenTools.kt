package me.rerere.rikkahub.data.listen

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.executionCheckpointState
import me.rerere.rikkahub.data.ai.normalizedGenerationToolInput
import me.rerere.rikkahub.data.ai.tools.ToolInvocationContext
import me.rerere.rikkahub.data.repository.ConversationRepository
import org.koin.core.context.GlobalContext
import kotlin.uuid.Uuid

/** Only references to successful search receipts are needed across an approval pause. */
@Serializable
data class ListenSearchCheckpoint(val grantVersion: String, val songIds: List<String>)

private val receiptJson = Json { ignoreUnknownKeys = true }
private val songIdPattern = Regex("[0-9]{1,32}")

/** Owned by one foreground reply or one proactive run, including freshly rebuilt tool closures. */
class ListenTurnCatalog(internal val assistantId: String, internal val conversationId: String) : AutoCloseable {
    private val lock = Any()
    private val songs = linkedMapOf<String, ListenSong>()
    private var revision: String? = null
    private var closed = false

    // Diagnostic logs may outlive the generation and retain old tool closures.
    override fun close() = synchronized(lock) {
        songs.clear()
        revision = null
        closed = true
    }

    internal fun bind(grantVersion: String?) = synchronized(lock) {
        check(!closed) { "本轮一起听已结束" }
        if (revision != grantVersion) songs.clear()
        revision = grantVersion
    }

    internal fun remember(results: List<ListenSong>, grantVersion: String) = synchronized(lock) {
        check(!closed && revision == grantVersion) { "本轮一起听已结束或授权已改变" }
        results.forEach { songs[it.id] = it }
        while (songs.size > 100) songs.remove(songs.keys.first())
    }

    // Repository first, then catalog. Only short in-memory operations run under either lock.
    internal fun refreshGrant(
        repository: ListenRepository, expected: String? = null, results: List<ListenSong> = emptyList(),
    ): String? = synchronized(repository) {
        val current = repository.searchGrantVersion(conversationId, assistantId)
        bind(current)
        if (current != null && expected == current && results.isNotEmpty()) remember(results, current)
        current
    }

    internal fun find(id: String): ListenSong? = synchronized(lock) { songs[id] }

    internal fun checkpoint(): ListenSearchCheckpoint? = synchronized(lock) {
        revision?.takeIf { songs.isNotEmpty() }?.let { ListenSearchCheckpoint(it, songs.keys.toList()) }
    }

    internal fun restore(checkpoint: ListenSearchCheckpoint, messages: List<UIMessage>) {
        // Never hold the catalog lock while consulting the repository or decoding a receipt.
        val repository = GlobalContext.getOrNull()?.getOrNull<ListenRepository>() ?: return
        val grant = refreshGrant(repository) ?: return
        if (grant != checkpoint.grantVersion) return
        val ids = checkpoint.songIds.takeLast(100).toSet()
        val restored = linkedMapOf<String, ListenSong>()
        // Recover metadata only from actual completed music searches since the last user message.
        val receipts = messages.takeLastWhile { it.role != MessageRole.USER }
        for (message in receipts) {
            if (message.role != MessageRole.ASSISTANT) continue
            for (tool in message.getTools()) {
                if (tool.toolName != "music_tool" || tool.executionCheckpointState != "completed") continue
                val results = runCatching {
                    val input = receiptJson.parseToJsonElement(tool.input.normalizedGenerationToolInput())
                    val action = input.jsonObject["action"]?.jsonPrimitive?.content
                    if (action != "search") return@runCatching emptyList<ListenSong>()
                    val text = (tool.output.single() as UIMessagePart.Text).text
                    receiptJson.decodeFromJsonElement<List<ListenSong>>(receiptJson.parseToJsonElement(text).jsonObject.getValue("songs"))
                }.getOrNull() ?: continue
                results.filter { it.id in ids && it.id.matches(songIdPattern) && it.title.isNotBlank() }
                    .associateByTo(restored) { it.id }
            }
        }
        refreshGrant(repository, grant, restored.values.toList())
    }
}

fun listenTools(context: ToolInvocationContext, turnCatalog: ListenTurnCatalog? = null): List<Tool> {
    if (context.isHeadless) return emptyList()
    val conversationId = context.callerConversationId ?: return emptyList()
    val assistantId = context.callerAssistantId ?: return emptyList()
    val repository = GlobalContext.getOrNull()?.getOrNull<ListenRepository>() ?: return emptyList()
    val catalog = turnCatalog ?: ListenTurnCatalog(assistantId, conversationId)
    if (catalog.conversationId != conversationId || catalog.assistantId != assistantId) return emptyList()
    val grant = catalog.refreshGrant(repository) ?: return emptyList()
    fun checkGrant(results: List<ListenSong> = emptyList()) {
        val current = catalog.refreshGrant(repository, grant, results)
        check(current == grant) { "当前聊天的陪听授权已关闭或改变" }
    }
    suspend fun checkAccess(results: List<ListenSong> = emptyList()) {
        checkGrant()
        val conversation = GlobalContext.get().get<ConversationRepository>()
            .getConversationById(Uuid.parse(conversationId))
        check(conversation?.assistantId?.toString() == assistantId) { "当前聊天或助手已改变" }
        // Reading the conversation suspends; revocation can happen while Room is responding.
        checkGrant(results)
    }
    return listOf(Tool(
        name = "music_tool",
        description = "共度一起听。action 可用 now_playing、search(query)、lyrics(song_id，可省略为当前歌曲；offset为起始行，按next_offset继续)、queue、" +
            "share(song_id,message,lines)、play_now、play_next、queue_add。歌曲ID须来自本轮搜索或当前队列。" +
            "message为点歌留言/赠语，分享的lines为想递给对方的歌词行（不限句数），空列表不代表原曲无歌词。仅当前助手已授权时可用。" +
            "play_now在已播放时切歌，停止时准备歌曲等待用户点播放。声音仅在用户设备播放，你获得的是歌词和进度。",
        parameters = { InputSchema.Obj(buildJsonObject {
            put("action", buildJsonObject {
                put("type", "string")
                put("enum", buildJsonArray {
                    listOf("now_playing", "search", "lyrics", "queue", "share", "play_now", "play_next", "queue_add").forEach { add(it) }
                })
            })
            for (key in listOf("query", "song_id", "message")) {
                put(key, buildJsonObject { put("type", "string") })
            }
            put("offset", buildJsonObject { put("type", "integer"); put("minimum", 0) })
            put("lines", buildJsonObject {
                put("type", "array")
                put("items", buildJsonObject { put("type", "string") })
            })
        }, required = listOf("action")) },
        execute = { args ->
            try {
                checkAccess()
                val input = args as? JsonObject ?: error("参数必须是对象")
                fun string(key: String) = input[key]?.jsonPrimitive?.contentOrNull.orEmpty()
                val action = string("action")
                val result: String = when (action) {
                    "now_playing" -> buildJsonObject {
                        put("context", repository.nowPlayingContext(conversationId, assistantId))
                        put("audioProvided", false)
                    }.toString()
                    "search" -> {
                        val query = string("query").trim()
                        require(query.length in 1..200) { "query须为1至200字" }
                        val songs = repository.search(query).take(10)
                        checkAccess(songs)
                        buildJsonObject { put("songs", buildJsonArray { songs.forEach { add(songJson(it)) } }) }.toString()
                    }
                    "queue" -> buildJsonObject {
                        val liveState = repository.state.value
                        val matches = liveState.conversationId == conversationId || liveState.ownerAssistantId == assistantId
                        check(matches && liveState.queue.isNotEmpty()) { "当前还没有播放队列" }
                        put("currentIndex", liveState.currentIndex)
                        put("songs", buildJsonArray {
                            liveState.queue.take(100).forEach { item ->
                                add(buildJsonObject {
                                    put("song", songJson(item.song)); put("origin", item.origin); put("message", item.message)
                                })
                            }
                        })
                    }.toString()
                    "lyrics" -> {
                        val liveState = repository.state.value
                        val id = string("song_id").ifBlank {
                            liveState.takeIf {
                                it.conversationId == conversationId || it.ownerAssistantId == assistantId
                            }?.current?.song?.id.orEmpty()
                        }
                        require(id.matches(Regex("[0-9]{1,32}"))) { "需要有效的song_id" }
                        val offset = input["offset"]?.let { it.jsonPrimitive.intOrNull ?: error("offset 须为非负整数") } ?: 0
                        require(offset >= 0) { "offset 须为非负整数" }
                        val lines = repository.lyrics(id)
                        checkAccess()
                        listenLyricsPage(id, lines, offset).toString()
                    }
                    "share", "play_now", "play_next", "queue_add" -> {
                        val id = string("song_id")
                        val song = catalog.find(id) ?: repository.state.value.takeIf {
                            it.conversationId == conversationId || it.ownerAssistantId == assistantId
                        }?.queue?.firstOrNull { it.song.id == id }?.song
                            ?: error("请先搜索歌曲并使用真实返回的ID")
                        val message = string("message").take(1000)
                        val selected = (input["lines"] as? JsonArray).orEmpty().take(200).map { it.jsonPrimitive.content.take(300) }
                        if (selected.isNotEmpty()) {
                            val actualLyrics = repository.lyrics(song.id).flatMap { listOf(it.text, it.translation) }.toSet()
                            require(selected.all { it.isNotBlank() && it in actualLyrics }) { "分享的歌词须来自该歌曲的真实歌词" }
                        }
                        checkAccess()
                        when (action) {
                            "play_now" -> repository.playForAssistant(song, conversationId, assistantId, message, expectedGrantVersion = grant)
                            "play_next", "queue_add" -> repository.enqueueForAssistant(
                                song, conversationId, assistantId, next = action == "play_next", message = message,
                                expectedGrantVersion = grant,
                            )
                        }
                        checkAccess()
                        if (action == "share" || action == "play_now") {
                            listenShareText(song, selected, message.ifBlank {
                                if (action == "play_now" && !repository.state.value.playing) "已准备好，点播放一起听" else ""
                            })
                        } else buildJsonObject { put("ok", true); put("action", action); put("song", songJson(song)) }.toString()
                    }
                    else -> error("不支持的音乐动作")
                }
                buildList {
                    add(UIMessagePart.Text(result))
                    if (action == "play_now") {
                        val playback = repository.state.value
                        add(UIMessagePart.Text(buildJsonObject {
                            put("playing", playback.playing)
                            put("loading", playback.loading)
                            put("status", if (playback.playing) "playing" else if (playback.loading) "buffering" else "prepared_waiting_for_user")
                        }.toString()))
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                listOf(UIMessagePart.Text(buildJsonObject { put("error", error.message ?: "音乐操作失败") }.toString()))
            }
        },
    ))
}

private fun songJson(song: ListenSong): JsonObject = buildJsonObject {
    put("id", song.id); put("title", song.title); put("artist", song.artist)
    put("album", song.album); put("cover", song.cover); put("durationMs", song.durationMs)
}

/** Paginate the service's timeline without discarding repeated lines or changing their order. */
internal fun listenLyricsPage(songId: String, lines: List<ListenLyric>, offset: Int): JsonObject {
    require(offset in 0..lines.size) { "offset 超出歌词范围" }
    val end = offset + minOf(200, lines.size - offset)
    return buildJsonObject {
        put("song_id", songId); put("audioProvided", false); put("total", lines.size); put("offset", offset)
        put("has_more", end < lines.size); put("next_offset", if (end < lines.size) JsonPrimitive(end) else JsonNull)
        put("lines", buildJsonArray { lines.subList(offset, end).forEach { line ->
            add(buildJsonObject { put("timeMs", line.timeMs); put("text", line.text); put("translation", line.translation) })
        } })
    }
}
