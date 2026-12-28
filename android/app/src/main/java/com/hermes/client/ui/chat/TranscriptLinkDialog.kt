package com.hermes.client.ui.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.core.net.toUri
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.hermes.client.data.error.AppErrorCode
import com.hermes.client.data.network.TranscriptLinkDto
import com.hermes.client.ui.localization.*

internal fun transcriptSendIntent(url: String) = Intent(Intent.ACTION_SEND).apply {
    type = "text/plain"
    putExtra(Intent.EXTRA_TEXT, url)
}

@Composable
internal fun TranscriptLinkDialog(
    links: TranscriptLinksViewModel,
    prepare: ((Boolean) -> Unit)? = null,
) {
    val state by links.state.collectAsStateWithLifecycle()
    val account by links.account.collectAsStateWithLifecycle()
    if (!state.visible) return
    val context = LocalContext.current
    val language = LocalAppLanguage.current
    val lifecycle = LocalLifecycleOwner.current
    var confirm by remember { mutableStateOf<TranscriptLinkDto?>(null) }
    fun action(block: () -> Unit): Boolean {
        return try { block(); true } catch (_: Exception) {
            Toast.makeText(context, linkError(AppErrorCode.LINK_OPEN).localizedMessage(language), Toast.LENGTH_LONG).show()
            false
        }
    }
    fun send(url: String) = action {
        context.startActivity(Intent.createChooser(transcriptSendIntent(url), localized(language, "分享链接", "Share link")))
    }
    if (account == null || !links.matchesLogin()) {
        if (state.error?.code == AppErrorCode.LINK_OWNER) {
            AlertDialog(onDismissRequest = links::close,
                text = { Text(linkError(AppErrorCode.LINK_OWNER).localizedMessage(language)) },
                confirmButton = { TextButton(onClick = links::close) { Text(l10n("关闭", "Close")) } })
            return
        }
        LaunchedEffect(Unit) { links.close() }
        return
    }
    LaunchedEffect(state.send, lifecycle) {
        val link = state.send ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (links.matchesLogin() && links.state.value.send == link) {
                links.consumed()
                if (send(link)) links.close()
            }
        }
    }
    if (state.send != null) return
    Dialog(onDismissRequest = { if (!state.busy) links.close() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(horizontal = 20.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(if (state.records == null) l10n("预览网页分享", "Preview link") else l10n("我的分享", "My shares"),
                        Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = links::close, enabled = !state.busy || state.draft == null) {
                        Text(l10n("关闭", "Close"))
                    }
                }
                Text(l10n("任何持链接者都能永久查看。删除原会话不会撤销分享，请检查正文和图片中的隐私信息。",
                    "Anyone with the link can read it indefinitely, even after deleting the chat. Check text and images for private data."),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 12.dp))
                state.error?.let {
                    Text(it.localizedMessage(language), Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.error)
                    if (it.retryable && state.draft == null) {
                        TextButton(onClick = { if (prepare != null && state.records == null) prepare(state.includeImages) else links.list() }) {
                            Text(l10n("重试", "Retry"))
                        }
                    }
                    if (prepare != null && state.draft == null && state.includeImages && it.code in setOf(AppErrorCode.LINK_IMAGE, AppErrorCode.LINK_LIMIT)) {
                        TextButton(onClick = { prepare(false) }) { Text(l10n("不含图片重新预览", "Preview without pictures")) }
                    }
                }
                state.draft?.let { draft ->
                    var ready by remember(draft.operation) { mutableStateOf(false) }
                    var attempt by remember(draft.operation) { mutableIntStateOf(0) }
                    var timedOut by remember(draft.operation, attempt) { mutableStateOf(false) }
                    LaunchedEffect(draft.operation, attempt, ready) {
                        if (!ready) {
                            kotlinx.coroutines.delay(15_000)
                            timedOut = true
                        }
                    }
                    if (timedOut && !ready) {
                        Text(linkError(AppErrorCode.LINK_FAILED).localizedMessage(language))
                        TextButton(onClick = { attempt++ }) { Text(l10n("重试", "Retry")) }
                    } else key(attempt) {
                        LinkPreview(draft, Modifier.weight(1f)) {
                            ready = it
                            if (!it) timedOut = true
                        }
                    }
                    if (prepare != null && draft.messages.any { it.images.isNotEmpty() }) {
                        TextButton(onClick = { prepare(false) }, enabled = !state.busy) { Text(l10n("排除所有图片", "Exclude all pictures")) }
                    }
                    Button(onClick = { links.publish(draft) }, enabled = ready && !state.busy && state.error?.retryable != false,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                        Text(l10n("生成链接并分享", "Create link and share"))
                    }
                }
                state.records?.let { records ->
                    if (records.isEmpty()) Text(l10n("暂无分享", "No shares"), Modifier.padding(vertical = 20.dp))
                    LazyColumn {
                        items(records, key = { it.id }) { record ->
                            Text(record.title, Modifier.padding(top = 20.dp), style = MaterialTheme.typography.titleMedium)
                            Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(record.created)),
                                style = MaterialTheme.typography.bodySmall)
                            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                TextButton(onClick = { send(record.url) }) { Text(l10n("分享", "Share")) }
                                TextButton(onClick = { action {
                                    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(record.title, record.url))
                                    Toast.makeText(context, localized(language, "已复制", "Copied"), Toast.LENGTH_SHORT).show()
                                } }) { Text(l10n("复制", "Copy")) }
                                TextButton(onClick = { action { context.startActivity(Intent(Intent.ACTION_VIEW, record.url.toUri())) } }) {
                                    Text(l10n("预览", "Open"))
                                }
                                TextButton(onClick = { confirm = record }, enabled = !state.busy) {
                                    Text(l10n("撤销", "Revoke"), color = MaterialTheme.colorScheme.error)
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }
    confirm?.let { record ->
        AlertDialog(onDismissRequest = { confirm = null },
            title = { Text(l10n("撤销分享？", "Revoke link?")) },
            text = { Text(record.title + "\n" + l10n("原链接将无法再访问正文和图片。", "This link will stop serving text and images.")) },
            confirmButton = { TextButton(onClick = { confirm = null; links.revoke(record.id) }) { Text(l10n("撤销", "Revoke")) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(l10n("取消", "Cancel")) } })
    }
}
