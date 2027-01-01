package com.hermes.client.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.automirrored.rounded.ShortText
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hermes.client.ui.components.SheetCloseHandle
import com.hermes.client.ui.components.hermesSheetState
import com.hermes.client.ui.localization.LocalAppLanguage
import com.hermes.client.ui.localization.l10n
import com.hermes.client.ui.theme.ChatPromptLabel
import com.hermes.client.ui.theme.ChatPromptTime
import com.hermes.client.ui.theme.ChatSheetCount
import com.hermes.client.ui.theme.ChatSheetTitle
import com.hermes.client.ui.theme.chatSheetHairlineColor

internal class SharePickerState(val turns: List<ShareTurn>, position: Int) {
    var picking by mutableStateOf(false)
    var checked by mutableStateOf(emptySet<Int>())
    var expanded by mutableStateOf(emptySet<Int>())
    var selection by mutableStateOf<TranscriptSelection?>(null)
    val list = LazyListState((position - 2).coerceIn(0, (turns.size - 1).coerceAtLeast(0)))
}

private fun Set<Int>.flip(number: Int) = if (number in this) minus(number) else plus(number)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShareTranscriptSheet(
    picker: SharePickerState,
    onText: () -> Unit,
    onMarkdown: () -> Unit,
    onImage: () -> Unit,
    onDismiss: () -> Unit,
    onLink: () -> Unit,
) {
    val language = LocalAppLanguage.current
    val selection = picker.selection
    fun back() {
        when {
            picker.picking -> picker.picking = false
            selection != null -> picker.picking = true
            else -> onDismiss()
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = hermesSheetState(),
        sheetGesturesEnabled = false, dragHandle = { SheetCloseHandle(onDismiss) },
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (picker.picking || selection != null) {
                IconButton(onClick = ::back) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, l10n("返回", "Back"))
                }
            }
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(if (picker.picking) l10n("选择轮次", "Select turns") else l10n("分享对话", "Share transcript"),
                    Modifier.weight(1f, fill = false), style = ChatSheetTitle)
                if (picker.picking) {
                    val total = picker.turns.size
                    Text(l10n("$total 轮", "$total turns"),
                        Modifier.padding(start = 8.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape)
                            .padding(horizontal = 8.dp, vertical = 4.dp), style = ChatSheetCount)
                }
            }
            IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, l10n("关闭", "Close")) }
        }
        if (picker.picking) {
            TurnChecklist(picker)
            return@ModalBottomSheet
        }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(12.dp)).padding(4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (selection == null) {
                    Text(l10n("全部对话", "Entire chat"), Modifier.weight(1f)
                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp))
                        .padding(10.dp), textAlign = TextAlign.Center)
                } else {
                    Text(selection.summary(language), Modifier.weight(1f).padding(8.dp), color = MaterialTheme.colorScheme.primary)
                }
                TextButton(onClick = { picker.picking = true },
                    modifier = if (selection == null) Modifier.weight(1f) else Modifier) {
                    Text(if (selection == null) l10n("选择轮次", "Select turns") else l10n("修改", "Edit"))
                }
            }
            if (selection != null) {
                Text(l10n("按原顺序合成一份「对话摘录」", "Combined in order as a chat excerpt"),
                    Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { picker.selection = null }, modifier = Modifier.padding(start = 12.dp)) {
                    Text(l10n("切换为全部对话", "Switch to entire chat"))
                }
            }
            val blank = selection?.messages.orEmpty().any { it.text.isBlank() }
            val needsImages = selection?.messages.orEmpty().any { it.text.isBlank() && it.files.isEmpty() }
            ShareFormatRow(Icons.AutoMirrored.Rounded.ShortText, l10n("文字", "Plain text"),
                if (blank) l10n("含纯附件消息，请改用长图或网页链接", "Attachment-only message. Use an image or link.")
                else l10n("直接粘贴到聊天，适合短对话", "Paste straight into a chat — best for short conversations"),
                onText, enabled = !blank)
            ShareFormatRow(Icons.Rounded.Description, l10n("Markdown 文件", "Markdown file"),
                if (needsImages) l10n("含纯图片消息，请改用长图或网页链接", "Image-only message. Use an image or link.")
                else l10n("保留格式，适合归档或再编辑", "Keeps formatting — best for archiving or editing"),
                onMarkdown, enabled = !needsImages)
            ShareFormatRow(Icons.Rounded.Image, l10n("长图", "Image"),
                l10n("一张图发出去，适合直接给人看", "One picture to send — best for reading right away"), onImage)
            ShareFormatRow(Icons.Rounded.Link, l10n("网页链接", "Web link"),
                l10n("预览已完成的消息，确认后生成公开链接", "Preview completed messages before creating a public link"), onLink)
            Spacer(Modifier.size(20.dp))
        }
    }
}

@Composable
private fun ColumnScope.TurnChecklist(picker: SharePickerState) {
    val language = LocalAppLanguage.current
    val count = picker.checked.size
    Text(if (picker.turns.none { it.complete }) l10n("暂无已完成的问答", "No completed turns yet")
        else l10n("勾选提问，将一并分享对应的回复。", "Select prompts to include their replies."),
        Modifier.padding(horizontal = 20.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall)
    // Seven single-line turns at default text size, as in the picker design.
    LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 518.dp).padding(horizontal = 12.dp), state = picker.list) {
        items(picker.turns, key = { it.number }) { turn ->
            val n = turn.number
            val checked = n in picker.checked
            val expanded = n in picker.expanded
            val colors = MaterialTheme.colorScheme
            val prompt = turn.prompt
            val summary = promptSummary(prompt, language)
            HorizontalDivider(color = chatSheetHairlineColor())
            Row(Modifier.fillMaxWidth().toggleable(checked, enabled = turn.complete,
                role = androidx.compose.ui.semantics.Role.Checkbox,
                onValueChange = { picker.checked = picker.checked.flip(n) })
                .padding(horizontal = 8.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(26.dp).background(
                    if (checked) colors.primary.copy(alpha = 0.10f) else colors.surfaceContainerHigh, CircleShape),
                    contentAlignment = Alignment.Center) {
                    Text(n.toString(), style = ChatSheetCount, color = if (checked) colors.primary else colors.onSurfaceVariant)
                }
                Column(Modifier.weight(1f)) {
                    Text(if (expanded) prompt.sharePreview(language) else summary, style = ChatPromptLabel,
                        maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
                    FlowRow(Modifier.fillMaxWidth().padding(top = 7.dp, bottom = 3.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        prompt.timestamp?.let {
                            val stamp = formatTimeSeparator(it, language)
                            val time = if (':' in stamp && ' ' !in stamp) l10n("今天 $stamp", "Today $stamp") else stamp
                            Text(time, Modifier.alignByBaseline(), style = ChatPromptTime, color = colors.onSurfaceVariant)
                        }
                        if (turn.complete) {
                            Text(if (expanded) l10n("收起回复", "Hide reply") else l10n("查看回复", "View reply"),
                                Modifier.alignByBaseline().clickable(role = androidx.compose.ui.semantics.Role.Button) {
                                    picker.expanded = picker.expanded.flip(n)
                                }, style = ChatPromptTime, fontWeight = FontWeight.Medium, color = colors.primary)
                        } else Text(l10n("问答未完成", "Incomplete"), Modifier.alignByBaseline(),
                            style = ChatPromptTime, color = colors.onSurfaceVariant)
                    }
                }
                Checkbox(checked, onCheckedChange = null, enabled = turn.complete)
            }
            if (expanded) {
                // Match the content column above: outer inset + control width + gap.
                Column(Modifier.fillMaxWidth().padding(start = 46.dp, end = 40.dp, bottom = 12.dp)
                    .background(colors.surfaceContainerHigh, RoundedCornerShape(10.dp)).padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    turn.rows.drop(1).forEach { row ->
                        Text(row.sharePreview(language), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
    HorizontalDivider()
    Row(Modifier.padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(l10n("已选 $count / ${picker.turns.size} 轮", "$count / ${picker.turns.size} selected"), Modifier.weight(1f))
        Button(enabled = count > 0, onClick = {
            picker.selection = TranscriptSelection(picker.turns.filter { it.number in picker.checked })
            picker.picking = false
        }) { Text(l10n("下一步（$count 轮）", "Next ($count)")) }
    }
}

/**
 * Where the chosen format goes (HG-40). A second layer rather than a fourth row on the format
 * sheet: format and destination are different questions, and side by side "share into a
 * conversation" reads as a fourth format.
 *
 * 分享到会话 leads and the system sheet is last, by DESIGN.md §5.4's rule that the exit action
 * goes at the bottom — the system sheet hands the content out of the app.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShareDestinationSheet(
    onIntoConversation: () -> Unit,
    onSystemShare: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = hermesSheetState()) {
        Text(
            l10n("分享到哪里", "Share where"),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(start = 20.dp, bottom = 4.dp),
        )
        ShareFormatRow(
            icon = Icons.Rounded.Forum,
            title = l10n("分享到会话", "Into a conversation"),
            subtitle = l10n("放进这台设备上的另一个对话，等你补一句再发", "Drop it into another conversation here — add a note before sending"),
            onClick = onIntoConversation,
        )
        ShareFormatRow(
            icon = Icons.Rounded.IosShare,
            title = l10n("系统分享", "System share sheet"),
            subtitle = l10n("发给其他应用或保存到手机", "Send to another app, or save it"),
            onClick = onSystemShare,
        )
        androidx.compose.foundation.layout.Spacer(Modifier.size(20.dp))
    }
}

@Composable
private fun ShareFormatRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(24.dp),
        )
        Column(Modifier.padding(start = 16.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
