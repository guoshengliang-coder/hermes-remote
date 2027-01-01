package com.hermes.client.ui.chat

import com.hermes.client.domain.ChatMessage
import com.hermes.client.domain.DeliveryState
import com.hermes.client.domain.Role
import com.hermes.client.ui.localization.AppLanguage
import com.hermes.client.ui.localization.localized

/** Retain individual persisted IDs even when the chat visually merges several answers. */
internal data class ShareTurn(val number: Int, val rows: List<ChatMessage>, val complete: Boolean) {
    val prompt get() = rows.first()
}

private val inlineThought = Regex("""(?is)<think>.*?(?:</think>|$)""")

// Attachments may have been extracted before a private block was stripped. Never carry
// those untraceable references into the preview, long image or public reader.
private fun ChatMessage.excerptSource(): ChatMessage {
    val visible = when (role) {
        Role.USER -> withoutCompressionScaffolding(withoutAttachedContextScaffolding(text))
        Role.ASSISTANT -> inlineThought.replace(text, "")
        else -> text
    }
    val body = if (role == Role.USER) withoutAttachmentScaffolding(visible) else visible
    return if (omitExcerptMedia || visible != text) copy(text = body, files = emptyList(), images = emptyList())
        else copy(text = body)
}

private fun ChatMessage.directContent(): ChatMessage {
    val m = excerptSource().organizedForDisplay()
    return m.copy(
        tools = emptyList(), thinking = "", thinkingParts = emptyList(), thinkingSource = null,
        images = m.images.filter { m.deliveredImageIds?.contains(it.id) != false },
        files = m.files.filter { m.deliveredFileIds?.contains(it.id) != false },
    )
}

internal fun shareTurns(messages: List<ChatMessage>, running: Boolean): List<ShareTurn> {
    val starts = turnGroups(messages).mapNotNull { it.promptIndex }
    return starts.mapIndexed { i, start ->
        val end = starts.getOrNull(i + 1) ?: messages.size
        val group = messages.subList(start, end)
        val prompt = group.first().directContent()
        val replies = group.asSequence().drop(1)
            .filter { it.role == Role.ASSISTANT && timelineNoteFor(it) == null }
            .map { it.directContent() }
            .filter { it.text.isNotBlank() || it.files.isNotEmpty() || it.images.isNotEmpty() }
            .toList()
        val complete = replies.isNotEmpty() && !(running && end == messages.size) &&
            (prompt.text.isNotBlank() || prompt.files.isNotEmpty() || prompt.images.isNotEmpty()) &&
            group.none { it.isStreaming || it.isError || it.interrupted || it.delivery != DeliveryState.SENT }
        ShareTurn(i + 1, listOf(prompt) + replies, complete)
    }
}

internal fun ChatMessage.sharePreview(language: AppLanguage): String = buildList {
    if (text.isNotBlank()) add(text)
    addAll(attachmentLines(this@sharePreview, language))
    if (images.isNotEmpty()) add(localized(language, "图片", "Images") + " ×${images.size}")
}.joinToString("\n")

internal fun shareRange(numbers: List<Int>): String = buildList {
    var i = 0
    while (i < numbers.size) {
        val start = numbers[i]
        while (i + 1 < numbers.size && numbers[i + 1] == numbers[i] + 1) i++
        add(if (start == numbers[i]) "$start" else "$start–${numbers[i]}")
        i++
    }
}.joinToString(", ")

internal class TranscriptSelection(val turns: List<ShareTurn>) {
    init {
        require(turns.isNotEmpty() && turns.all { it.complete } && turns.zipWithNext().all { it.first.number < it.second.number })
    }
    val messages = turns.flatMap { it.rows }
    val range = shareRange(turns.map { it.number })
    fun summary(language: AppLanguage) = localized(language,
        "已选 ${turns.size} 轮 · 第 ${range.replace(", ", "、")} 轮", "Selected ${turns.size} · $range")

    fun linkRows(history: List<ChatMessage>, running: Boolean): List<ChatMessage>? {
        if (!matches(history, running, persisted = true)) return null
        val ids = messages.map { it.serverId }.toSet()
        if (ids.size != messages.size) return null
        return history.filter { it.serverId in ids }.takeIf { it.size == messages.size }?.map { it.excerptSource() }
    }

    // Never use position alone. linkHistory may realign UI ids but must retain the same server rows.
    fun matches(history: List<ChatMessage>, running: Boolean, persisted: Boolean = false): Boolean {
        val starts = turnGroups(history).mapNotNull { it.promptIndex }
        return turns.all { turn ->
            val start = starts.getOrNull(turn.number - 1) ?: return false
            val end = starts.getOrNull(turn.number) ?: history.size
            val now = shareTurns(history.subList(start, end), running && end == history.size).singleOrNull() ?: return false
            now.complete && now.rows.size == turn.rows.size && turn.rows.indices.all { i ->
                val a = turn.rows[i]
                val b = now.rows[i]
                if (!persisted) a == b else a.serverId != null && a.serverId == b.serverId &&
                    a.role == b.role && a.text == b.text &&
                    a.images.map { listOf(it.id, it.remotePath, it.sourceUrl) } ==
                        b.images.map { listOf(it.id, it.remotePath, it.sourceUrl) } &&
                    a.files.map { listOf(it.id, it.name, it.remotePath) } ==
                        b.files.map { listOf(it.id, it.name, it.remotePath) }
            }
        }
    }
}
