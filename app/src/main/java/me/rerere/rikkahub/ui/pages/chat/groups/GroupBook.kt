package me.rerere.rikkahub.ui.pages.chat.groups

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.map
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

private fun freshId() = UUID.randomUUID().toString()

@Serializable
internal data class GroupCard(
    val id: String = freshId(), val name: String, val members: List<String>, val prompt: String = "",
)

@Serializable
internal data class GroupLine(
    val id: String = freshId(), val speaker: String? = null, val name: String, val text: String,
    val localOnly: Boolean = false,
)

@Serializable
internal data class GroupThread(
    val id: String = freshId(), val groupId: String, val name: String,
    val lines: List<GroupLine> = emptyList(),
    // A new member does not receive messages from before they joined.
    val joinedAt: Map<String, Int> = emptyMap(),
    val generation: Int = 0,
)

@Serializable
internal data class GroupBook(
    val cards: List<GroupCard> = emptyList(), val threads: List<GroupThread> = emptyList(),
) {
    fun saveCard(card: GroupCard): GroupBook {
        require(card.name.isNotBlank() && card.members.distinct().size == card.members.size && card.members.size >= 2)
        val previous = cards.find { it.id == card.id }
        if (previous == null) return copy(cards = cards + card)
        val added = card.members - previous.members.toSet()
        return copy(cards = cards.map { if (it.id == card.id) card else it }, threads = threads.map { thread ->
            if (thread.groupId != card.id) thread else thread.copy(generation = thread.generation + 1, joinedAt =
                thread.joinedAt.filterKeys { it in card.members } + added.associateWith { thread.lines.size })
        })
    }

    fun addThread(thread: GroupThread): GroupBook {
        require(cards.any { it.id == thread.groupId } && thread.name.isNotBlank() && threads.none { it.id == thread.id })
        return copy(threads = listOf(thread) + threads)
    }

    fun append(id: String, card: GroupCard, line: GroupLine): GroupBook {
        require(cards.contains(card) && (line.speaker == null || line.speaker in card.members))
        val old = threads.single { it.id == id && it.groupId == card.id }
        return copy(threads = listOf(old.copy(lines = old.lines + line)) + threads.filterNot { it.id == id })
    }
}

// The lab uses an isolated local store, not a fake assistant or a private chat.
// No keys, role prompts or API settings are copied here.
private val Context.groupData by preferencesDataStore(name = "lab_group_threads_v1")
internal class GroupStore(context: Context) {
    private val store = context.applicationContext.groupData
    private val bookKey = stringPreferencesKey("book")
    private fun read(raw: String?) = if (raw == null) GroupBook() else Json.decodeFromString<GroupBook>(raw)
    val books = store.data.map { read(it[bookKey]) }
    suspend fun change(editBook: (GroupBook) -> GroupBook): GroupBook = withContext(Dispatchers.IO) {
        val result = store.edit { data -> data[bookKey] = Json.encodeToString(editBook(read(data[bookKey]))) }
        read(result[bookKey])
    }
}
