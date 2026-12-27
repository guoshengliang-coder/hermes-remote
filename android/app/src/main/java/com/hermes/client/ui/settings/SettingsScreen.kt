package com.hermes.client.ui.settings
import androidx.compose.material.icons.automirrored.rounded.ArrowBack

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.hermes.client.ui.localization.LocalAppLanguage
import com.hermes.client.ui.localization.localized

/** Settings hub — mirrors the desktop Settings sections (built out incrementally). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onMenu: () -> Unit,
    onNavigate: (String) -> Unit,
    vm: SettingsViewModel = androidx.hilt.navigation.compose.hiltViewModel(),
) {
    val language = LocalAppLanguage.current
    val outputHaptics by vm.outputHaptics.state.collectAsStateWithLifecycle()
    val workspace by vm.workspace.choices.state.collectAsStateWithLifecycle()
    val links: com.hermes.client.ui.chat.TranscriptLinksViewModel = androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel()
    val login by links.account.collectAsStateWithLifecycle()
    val supported by androidx.compose.runtime.produceState(false, login?.modelSyncGeneration) {
        value = links.available(null)
    }
    com.hermes.client.ui.chat.TranscriptLinkDialog(links)
    Scaffold(
        topBar = {
            com.hermes.client.ui.components.HermesTopBar(
                title = localized(language, "设置", "Settings"),
                navigationIcon = { IconButton(onClick = onMenu) { androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = localized(language, "返回", "Back")) } },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())) {
            Entry(localized(language, "Hermes GO 账号", "Hermes GO account"), localized(language, "邮箱登录与这台手机的会话", "Email sign-in and this phone's session")) { onNavigate("settings_account") }
            if (supported) {
                HorizontalDivider()
                Entry(localized(language, "我的分享", "My shares"), localized(language, "查看和撤销网页链接", "View and revoke conversation links")) { links.list() }
            }
            HorizontalDivider()
            Entry(localized(language, "语言", "Language"), localized(language, "跟随系统、简体中文或 English", "Follow the system, Simplified Chinese or English")) { onNavigate("settings_language") }
            HorizontalDivider()
            Entry(localized(language, "通知", "Notifications"), localized(language, "审批、定时任务和消息提醒", "Approvals, cron, and messaging alerts")) { onNavigate("settings_notifications") }
            HorizontalDivider()
            HorizontalDivider()
            WorkspaceLayoutSetting(workspace, vm.workspace.choices::mode, vm.workspace.choices::resetWidth)
            HorizontalDivider()
            OutputHapticsSetting(outputHaptics, vm.outputHaptics::setEnabled, vm.outputHaptics::retry)
            HorizontalDivider()
            Entry(localized(language, "视频缓存", "Video cache"), localized(language, "共享容量、自动清理与空间占用", "Shared capacity, cleanup and storage usage")) { onNavigate("settings_video_cache") }
            HorizontalDivider()
            Entry(localized(language, "记忆与预算", "Memory & budgets"), localized(language, "记忆、用户资料和默认模型", "Memory, user profile & default model")) { onNavigate("settings_memory") }
            // Moved here from the card page on 2026-09-11: the drawer's stats card became the
            // single 远程节点 card, so the usage page needed a home (docs/DESIGN.md §5.1, §5.14).
            Entry(localized(language, "用量", "Usage"), localized(language, "本周 token、模型占比与定时任务", "Weekly tokens, model mix and scheduled jobs")) { onNavigate("usage") }
            HorizontalDivider()
            Entry(localized(language, "消息渠道", "Messaging"), localized(language, "Telegram 等渠道的接入与开关", "Connect and toggle messaging platforms")) { onNavigate("messaging") }
            HorizontalDivider()
            Entry(localized(language, "智能体与工具", "Agents & tools"), localized(language, "开关技能、查看工具集", "Toggle skills, view toolsets")) { onNavigate("agents_tools") }
            HorizontalDivider()
            Entry(localized(language, "MCP 服务器", "MCP servers"), localized(language, "查看和编辑已连接的 MCP 服务器", "View and edit connected MCP servers")) { onNavigate("settings_mcp") }
            HorizontalDivider()
            Entry(localized(language, "API 密钥与环境变量", "API keys & env"), localized(language, "模型服务密钥和工具环境变量", "Provider keys and tool env vars")) { onNavigate("settings_env") }
            HorizontalDivider()
            Entry(localized(language, "诊断", "Diagnostics"), localized(language, "生成可分享的调试日志以排查错误", "Capture a shareable debug log to troubleshoot errors")) { onNavigate("settings_diagnostics") }
            HorizontalDivider()
            // TUNING-TEMP: the session-list tuning panel used to sit here, between 诊断 and 关于.
            // It moved under 诊断 → 组件展廊 (HG-53): a spike panel is a diagnostic, not a setting,
            // and the top level of this page should only carry things a user is meant to change.
            Entry(localized(language, "关于", "About"), localized(language, "应用与网关版本", "App and gateway version")) { onNavigate("settings_about") }
        }
    }
}

@Composable
private fun Entry(title: String, subtitle: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        modifier = Modifier.clickable { onClick() },
    )
}
