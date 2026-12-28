package com.hermes.client.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import com.hermes.client.ui.components.SendUpIcon
import com.hermes.client.ui.localization.AppLanguage
import com.hermes.client.ui.localization.localized
import com.hermes.client.ui.theme.ComposerActionInk
import com.hermes.client.ui.theme.composerActionColor
import com.hermes.client.ui.theme.composerActionOutline

/** One 48dp slot in expanded, compact and voice composers; callers retain action ownership. */
@Composable
internal fun ComposerActionButton(
    isStop: Boolean,
    enabled: Boolean,
    language: AppLanguage,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    queueing: Boolean = false,
    remoteOnly: Boolean = false,
) {
    IconButton(onClick = onClick, enabled = enabled, modifier = modifier.size(48.dp)) {
        Surface(
            shape = CircleShape,
            color = if (enabled) composerActionColor() else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.08f),
            border = if (enabled) BorderStroke(1.dp, composerActionOutline()) else null,
            modifier = Modifier.size(44.dp),
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = if (isStop) Icons.Rounded.Stop else SendUpIcon,
                    contentDescription = when {
                        remoteOnly -> localized(language, "请在电脑端停止", "Stop on your computer")
                        isStop -> localized(language, "停止", "Stop")
                        queueing -> localized(language, "加入待发送队列", "Add to send queue")
                        else -> localized(language, "发送", "Send")
                    },
                    modifier = Modifier.size(24.dp),
                    tint = if (enabled) ComposerActionInk else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                )
            }
        }
    }
}

/** A project lease proves activity only. This icon has no control callback. */
@Composable
internal fun RemoteStopIndicator(language: AppLanguage) {
    ComposerActionButton(isStop = true, enabled = false, language = language, onClick = {}, remoteOnly = true)
}
