package com.hermes.client.ui.sessions

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.hermes.client.data.repository.PinStore
import com.hermes.client.domain.Session
import com.hermes.client.ui.localization.LocalAppLanguage
import com.hermes.client.ui.localization.localized

internal fun importablePins(tokens: Set<String>, rows: List<Session>) = rows.filter {
    !it.deviceId.isNullOrBlank() && !it.profile.isNullOrBlank() && it.pinned != null &&
        !it.archived && !it.pendingLocalCreation && PinStore.token(it.profile, it.id, it.deviceId) in tokens
}

@Composable
internal fun LegacyPinImport(
    deviceName: String?, tokens: Set<String>, rows: List<Session>, busy: Boolean,
    apply: (List<Session>, Set<String>) -> Unit,
) {
    val candidates = importablePins(tokens, rows)
    if (candidates.isEmpty()) return
    val language = LocalAppLanguage.current
    val choices = candidates.filter { it.pinned == false }
    val identity = candidates.map { listOf(it.deviceId, it.profile, it.id, it.lineageRootId, it.title, it.pinned) }
    var selected by remember(identity) { mutableStateOf(emptySet<String>()) }
    if (choices.isEmpty()) {
        LaunchedEffect(identity, busy) { if (!busy) apply(candidates, emptySet()) }
        return
    }
    if (busy) return
    AlertDialog(
        onDismissRequest = { apply(candidates, emptySet()) },
        title = { Text(localized(language, "导入本机置顶", "Import local pins")) },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                Text(deviceName ?: choices.first().deviceId.orEmpty())
                Text(localized(language, "请核对角色和会话。选中后将为这台 Mac 的所有使用者置顶，未选项将跳过。",
                    "Check each profile and chat. Pins are shared with everyone using this Mac. Unselected chats will be skipped."))
                choices.forEach { row ->
                    val key = PinStore.token(row.profile, row.id, row.deviceId)
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(key in selected, role = Role.Checkbox) {
                        selected = if (it) selected + key else selected - key
                    }, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(key in selected, onCheckedChange = null)
                        Text(listOf(row.profile, row.title).joinToString(" · "), Modifier.padding(start = 12.dp))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = selected.isNotEmpty(), onClick = { apply(candidates, selected) }) {
                Text(localized(language, "导入所选", "Import selected"))
            }
        },
        dismissButton = {
            TextButton(onClick = { apply(candidates, emptySet()) }) { Text(localized(language, "跳过", "Skip")) }
        },
    )
}
