package com.hermes.client.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hermes.client.ui.localization.AppLanguage
import com.hermes.client.ui.localization.localized

@Composable
internal fun QueuedChatBar(
    queue: QueuedChatMessages,
    connected: Boolean,
    conversationId: String,
    language: AppLanguage,
    onForce: (String) -> Unit,
    onRemove: (String) -> Unit,
    onResume: () -> Unit,
) {
    val head = queue.messages.firstOrNull() ?: return
    var expanded by rememberSaveable(conversationId) { mutableStateOf(false) }
    val count = queue.messages.size
    val canForce = connected && !queue.stopping && queue.dispatchingId == null
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(horizontal = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val detail = when {
                    queue.stopping -> localized(language, "处理中…", "Working…")
                    queue.dispatchingId != null -> localized(language, "正在发送…", "Sending…")
                    !connected -> localized(language, "等待连接", "Waiting for connection")
                    queue.paused -> localized(language, "已暂停", "Paused")
                    !expanded -> head.preview()
                    else -> null
                }
                TextButton(onClick = { expanded = !expanded }) {
                    Text(
                        localized(language, "$count 条未发送 ${if (expanded) "⌃" else "⌄"}",
                            "$count unsent ${if (expanded) "⌃" else "⌄"}"),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                    )
                }
                Text(
                    detail.orEmpty(),
                    modifier = Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                if (queue.paused && expanded) TextButton(onClick = onResume, enabled = connected && !queue.stopping) {
                    Text(localized(language, "继续排队", "Resume queue"))
                }
                if (!expanded) ForceQueueButton(head.id, canForce, language, onForce)
            }
            if (expanded) LazyColumn(Modifier.heightIn(max = 144.dp)) {
                items(queue.messages, key = { it.id }) { message ->
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            message.preview(), Modifier.weight(1f).padding(horizontal = 6.dp),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        ForceQueueButton(message.id, canForce, language, onForce)
                        IconButton(onClick = { onRemove(message.id) }, enabled = !queue.stopping && queue.dispatchingId != message.id) {
                            Icon(Icons.Rounded.Close, localized(language, "移除此条", "Remove queued message"))
                        }
                    }
                }
            }
        }
    }
}

private fun QueuedChatMessage.preview(): String =
    text.trim().ifEmpty { attachments.joinToString { it.name } }

@Composable
private fun ForceQueueButton(
    id: String,
    enabled: Boolean,
    language: AppLanguage,
    onForce: (String) -> Unit,
) {
    TextButton(onClick = { onForce(id) }, enabled = enabled) {
        Text(localized(language, "强制发送", "Send now"), maxLines = 1)
    }
}
