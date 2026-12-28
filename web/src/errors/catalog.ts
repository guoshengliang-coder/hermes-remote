// Registered HR-* codes the web client can surface (docs/ERROR_HANDLING.md). Text is copied from
// the registry's default explanations; do not reword a released code here without the registry.

export type RecoveryAction =
  | "retry"
  | "reconnect"
  | "sign-in"
  | "reload"
  | "select-device"
  | "composer" // say it again in the composer
  | "open-mac" // something must be fixed on the Mac
  | "new-session"
  | "details"
  | "none";

export interface CatalogEntry {
  zh: string;
  en: string;
  retryable: boolean;
  action: RecoveryAction;
}

export const CATALOG = {
  "HR-MODEL-001": { zh: "无法同步此 Mac 的模型偏好，请联网后重试。", en: "Couldn’t sync this Mac’s model preferences. Connect and retry.", retryable: true, action: "retry" },
  "HR-MODEL-002": { zh: "模型偏好已在其他客户端更新，请刷新后重新选择。", en: "Model preferences changed on another client. Refresh and choose again.", retryable: false, action: "none" },
  "HR-MODEL-003": { zh: "共享访客不能修改设备主人的模型偏好。", en: "Shared guests can’t change the device owner’s model preferences.", retryable: false, action: "none" },

  "HR-CONN-001": { zh: "手机当前没有可用网络，请检查 Wi-Fi 或移动网络，恢复后会自动重连。", en: "Your phone has no network. Check Wi-Fi or mobile data; the app reconnects once it's back.", retryable: true, action: "retry" },
  "HR-CONN-002": { zh: "连不上服务，自动检测也没能确定原因，请重试。", en: "Couldn't reach the service, and automatic checks couldn't find the cause. Retry.", retryable: true, action: "reconnect" },
  "HR-CONN-003": { zh: "Relay 已连上，但会话握手超时，请重试。", en: "The Relay connected, but the session handshake timed out. Retry.", retryable: true, action: "reconnect" },
  "HR-CONN-004": { zh: "连接中断，正在恢复会话。", en: "The connection was interrupted. Restoring the conversation.", retryable: true, action: "reconnect" },
  "HR-CONN-005": { zh: "手机能连上服务，但你电脑上的 Hermes Go 没有连接，请在电脑上打开它。", en: "The phone reached the service, but Hermes Go isn't connected on your computer. Open it there.", retryable: true, action: "retry" },
  "HR-CONN-006": { zh: "已连上这台 Mac，但上面的 Hermes 没有响应，请在 Mac 上检查 Hermes。", en: "Reached the Mac, but Hermes on it isn't responding. Check Hermes on the Mac.", retryable: true, action: "retry" },
  "HR-AUTH-003": { zh: "登录已过期，请重新登录。", en: "Your session expired. Sign in again.", retryable: false, action: "sign-in" },
  "HR-AUTH-004": { zh: "这台设备的登录已被撤销，请重新登录。", en: "This device's session was revoked. Sign in again.", retryable: false, action: "sign-in" },
  "HR-AUTH-005": { zh: "检测到登录凭据重复使用，为保护账号已退出这台设备。", en: "Reuse of a sign-in credential was detected, so this device was signed out for safety.", retryable: false, action: "sign-in" },
  "HR-AUTH-007": { zh: "登录请求过于频繁，请稍候再试。", en: "Too many sign-in requests. Wait a moment and try again.", retryable: true, action: "retry" },
  "HR-AUTH-009": { zh: "邮箱验证码无效或已过期，请重新获取验证码。", en: "The email code is invalid or expired. Request a new code.", retryable: false, action: "none" },
  "HR-AUTH-010": { zh: "登录邮件发送失败，请稍后重试。", en: "The sign-in email couldn't be sent. Try again shortly.", retryable: true, action: "retry" },
  "HR-AUTH-011": { zh: "此 Relay 尚未启用邮箱登录，请使用其他可用登录方式或原有连接方式。", en: "Email sign-in isn't enabled on this Gateway yet. Use another available method or the legacy connection.", retryable: false, action: "none" },
  "HR-AUTH-012": { zh: "无法验证此浏览器请求，请重新加载账号页面后重试。", en: "This browser request couldn't be verified. Reload the account page and try again.", retryable: false, action: "reload" },
  "HR-ACCOUNT-001": { zh: "此 Hermes GO 账号当前不可用，请联系支持。", en: "This Hermes GO account is currently unavailable. Contact support.", retryable: false, action: "none" },
  "HR-ACCOUNT-002": { zh: "账号服务暂时不可用，请稍后重试。", en: "The account service is temporarily unavailable. Try again shortly.", retryable: true, action: "retry" },
  "HR-ACCOUNT-003": { zh: "此 Relay 尚未启用账号登录，可继续使用原有连接方式。", en: "Account sign-in is not enabled on this Gateway yet. Continue with the legacy connection.", retryable: false, action: "none" },
  "HR-ACCOUNT-004": { zh: "账号请求格式无效，请更新客户端或重试。", en: "The account request is invalid. Update the client or try again.", retryable: false, action: "reload" },
  "HR-ACCOUNT-006": { zh: "找不到这个账号下的目标设备。", en: "The requested account resource was not found.", retryable: false, action: "none" },
  "HR-ACCOUNT-010": { zh: "此 Relay 尚未启用安全网页账号会话。", en: "Secure Web account sessions aren't enabled on this Gateway yet.", retryable: false, action: "none" },
  "HR-ACCOUNT-012": { zh: "此 Hermes GO 账号正在永久删除，已无法再次登录。", en: "This Hermes GO account is being permanently deleted and can no longer sign in.", retryable: false, action: "none" },
  "HR-BIND-001": { zh: "这个账号还没有连接 Desktop，请先在 Mac 上打开 Hermes Go Desktop。", en: "This account has no Desktop connection yet. Open Hermes Go Desktop on the Mac.", retryable: true, action: "open-mac" },
  "HR-BIND-008": { zh: "此 Relay 尚未启用 Desktop 绑定，可继续使用原有连接。", en: "Desktop binding isn't enabled on this Gateway yet. Continue with the legacy connection.", retryable: false, action: "none" },
  "HR-BIND-009": { zh: "请先选择要使用的 Mac，再打开此内容。", en: "Choose which Mac to use before opening this content.", retryable: false, action: "select-device" },
  "HR-BIND-011": { zh: "此 Mac 已无法由当前账号使用，请选择其他设备。", en: "That Mac is no longer available to this account. Choose another device.", retryable: false, action: "select-device" },
  "HR-RPC-003": { zh: "无法加载模型列表，请重试。", en: "Couldn't load the model list. Retry.", retryable: true, action: "retry" },
  "HR-RPC-004": { zh: "无法切换本会话的模型，请重试。", en: "Couldn't switch this conversation's model. Retry.", retryable: true, action: "retry" },
  "HR-RPC-005": { zh: "无法设置默认模型，请重试。", en: "Couldn't set the default model. Retry.", retryable: true, action: "retry" },
  "HR-RPC-008": { zh: "模型切换未收到确认，请查看当前模型后再操作。", en: "The model switch was not confirmed. Check the current model before trying again.", retryable: false, action: "details" },
  "HR-RPC-006": { zh: "无法调整推理强度，请重试。", en: "Couldn't change the reasoning effort. Retry.", retryable: true, action: "retry" },
  "HR-RPC-007": { zh: "Mac 上的 Hermes 无法执行命令，请查看详情。", en: "The Hermes on your Mac can't run commands. See the details.", retryable: false, action: "details" },
  "HR-RPC-001": { zh: "Relay 请求失败，请查看详情后重试。", en: "The Relay request failed. Review the details and retry.", retryable: true, action: "details" },
  "HR-RPC-002": { zh: "Relay 响应超时，请稍后重试。", en: "The Relay response timed out. Try again shortly.", retryable: true, action: "retry" },
  "HR-SESS-001": { zh: "会话不存在或已被删除。", en: "The conversation no longer exists or was deleted.", retryable: false, action: "new-session" },
  "HR-SESS-002": { zh: "会话连接已失效，正在重新挂接。", en: "The live conversation handle expired. Reattaching now.", retryable: true, action: "reconnect" },
  "HR-SESS-003": { zh: "项目文件夹在 Mac 上不存在，请重新加载项目后重试。", en: "The project folder no longer exists on the Mac. Reload projects and retry.", retryable: true, action: "retry" },
  "HR-SESS-005": { zh: "无法移动会话到该项目，请重试。", en: "Couldn't move the conversation to that project. Retry.", retryable: true, action: "retry" },
  "HR-SESS-004": { zh: "会话正在运行，无法移动项目，请等待完成后重试。", en: "The conversation is running, so its project can't be changed. Wait for it to finish and retry.", retryable: true, action: "retry" },
  "HR-SESS-022": { zh: "消息投递结果未知，请重新核对状态。暂时无法撤回或重发。", en: "Message delivery is unknown. Check its status; it cannot be withdrawn or resent yet.", retryable: false, action: "details" },
  "HR-SESS-030": { zh: "无法保存待发送消息，请检查本机存储后重试。", en: "Could not save the pending message. Check local storage and try again.", retryable: true, action: "retry" },
  "HR-SESS-007": { zh: "消息未发送，点按气泡重试。", en: "The message was not sent. Tap the bubble to retry.", retryable: true, action: "retry" },
  "HR-SESS-013": { zh: "该会话正在另一个客户端上运行，请在那边结束后重试。", en: "This conversation is running on another client. Finish it there, then retry.", retryable: true, action: "retry" },
  "HR-SESS-016": { zh: "Mac 上的 Hermes 找不到 PDF 渲染依赖，无法附加 PDF。", en: "Hermes on the Mac can't find its PDF rendering dependency, so the PDF can't be attached.", retryable: false, action: "open-mac" },
  "HR-SESS-017": { zh: "这个会话的内容太大，Mac 无法把它传过来，请开新会话继续。", en: "This conversation is too large for the Mac to send. Start a new one to continue.", retryable: false, action: "new-session" },
  "HR-CLARIFY-001": { zh: "这个提问已失效，agent 没有收到这次回答，请在输入框直接说明你的选择。", en: "The clarify question expired before the answer arrived; tell the agent your choice in the composer.", retryable: false, action: "composer" },
  "HR-APPROVAL-003": { zh: "这次审批没有送达：这条审批已不再等待回答（可能已超时、运行已停止，或已在其他设备上处理）。如仍需要，请在输入框重新说明。", en: "This approval didn't reach the agent: the request was no longer waiting (it may have timed out, the run stopped, or it was answered on another device). If you still want it, say so in the composer.", retryable: false, action: "composer" },
  "HR-COMPAT-001": { zh: "这台 Mac 上的 Hermes 与 Hermes GO 不兼容，会话或历史记录可能无法打开。请更新 Hermes GO，或把 Hermes 恢复到兼容版本。", en: "The Hermes on this Mac isn't compatible with Hermes GO, so conversations or history may not open. Update Hermes GO, or return Hermes to a compatible version.", retryable: false, action: "none" },
  "HR-COMPAT-002": { zh: "这台 Mac 上的 Hermes 缺少部分接口，定时任务、技能等部分功能可能无法使用；聊天不受影响。", en: "The Hermes on this Mac is missing some interfaces, so features such as scheduled tasks or skills may not work. Chat is unaffected.", retryable: false, action: "none" },
  "HR-COMPAT-003": { zh: "这台 Mac 上的 Hermes 版本低于 Hermes GO 已验证的最低版本，部分功能可能异常。请更新 Hermes。", en: "The Hermes on this Mac is older than the oldest version Hermes GO was verified with, so some features may misbehave. Update Hermes.", retryable: false, action: "none" },
  "HR-COMPAT-004": { zh: "无法确认这台 Mac 的归档接口兼容性，请重新连接后查看。", en: "Archive compatibility on this Mac could not be established. Reconnect and check again.", retryable: false, action: "reconnect" },
  "HR-SESS-025": { zh: "归档状态尚未确认，请刷新列表核对后再操作。", en: "The archive state is unconfirmed. Refresh the list before another action.", retryable: false, action: "details" },
  "HR-SESS-033": { zh: "无法保存导入进度，重启后可能再次提示。", en: "Could not save import progress. You may be prompted again after restart.", retryable: false, action: "details" },
  "HR-SESS-032": { zh: "无法确认置顶状态，请刷新列表并检查 Hermes 版本。", en: "Could not confirm pin status. Refresh the list and check your Hermes version.", retryable: false, action: "details" },
  "HR-SESS-029": { zh: "无法确认会话所属的身份，请检查 Mac 上的 Hermes 版本后重新打开会话。", en: "The conversation profile could not be confirmed. Check the Hermes version on your Mac and reopen the conversation.", retryable: false, action: "details" },
  "HR-SESS-026": { zh: "当前无法更改归档状态，请查看详情并刷新列表。", en: "The archive state cannot be changed now. View details and refresh the list.", retryable: false, action: "details" },
  "HR-SESS-027": { zh: "操作结果尚未确认，请刷新列表核对后再操作。", en: "The operation outcome is unconfirmed. Refresh the list before another action.", retryable: false, action: "details" },
  "HR-SESS-028": { zh: "当前无法更改会话，请查看详情并刷新列表。", en: "The session cannot be changed now. View details and refresh the list.", retryable: false, action: "details" },
  "HR-SEARCH-001": { zh: "消息搜索失败，请重试。", en: "Message search failed. Retry.", retryable: true, action: "retry" },
  "HR-MEDIA-004": { zh: "无法打开这张图片，可能已损坏或过大。请换一张再试。", en: "Couldn't open this image — it may be damaged or too large. Try a different one.", retryable: true, action: "retry" },
  "HR-MEDIA-005": { zh: "编辑结果保存失败，请重试；你的修改仍在屏幕上。", en: "Couldn't save the edited image. Retry — your edits are still on screen.", retryable: true, action: "retry" },
  "HR-SESS-014": { zh: "无法读取所选会话的内容，请重试。", en: "Couldn't read the selected conversation. Retry.", retryable: true, action: "retry" },
  "HR-SYNC-001": { zh: "无法同步完整会话内容，请重试。", en: "Couldn't synchronize the complete conversation. Retry.", retryable: true, action: "retry" },
  "HR-SYNC-003": { zh: "Mac 上的 Hermes 返回了错误，请检查 Mac 端。", en: "Hermes on the Mac returned an error. Check the Mac.", retryable: false, action: "open-mac" },
  "HR-SYNC-004": { zh: "无法解析会话内容，请更新 App。", en: "This conversation could not be read. Update the app.", retryable: false, action: "reload" },
  "HR-SYNC-005": { zh: "无法读取折叠内容，请重试。", en: "Couldn't load the folded content. Retry.", retryable: true, action: "retry" },
  "HR-SYNC-006": { zh: "资料已在其他设备更新，请刷新后重新确认修改。", en: "Your profile changed on another device. Refresh and confirm your edit again.", retryable: false, action: "none" },
  "HR-SYNC-007": { zh: "同步记录已失效，请刷新资料后重试。", en: "This sync record is no longer valid. Refresh your profile and try again.", retryable: false, action: "reload" },
  "HR-SYNC-008": { zh: "无法保存名字，请使用 1–40 个字符后重试。", en: "Couldn't save that name. Use 1–40 characters and try again.", retryable: false, action: "none" },
  "HR-SYNC-009": { zh: "无法保存头像，请选择不超过 4 MB 的 PNG、JPEG 或 WebP 图片。", en: "Couldn't save that avatar. Choose a PNG, JPEG or WebP image up to 4 MB.", retryable: false, action: "none" },
  "HR-SYNC-010": { zh: "资料修改仍在等待同步，请联网后重试。", en: "A profile edit is waiting to sync. Connect to the network and try again.", retryable: false, action: "none" },
  "HR-SYNC-011": { zh: "无法保存待同步修改，请检查浏览器存储空间后重试。", en: "Couldn't store the pending edit. Check browser storage and try again.", retryable: true, action: "retry" },
  "HR-SYNC-012": { zh: "模型偏好已在其他设备更新，请选择保留云端值或重新应用本机选择。", en: "Model preferences changed on another device. Keep the cloud value or apply your local choice again.", retryable: false, action: "none" },
  "HR-SYNC-013": { zh: "模型同步记录已失效，请刷新并确认待同步选择。", en: "This model-sync record expired. Refresh and review your pending choices.", retryable: false, action: "none" },
  "HR-SYNC-014": { zh: "无法保存此模型偏好，请检查选择后重试。", en: "Couldn't save this model preference. Check your choice and try again.", retryable: false, action: "none" },
  "HR-SYNC-015": { zh: "模型偏好存储已达上限，本机待同步选择仍保留。", en: "Model preference storage is full. Your pending local choices are retained.", retryable: false, action: "none" },
  "HR-SYNC-016": { zh: "此模型偏好仍在等待同步，请联网后重试。", en: "This model preference is waiting to sync. Connect to the network and try again.", retryable: false, action: "none" },
  "HR-SYNC-017": { zh: "无法保存待同步模型偏好，请检查本机存储后重试。", en: "Couldn't store the pending model preference. Check local storage and try again.", retryable: true, action: "retry" },
  "HR-FILE-001": { zh: "无法读取所选文件，请重新选择。", en: "Couldn't read the selected file. Choose it again.", retryable: true, action: "retry" },
  "HR-FILE-003": { zh: "这个文件不在 Mac 允许访问的目录内，无法下载。请让 Hermes 把它放到允许的目录。", en: "The file sits outside the folder the Mac allows, so it can't be downloaded. Ask Hermes to place it inside that folder.", retryable: false, action: "none" },
  "HR-FILE-004": { zh: "文件超过传输上限，无法下载。请让 Hermes 压缩或拆分后再发。", en: "The file exceeds the transfer limit. Ask Hermes to compress or split it.", retryable: false, action: "none" },
  "HR-FILE-005": { zh: "这个文件在 Mac 上已不存在，请让 Hermes 重新生成。", en: "The file is no longer on the Mac. Ask Hermes to produce it again.", retryable: false, action: "none" },
  "HR-FILE-006": { zh: "文件下载失败，请重试。", en: "The download failed. Retry.", retryable: true, action: "retry" },
  // Other codes the Gateway emits (account/model.ts accountErrors), copied from the registry.
  "HR-AUTH-002": { zh: "无法验证 Google 登录，请重新登录。", en: "Couldn't verify the Google sign-in. Sign in again.", retryable: false, action: "sign-in" },
  "HR-AUTH-006": { zh: "为确认是你本人，请重新验证当前账号的登录方式。", en: "Verify your sign-in identity again to confirm it's you.", retryable: false, action: "sign-in" },
  "HR-ACCOUNT-005": { zh: "此重试标识已用于另一项请求，请重新发起操作。", en: "That retry key was already used for a different account request.", retryable: false, action: "none" },
  "HR-ACCOUNT-007": { zh: "此操作只能在当前登录的 Hermes Go Desktop 上完成。", en: "This operation is available only from Hermes Go Desktop.", retryable: false, action: "none" },
  "HR-ACCOUNT-008": { zh: "此登录方式已属于另一个 Hermes GO 账号。", en: "That sign-in identity already belongs to another Hermes GO account.", retryable: false, action: "none" },
  "HR-ACCOUNT-009": { zh: "此 Relay 尚未启用登录方式管理。", en: "Identity management isn't enabled on this Gateway yet.", retryable: false, action: "none" },
  "HR-ACCOUNT-011": { zh: "此账号必须至少保留一种登录方式，请先绑定其他登录方式。", en: "Keep at least one sign-in identity on this account. Link another sign-in method first.", retryable: false, action: "none" },
  "HR-BIND-002": { zh: "这个账号已经连接另一台 Mac；确认替换前，原连接会继续工作。", en: "This account is already connected to another Mac. The existing connection will keep working until replacement is confirmed.", retryable: false, action: "none" },
  "HR-BIND-003": { zh: "Desktop 绑定确认已失效，请重新开始。", en: "The Desktop binding confirmation expired. Start again.", retryable: true, action: "retry" },
  "HR-BIND-005": { zh: "Desktop Connector 身份验证失败，请在 Mac 上检查账号与设备。", en: "Desktop Connector authentication failed. Check Account & Devices on the Mac.", retryable: true, action: "retry" },
  "HR-BIND-006": { zh: "这台 Mac 已不再绑定当前账号，请重新绑定或使用现有 Mac。", en: "This Mac is no longer bound to the account. Bind it again or use the current Mac.", retryable: false, action: "none" },
  "HR-BIND-007": { zh: "未能更换 Mac，原来的连接仍在工作。", en: "Couldn't replace the Mac. The original connection is still working.", retryable: true, action: "retry" },
  "HR-BIND-010": { zh: "此账号已达到三台自有 Mac 的上限，请先移除一台。", en: "This account already owns the maximum of three Macs. Remove one before adding another.", retryable: false, action: "none" },
  "HR-SHARE-001": { zh: "此 Relay 尚未启用设备共享。", en: "Device sharing isn't enabled on this Gateway yet.", retryable: false, action: "none" },
  "HR-SHARE-002": { zh: "此 Mac 已共享给五个账号，请先撤销一个共享。", en: "This Mac is already shared with five accounts. Revoke one share first.", retryable: false, action: "none" },
  "HR-SHARE-003": { zh: "你的账号已接受十台共享 Mac，请先退出一台。", en: "Your account already has ten shared Macs. Leave one first.", retryable: false, action: "none" },
  "HR-SHARE-004": { zh: "此共享邀请无效、已过期或已被取消，请让设备所有者重新邀请。", en: "This invitation is invalid, expired, or cancelled. Ask the device owner to invite you again.", retryable: false, action: "none" },
  "HR-SHARE-005": { zh: "请使用收到邀请的已验证邮箱登录此账号。", en: "Sign in with the verified email address that received the invitation.", retryable: false, action: "none" },
  "HR-SHARE-006": { zh: "请先确认被邀请者可访问这台 Hermes 暴露的会话、文件和配置。", en: "Confirm that the invited account may access sessions, files, and configuration exposed by this Hermes.", retryable: false, action: "none" },
  "HR-SHARE-007": { zh: "此邀请或共享已存在，或目标账号不符合共享条件。", en: "This invitation or share already exists, or the target account isn't eligible.", retryable: false, action: "none" },
  "HR-SHARE-008": { zh: "邀请邮件发送失败；邀请已安全保留，请稍后使用相同邮箱重试。", en: "The invitation email wasn't sent; the invitation was safely retained. Retry with the same email shortly.", retryable: true, action: "retry" },
  "HR-UNKNOWN-001": { zh: "出现未知错误，请复制诊断信息协助定位。", en: "An unknown error occurred. Copy diagnostics to help investigate.", retryable: true, action: "details" },
  // REST route (403) or WebSocket method (RPC 4403) not open to browsers.
  "HR-WEB-001": { zh: "网页版不支持此功能，请使用 Android 应用。", en: "This feature isn't available in the Hermes GO web app. Use the Android app instead.", retryable: false, action: "none" },
  // Web-only conditions (registered 2026-09-21).
  "HR-WEB-002": { zh: "当前浏览器不支持实时连接，请升级 Safari 或更换浏览器。", en: "This browser doesn't support live connections. Update Safari or use another browser.", retryable: false, action: "none" },
  "HR-WEB-003": { zh: "无法连接 Hermes GO 服务器，请稍后重试。", en: "Couldn't reach the Hermes GO server. Try again shortly.", retryable: true, action: "retry" },
  "HR-WEB-004": { zh: "服务器暂时不可用，请稍后重试。", en: "The server is temporarily unavailable. Try again shortly.", retryable: true, action: "retry" },
  "HR-WEB-005": { zh: "服务器返回了无法处理的响应，请刷新页面后重试。", en: "The server sent a response this page can't handle. Reload and try again.", retryable: false, action: "reload" },
  "HR-WEB-006": { zh: "附件不符合要求：每条消息最多 9 个，图片不超过 6 MB、文件不超过 50 MB，且不能是空文件或可执行文件。", en: "This attachment isn't allowed: up to 9 per message, images up to 6 MB, files up to 50 MB, and no empty or executable files.", retryable: false, action: "none" },
  "HR-FILE-008": { zh: "文件超过 50 MB 上传上限，请选择较小的文件。", en: "The file exceeds the 50 MB upload limit. Choose a smaller file.", retryable: false, action: "none" },
  "HR-FILE-009": { zh: "这台 Mac 正在接收另一个大文件，请稍后重试。", en: "This Mac is receiving another large file. Retry shortly.", retryable: true, action: "retry" },
  "HR-WEB-007": { zh: "无法复制到剪贴板，请长按文字手动选择复制。", en: "Couldn't copy to the clipboard. Press and hold the text to select and copy it.", retryable: false, action: "none" },
  "HR-CHART-001": { zh: "图表暂时无法显示，请重试或查看原始表格。", en: "The chart couldn't be displayed. Retry or view the original table.", retryable: true, action: "retry" },
  "HR-CHART-002": { zh: "无法读取或保存图表设置，请重试；原始表格仍可查看。", en: "Couldn't read or save chart settings. Retry; the original table remains available.", retryable: true, action: "retry" },
  "HR-CHART-003": { zh: "所需范围超出原表，请准备重新取数提问并检查后发送。", en: "The requested range exceeds the table. Prepare a new-data question, review it, then send.", retryable: false, action: "composer" },
  "HR-WEB-008": { zh: "无法生成表格图片，请重试或改用复制表格。", en: "Couldn't create the table image. Retry, or copy the table instead.", retryable: true, action: "retry" },
  "HR-PERM-002": { zh: "通知权限未开启，后台任务可能无法及时提醒。", en: "Notifications are disabled, so background alerts may be delayed.", retryable: true, action: "retry" },
  "HR-PERM-006": { zh: "无法使用麦克风，请检查浏览器权限或改用键盘。", en: "Can't use the microphone. Check browser permissions or use the keyboard.", retryable: true, action: "retry" },
  "HR-VOICE-001": { zh: "语音识别暂不可用，请稍后重试或改用键盘。", en: "Voice recognition is unavailable. Retry later or use the keyboard.", retryable: true, action: "retry" },
  "HR-VOICE-002": { zh: "语音识别失败，请重试或改用键盘。", en: "Voice recognition failed. Retry or use the keyboard.", retryable: true, action: "retry" },
  "HR-VOICE-003": { zh: "语音连接中断，请检查网络后重试或改用键盘。", en: "The voice connection was interrupted. Check your network and retry, or use the keyboard.", retryable: true, action: "retry" },
  "HR-VOICE-004": { zh: "等待识别结果超时，请重试或改用键盘。", en: "The final recognition result timed out. Retry or use the keyboard.", retryable: true, action: "retry" },
  "HR-VOICE-005": { zh: "没有识别到文字，请重试或改用键盘。", en: "No speech was recognized. Retry or use the keyboard.", retryable: true, action: "retry" },
  "HR-VOICE-006": { zh: "无法完整保存录音，请检查设备存储。已保存的片段仍可转文字。", en: "The recording could not be saved completely. Check device storage. Saved audio can still be transcribed.", retryable: true, action: "retry" },
  "HR-WEB-009": { zh: "无法读取这台 Mac 的默认模型，请重试。", en: "Couldn't read this Mac's default model. Retry.", retryable: true, action: "retry" },
  // Account profile (HG-181): the name and avatar the Web account page saves.
  "HR-WEB-010": { zh: "无法保存名字，请使用 1–40 个字符后重试。", en: "Couldn't save that name. Use 1-40 characters and try again.", retryable: true, action: "retry" },
  "HR-WEB-011": { zh: "头像不符合要求：请选择 PNG、JPEG 或 WebP 图片，且不超过 4 MB。", en: "That avatar isn't allowed: choose a PNG, JPEG or WebP image of at most 4 MB.", retryable: false, action: "none" },
  "HR-WEB-012": { zh: "消息通知设置未完成，请检查网络后重试。", en: "Notification setup did not complete. Check your connection and retry.", retryable: true, action: "retry" },
  "HR-WEB-013": { zh: "网页启动超时，请检查网络后重试。", en: "The web app took too long to start. Check your connection and retry.", retryable: true, action: "reload" },
} satisfies Record<string, CatalogEntry>;

export type ErrorCode = keyof typeof CATALOG;

export function isKnownCode(code: unknown): code is ErrorCode {
  return typeof code === "string" && Object.prototype.hasOwnProperty.call(CATALOG, code);
}
