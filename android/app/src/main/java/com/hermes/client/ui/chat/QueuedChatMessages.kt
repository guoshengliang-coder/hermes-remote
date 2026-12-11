package com.hermes.client.ui.chat

internal data class QueuedChatMessage(
    val id: String,
    val text: String,
    val attachments: List<PendingAttachment>,
    val attachmentCount: Int = attachments.size,
)

internal data class QueuedChatMessages(
    val messages: List<QueuedChatMessage> = emptyList(),
    val paused: Boolean = false,
    val forceId: String? = null,
    val stopping: Boolean = false,
    val restored: Boolean = false,
    val dispatchingId: String? = null,
) {
    val next: QueuedChatMessage?
        get() = when {
            stopping || dispatchingId != null -> null
            forceId != null -> messages.firstOrNull { it.id == forceId }
            paused -> null
            else -> messages.firstOrNull()
        }

    fun remove(id: String): QueuedChatMessages {
        val remaining = messages.filterNot { it.id == id }
        return copy(
            messages = remaining,
            paused = paused && remaining.isNotEmpty(),
            forceId = forceId?.takeUnless { it == id },
        )
    }
}
