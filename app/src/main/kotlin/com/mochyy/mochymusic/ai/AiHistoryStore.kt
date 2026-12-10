// AiHistoryStore.kt

package com.mochyy.mochymusic.ai

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** one bubble in a conversation */
data class AiTurn(
    val role: String,
    val text: String,
    val at: Long = System.currentTimeMillis(),
    /** a feature that produced this turn, when it wasn't a plain chat: playlist, dj, info, lyrics, search */
    val action: String? = null,
)

data class AiConversation(
    val id: String,
    var title: String,
    var updatedAt: Long,
    val turns: MutableList<AiTurn> = mutableListOf(),
)

/**
 * Conversations on disk as plain JSON, one small file each, capped so the folder can't grow forever.
 * Nothing here leaves the phone; deleting a chat removes the file.
 */
@Singleton
class AiHistoryStore @Inject constructor(@ApplicationContext context: Context) {
    private val dir = File(context.filesDir, "ai-fusion/chats").also { it.mkdirs() }
    private val maxConversations = 40
    private val maxTurns = 200

    fun newConversation(): AiConversation =
        AiConversation(id = UUID.randomUUID().toString(), title = "New chat", updatedAt = System.currentTimeMillis())

    fun list(): List<AiConversation> {
        val files = dir.listFiles { file -> file.isFile && file.name.endsWith(".json") } ?: return emptyList()
        return files.mapNotNull { read(it) }.sortedByDescending { it.updatedAt }.take(maxConversations)
    }

    fun load(id: String): AiConversation? = read(File(dir, "$id.json"))

    fun save(conversation: AiConversation) {
        if (conversation.turns.isEmpty()) return
        conversation.updatedAt = System.currentTimeMillis()
        if (conversation.title == "New chat") {
            conversation.title = conversation.turns.firstOrNull { it.role == "user" }?.text
                ?.lineSequence()?.firstOrNull()?.take(60)?.trim()
                ?.ifBlank { null } ?: "New chat"
        }
        val turns = conversation.turns.takeLast(maxTurns)
        val json = JSONObject().apply {
            put("id", conversation.id)
            put("title", conversation.title)
            put("updatedAt", conversation.updatedAt)
            put("turns", JSONArray().apply {
                turns.forEach { turn ->
                    put(JSONObject().apply {
                        put("role", turn.role)
                        put("text", turn.text)
                        put("at", turn.at)
                        turn.action?.let { put("action", it) }
                    })
                }
            })
        }
        writeAtomically(File(dir, "${conversation.id}.json"), json.toString())
        prune()
    }

    fun delete(id: String) {
        File(dir, "$id.json").delete()
    }

    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }

    private fun read(file: File): AiConversation? = runCatching {
        if (!file.exists()) return null
        val json = JSONObject(file.readText())
        val turns = mutableListOf<AiTurn>()
        val array = json.optJSONArray("turns") ?: JSONArray()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val text = item.optString("text")
            if (text.isBlank()) continue
            turns += AiTurn(
                role = item.optString("role").ifBlank { "assistant" },
                text = text,
                at = item.optLong("at"),
                action = item.optString("action").takeIf { it.isNotBlank() },
            )
        }
        AiConversation(
            id = json.optString("id").ifBlank { file.nameWithoutExtension },
            title = json.optString("title").ifBlank { "Chat" },
            updatedAt = json.optLong("updatedAt"),
            turns = turns,
        )
    }.getOrNull()

    // written whole then swapped in, so a crash mid-write leaves the old chat rather than half a file
    private fun writeAtomically(target: File, text: String) {
        val temp = File(target.parentFile, target.name + ".tmp")
        temp.writeText(text)
        if (!temp.renameTo(target)) {
            target.writeText(text)
            temp.delete()
        }
    }

    private fun prune() {
        val files = dir.listFiles { file -> file.isFile && file.name.endsWith(".json") } ?: return
        if (files.size <= maxConversations) return
        files.sortedByDescending { it.lastModified() }.drop(maxConversations).forEach { it.delete() }
    }
}
