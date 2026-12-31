# Hermes Remote error handling standard

This document is the source of truth for errors produced by Hermes Remote. It applies to every
human or coding agent contributing to Android, Gateway, Connector, protocol, deployment, and update
tooling. It does not require changes to Hermes itself.

## Product contract

Every failure visible to a user must present all of the following:

1. A stable error code in the form `HR-<AREA>-<NNN>`.
2. A short explanation in the language selected inside the app (Chinese is the default).
3. A recovery action when recovery is possible.
4. Optional technical details that can be expanded or copied for diagnosis.

The primary UI must never expose only a raw exception such as `client closing`, `timeout`, a JSON
payload, an HTTP response body, or a stack trace. Server-provided text may be included in technical
details after redaction, but it does not replace the localized explanation.

Example:

```text
无法恢复连接
Relay 已连接，但没有按时完成会话握手。
错误码：HR-CONN-003

[重试] [查看详情] [复制诊断]
```

English mode uses the same code:

```text
Couldn't restore the connection
The Relay connected, but the session handshake did not finish in time.
Error code: HR-CONN-003
```

## Code format and ownership

Codes use `HR-<AREA>-<NNN>`, where the numeric suffix is a zero-padded, monotonically allocated
number within the area. Once a code has shipped, its meaning is immutable and the code must never be
reassigned.

| Area | Ownership | Typical failures |
|---|---|---|
| `CONN` | Transport and WebSocket lifecycle | offline, handshake, reconnect, socket closed |
| `AUTH` | Authentication and authorization | invalid App Token, expired session, forbidden |
| `ACCOUNT` | Hermes GO account lifecycle | disabled account, account service unavailable |
| `BIND` | Account-to-installation/Connector binding | no Desktop, conflict, revoke, replacement |
| `MIGRATE` | Legacy-to-account Connector migration | preflight, duplicate process, rollback |
| `RPC` | Gateway RPC | remote error, readiness timeout, response timeout |
| `SESS` | Session/process lifecycle | stale live handle, resume failure, session missing |
| `CLARIFY` | The agent's structured questions | answer landed on an expired request |
| `APPROVAL` | The agent's permission requests | answer landed on a timed-out request, request lost with the process |
| `SYNC` | State and history reconciliation | incomplete history, conflicting terminal state |
| `MEDIA` | Images and media | decode, preview, upload/download, size limit |
| `FILE` | General attachments and artifacts | unsupported file, save/open failure |
| `PERM` | Android or service permissions | camera, notifications, storage access |
| `NOTIF` | Notification delivery and actions | channel disabled, action/reply failure |
| `UPDATE` | APK update and installation | manifest, download, hash, certificate, installer |
| `DESKUPDATE` | Desktop app and managed-release update checking | index fetch, download, verification, replacement |
| `TEST` | Build/test tooling | JVM test worker exceeded its wall-clock safety limit |
| `RELEASE` | Server release packaging and candidate gates | build prerequisites, image identity, isolated smoke |
| `OPS` | Cloud host installation and diagnostics | preflight, artifact integrity, bootstrap, status, doctor |
| `CONFIG` | Local or deployment configuration | invalid URL, missing field, incompatible setting |
| `STORE` | Local persistence | DataStore/database/cache failure |
| `SEARCH` | Session and message search | gateway search request failed, search backend unavailable |
| `FEEDBACK` | In-app feedback reporting to MissionGo | not configured, submission failed, token rejected, rate limited |
| `CRON` | Scheduled jobs | run delivered nowhere, schedule/trigger failure |
| `MSG` | Messaging channels (DingTalk, Slack, …) | list/save failure, profile conflict, platform not connected, gateway restart |
| `LINK` | Links the app opens out of its own content | no app can open the link, non-web scheme refused |
| `COMPAT` | The Mac's upstream Hermes against the REST contract this app depends on | required route missing, optional route missing, Hermes older than verified |
| `WEB` | The browser Web app (`/app/`) and the Gateway surfaces only it uses | route withheld from browsers, unsupported browser, Web shell/update failure |
| `SITE` | Public Hermes GO website and its download invitation gate | invitation, website session, release discovery |
| `UNKNOWN` | Truly unmapped failures | last-resort boundary only; must be investigated |
| `VOICE` | Speech transcription | service unavailable, recognition failure |

## Canonical structured error

Components should map their native exceptions into one shared conceptual shape at the boundary:

```text
code             stable HR-* identifier
summaryKey       localized, user-facing summary key
detailKey        localized, user-facing explanation key
retryable        whether Retry should be offered
recoveryAction   retry / reconnect / settings / details / none
technicalCause   sanitized developer detail; never primary UI
stage            operation stage such as ws_ticket, gateway_ready, history_sync
correlationId    optional request/run identifier safe to share
occurredAt       timestamp
```

Android should use a central typed error model rather than passing arbitrary strings through
ViewModels. Gateway/Connector/protocol responses should use a structured error envelope carrying at
least `code`, `message`, and `retryable`; additional technical detail must remain optional and
backward compatible.

HG-248 connects the Android health/recheck boundary to the existing account codes
`HR-AUTH-003/004/005/007`, `HR-ACCOUNT-001/002`, and `HR-BIND-001/009/011`, as well as the existing
connection family. Definitive server codes outrank public-origin diagnostics and Android network
capability hints. Manual check results use the typed AppError model and registered bilingual copy;
a failed bounded check uses existing HR-CONN-009/003/002 as appropriate. No code meaning or wire
field changes. Gateway, Connector, Desktop and Web retain their existing consumers unchanged.

## Presentation rules

- Inline banners and dialogs show the localized summary, short explanation, and code.
- Tight inline surfaces (a message bubble's status line, a badge) may show the **compact form**:
  the code without its `HR-` prefix (`SESS-007`), rendered in the neutral text colour after the
  localized action copy. The compact form is display-only; the full code stays the identity in
  toasts, pages, diagnostics, notifications and this registry (`AppErrorCode.compact`).
- A non-retryable failure must not carry a retry affordance. `retryable = false` means the tap is
  withheld, not merely discouraged: the bubble shows no "点按重试" copy, takes no click, and the
  ViewModel refuses to re-dispatch it. An offer that cannot work is worse than none, because the
  user keeps paying for it (HG-29: five taps, five identical 4001/4007 pairs).
- Recoverable connection transitions use neutral progress states such as “正在重新连接…” rather
  than an error until retry policy is exhausted.
- A recovered connection briefly shows success and then dismisses itself.
- Persistent failures remain visible and offer the appropriate action.
- Failure notifications use the app-selected language, include the code, and deep-link to the
  affected screen. Notification channel names and action labels are localized as well.
- Debug/technical mode may show more detail, but product mode still exposes the error code and a
  copy-diagnostics action.
- Accessibility descriptions must communicate the same state and recovery action.

## Diagnostics and security

Copyable diagnostics may include the code, app version, component, stage, timestamp, connection
state, socket generation, retry count, safe HTTP/RPC status, session/profile identifiers when
appropriately shortened, and correlation ID.

They must redact App Tokens, connector tokens, passwords, cookies, authorization headers, private
keys, signed URLs/query parameters, message bodies, local file contents, and other personal or secret
data. Never log a secret merely because the error path is exceptional.

## Registry

Add a row before introducing a code. Keep the explanation stable after release; clarification may be
expanded without changing the underlying meaning.

For HG-151, a Connector that cannot complete a local Hermes HTTP request before response streaming
returns HTTP 502 with the `HR-CONN-006` structured error envelope and the tunnel request UUID as
`correlationId`. Android history also recognizes the exact legacy `{"error":"hermes_unreachable"}`
502 body from older Connectors. An actual Hermes HTTP 5xx remains `HR-SYNC-003` for history.
Connector `http.local_failure` and Gateway `http.tunnel` logs use the same `requestId`; Connector
logs only a route category, phase, elapsed time, and allowlisted transport error type/cause code.

| Code | Condition | Default Chinese explanation | Default English explanation | Retryable |
|---|---|---|---|---|
| `HR-HERMESUPDATE-001` | Official release or running-version check failed or returned an unknown shape; no current-version verdict is issued | 无法核实 Hermes 更新信息，请重新检查。 | Hermes update information could not be verified. Check again. | Yes |
| `HR-HERMESUPDATE-002` | Upgrade preflight refuses dirty source, active work, unknown ownership/layout, a concurrent operation, changed target or an unverified updater adapter | 暂时无法安全升级 Hermes，请查看升级条件后重新检查。 | Hermes cannot be upgraded safely yet. Review the upgrade conditions and check again. | No |
| `HR-HERMESUPDATE-003` | An interrupted or failed maintenance operation requires recovery; automatic mutation stays paused and the private backup/journal is retained | Hermes 升级未完成，需要恢复上次操作。请查看详情。 | Hermes upgrade did not finish. Recover the previous operation and review the details. | No |
| `HR-HERMESUPDATE-004` | Official stable upgrade execution failed, or installed version/commit does not match the selected target. Same-session retry names the failed stage and reuses only verified successful stages; changed/missing evidence reruns the affected stages | Hermes 升级未完成，请查看执行输出后重试。 | Hermes upgrade did not complete. Review the output and retry. | Yes |
| `HR-HERMESUPDATE-005` | Post-upgrade GO diagnostics report a failure or degraded check; not a confirmed compatibility diagnosis | 升级已完成，但运行检测未通过，请查看检测结果。 | Upgrade completed, but runtime checks did not pass. Review the results. | Yes |
| `HR-TEST-001` | JVM unit-test worker exceeds its wall-clock safety limit; independent watchdog forcibly stops only that worker | 测试进程超时，已强制终止。修复卡住的测试后重试。 | Test worker timed out and was forcibly stopped. Fix the hanging test, then retry. | No (fix test first) |
| `HR-CONN-001` | Device has no usable network **and the gateway probe also failed** (a capability read alone never decides — see docs/DESIGN.md). Failing link: **the phone's own network** | 手机当前没有可用网络，请检查 Wi-Fi 或移动网络，恢复后会自动重连。 | Your phone has no network. Check Wi-Fi or mobile data; the app reconnects once it's back. | Yes |
| `HR-CONN-002` | WebSocket connection failed and the bounded diagnosis reached no stronger verdict, so **no single failing link can be named**. The copy says so rather than blaming the network or the server | 连不上服务，自动检测也没能确定原因，请重试。 | Couldn't reach the service, and automatic checks couldn't find the cause. Retry. | Yes |
| `HR-CONN-003` | `gateway.ready` handshake timed out — the Relay accepted the socket but the session handshake did not finish. Failing link: the **Relay↔Mac handshake**, not the phone's connection | Relay 已连上，但会话握手超时，请重试。 | The Relay connected, but the session handshake timed out. Retry. | Yes |
| `HR-CONN-004` | Connection was interrupted during an operation; the foreground owner reconnects on its own, so this is presented as a progress state carrying a code, not as a failure | 连接中断，正在恢复会话。 | The connection was interrupted. Restoring the conversation. | Yes |
| `HR-CONN-005` | Relay is reachable but the Mac Connector is offline. Failing link: **the Mac**. The phone and the Relay are fine, and the copy says both so the owner knows where to look | 手机能连上服务，但你电脑上的 Hermes Go 没有连接，请在电脑上打开它。 | The phone reached the service, but Hermes Go isn't connected on your computer. Open it there. | Yes |
| `HR-CONN-006` | The selected account device is online or known, but the Hermes service it reports is unreachable. Failing link: **Hermes on that Mac**, not the transport | 已连上这台 Mac，但上面的 Hermes 没有响应，请在 Mac 上检查 Hermes。 | Reached the Mac, but Hermes on it isn't responding. Check Hermes on the Mac. | Yes |
| `HR-CONN-007` | The transport keeps being accepted and dropped, so the operation died with whichever connection carried it and retrying now lands on the next one. Only claimed once the client has counted three connections in a row that closed without answering anything (`HermesGatewayClient.consecutiveDroppedConnections`); a single drop stays `HR-CONN-004`. HG-65: 197 closes in 24 minutes, every one of them after a successful handshake, while nine `session.create` calls went unanswered and the user saw only a transport code | 连接反复中断，这次操作没能完成，请稍后重试或检查 Mac 端。 | The connection keeps dropping, so this didn't go through. Try again later or check the Mac. | Yes |
| `HR-CONN-008` | Repeated status probes fail at hostname resolution, with no contradictory successful probe. Failing link: **the phone's network cannot resolve the service address** | 手机解析不了服务地址，请切换 Wi-Fi 或移动网络后重试。 | Your phone can't resolve the service address. Switch Wi-Fi or mobile data and retry. | Yes |
| `HR-CONN-009` | Repeated status probes cannot establish a connection or time out, with no stronger diagnosis. **Neither the phone's network nor the service can be named on this evidence alone**, so the copy names neither | 暂时连不上服务，请切换 Wi-Fi 或移动网络后重试。 | Couldn't reach the service. Switch Wi-Fi or mobile data and retry. | Yes |
| `HR-CONN-010` | Public service entry responds, but the Relay's own health or status route repeatedly fails. Failing link: **the Relay**. The address and the phone's network are fine | 服务地址能访问，但 Relay 没有正常响应，请稍后重试。 | The service address responds, but the Relay isn't responding properly. Try again later. | Yes |
| `HR-CONN-012` | Secure handshake failed on a device read or consistently during startup/health checks without contradictory public responses. No attribution to a network or server. | 无法建立安全连接，请切换 Wi-Fi 或移动网络后重试。 | Couldn't establish a secure connection. Switch Wi-Fi or mobile data and retry. | Yes |
| `HR-CONN-011` | Repeated connection or health checks disagree, so **a single failing link cannot be determined**; the copy deliberately names no side (HG-139) | 连接时好时坏，暂时无法判断是哪一端的问题。应用已自动重试，请稍后再试。 | The connection keeps changing, so the app can't tell which side is at fault yet. It retried automatically; try again later. | Yes |
| `HR-COMPAT-001` | The Connector's contract check (`docs/HERMES_CONTRACT.md` §2, "Connector contract check") found a **required** route — status, the session list, or a conversation's history — missing from the Mac's Hermes `openapi.json`. Hermes GO no longer pins Hermes, so this is the owner's `hermes update` having moved an upstream route the app cannot work without. Reported only on a readable schema: an unreachable or unreadable one is `unknown` and shows nothing. The Connector keeps relaying; the phone lights the health strip and names the missing features in its sheet. Diagnostics carry `METHOD path` per missing route, the Hermes version and the minimum — no upstream text | 这台 Mac 上的 Hermes 与 Hermes GO 不兼容，会话或历史记录可能无法打开。请更新 Hermes GO，或把 Hermes 恢复到兼容版本。 | The Hermes on this Mac isn't compatible with Hermes GO, so conversations or history may not open. Update Hermes GO, or return Hermes to a compatible version. | No (update Hermes GO or Hermes) |
| `HR-COMPAT-002` | The contract check found only **optional** routes missing (scheduled tasks, skills, messaging channels, models, search, …): chat still works, the named features may fail. Same detection and reporting as `HR-COMPAT-001`; the sheet lists the affected features | 这台 Mac 上的 Hermes 缺少部分接口，定时任务、技能等部分功能可能无法使用；聊天不受影响。 | The Hermes on this Mac is missing some interfaces, so features such as scheduled tasks or skills may not work. Chat is unaffected. | No (update Hermes GO or Hermes) |
| `HR-COMPAT-003` | Every route the app calls is present, but `/api/status` reports a Hermes older than `MINIMUM_HERMES_VERSION` (`connector/src/hermes-contract.ts`, the version the contract was verified on). Not known to be broken — only unverified — so it degrades rather than blocks. A version the check cannot parse never raises this | 这台 Mac 上的 Hermes 版本低于 Hermes GO 已验证的最低版本，部分功能可能异常。请更新 Hermes。 | The Hermes on this Mac is older than the oldest version Hermes GO was verified with, so some features may misbehave. Update Hermes. | No (update Hermes) |
| `HR-COMPAT-004` | Archive backend mode is unknown or its acknowledgement/feature contract cannot safely be selected; do not guess a writer or bypass authority | 无法确认这台 Mac 的归档接口兼容性，请重新连接后查看。 | Archive compatibility on this Mac could not be established. Reconnect and check again. | No (reconnect/check compatibility) |
| `HR-AUTH-001` | App Token rejected | App Token 无效或已失效，请重新配置。 | The App Token is invalid or expired. Configure it again. | No |
| `HR-AUTH-002` | Google identity proof is invalid, expired, for the wrong audience/issuer, or fails nonce verification | 无法验证 Google 登录，请重新登录。 | Couldn't verify the Google sign-in. Sign in again. | No (interactive sign-in) |
| `HR-AUTH-003` | Hermes GO account session expired and cannot be refreshed | 登录已过期，请重新登录。 | Your session expired. Sign in again. | No (interactive sign-in) |
| `HR-AUTH-004` | Hermes GO account session or refresh family was revoked | 这台设备的登录已被撤销，请重新登录。 | This device's session was revoked. Sign in again. | No (interactive sign-in) |
| `HR-AUTH-005` | A rotated refresh credential was reused; its token family was revoked | 检测到登录凭据重复使用，为保护账号已退出这台设备。 | Reuse of a sign-in credential was detected, so this device was signed out for safety. | No (interactive sign-in) |
| `HR-AUTH-006` | A destructive account/binding operation requires recent reauthentication of an identity already linked to the current account | 为确认是你本人，请重新验证当前账号的登录方式。 | Verify your sign-in identity again to confirm it's you. | No (interactive reauthentication) |
| `HR-AUTH-007` | Google proof exchange or session refresh exceeded the per-source request limit | 登录请求过于频繁，请稍候再试。 | Too many sign-in requests. Wait a moment and try again. | Yes |
| `HR-AUTH-008` | Desktop system-browser sign-in was cancelled, timed out, could not open, or returned to an invalid/unowned callback | Google 登录未完成，请重新尝试。 | Google sign-in did not finish. Try again. | Yes (interactive sign-in) |
| `HR-AUTH-009` | Email OTP is malformed, mismatched, expired, consumed, delivery-invalidated, or has exhausted its attempts | 邮箱验证码无效或已过期，请重新获取验证码。 | The email code is invalid or expired. Request a new code. | No (request a new code) |
| `HR-AUTH-010` | Transactional provider did not accept the email OTP message; the challenge was invalidated | 登录邮件发送失败，请稍后重试。 | The sign-in email couldn't be sent. Try again shortly. | Yes |
| `HR-AUTH-011` | Email OTP endpoints are disabled by their independent Gateway feature flag | 此 Relay 尚未启用邮箱登录，请使用其他可用登录方式或原有连接方式。 | Email sign-in isn't enabled on this Gateway yet. Use another available method or the legacy connection. | No (choose another sign-in method) |
| `HR-AUTH-012` | A Web mutation has a missing/foreign Origin, cross-site Fetch Metadata, malformed/duplicate cookie, or missing/mismatched CSRF token | 无法验证此浏览器请求，请重新加载账号页面后重试。 | This browser request couldn't be verified. Reload the account page and try again. | No (reload/sign in) |
| `HR-AUTH-013` | The Google Identity Services browser library is unavailable or did not initialize | Google 登录暂不可用，请使用邮箱或刷新页面重试。 | Google sign-in is unavailable. Use email or reload the page. | Yes (reload or use email) |
| `HR-ACCOUNT-001` | Hermes GO account is disabled | 此 Hermes GO 账号当前不可用，请联系支持。 | This Hermes GO account is currently unavailable. Contact support. | No |
| `HR-ACCOUNT-002` | Hermes GO account service or transactional store is temporarily unavailable | 账号服务暂时不可用，请稍后重试。 | The account service is temporarily unavailable. Try again shortly. | Yes |
| `HR-ACCOUNT-003` | Account-mode endpoints are disabled by the Gateway feature flag | 此 Relay 尚未启用账号登录，可继续使用原有连接方式。 | Account sign-in is not enabled on this Gateway yet. Continue with the legacy connection. | No (continue legacy) |
| `HR-ACCOUNT-004` | Account-mode request path, method, content type, or bounded JSON input is invalid | 账号请求格式无效，请更新客户端或重试。 | The account request is invalid. Update the client or try again. | No |
| `HR-ACCOUNT-005` | An account-scoped idempotency key was reused for a different operation input | 此重试标识已用于另一项请求，请重新发起操作。 | That retry key was already used for a different account request. | No (start a new operation) |
| `HR-ACCOUNT-006` | An account-owned installation/binding target is absent or belongs to another account | 找不到这个账号下的目标设备。 | The requested account resource was not found. | No |
| `HR-ACCOUNT-007` | A phone attempted a Desktop-only management operation, or the Desktop identity did not match the authenticated installation | 此操作只能在当前登录的 Hermes Go Desktop 上完成。 | This operation is available only from Hermes Go Desktop. | No |
| `HR-ACCOUNT-008` | A freshly verified Google/email identity is already attached to another internal account | 此登录方式已属于另一个 Hermes GO 账号。 | That sign-in identity already belongs to another Hermes GO account. | No |
| `HR-ACCOUNT-009` | Identity-management endpoints or the Web account shell are disabled by their independent rollout flag | 此 Relay 尚未启用登录方式管理。 | Identity management isn't enabled on this Gateway yet. | No |
| `HR-ACCOUNT-010` | Secure Web account-session endpoints are disabled by their independent rollout flag | 此 Relay 尚未启用安全网页账号会话。 | Secure Web account sessions aren't enabled on this Gateway yet. | No |
| `HR-ACCOUNT-011` | Identity removal would leave the account without any usable sign-in identity | 此账号必须至少保留一种登录方式，请先绑定其他登录方式。 | Keep at least one sign-in identity on this account. Link another sign-in method first. | No (link another identity) |
| `HR-ACCOUNT-012` | A verified identity or retained session belongs to an account already in permanent-deletion state | 此 Hermes GO 账号正在永久删除，已无法再次登录。 | This Hermes GO account is being permanently deleted and can no longer sign in. | No |
| `HR-WEB-001` | A browser (Web app) session asked the Gateway for a device route outside the browser allowlist (`gateway/src/account/web-device-access.ts`), or sent a JSON-RPC method outside the browser tunnel's method allowlist (`gateway/src/account/web-rpc-filter.ts`), or used an admitted route or method in a shape it does not admit (Web batch 4: an extra body key, a query other than `profile`, a `slash.exec` other than `/model … --session`, a `config.*` key other than the session's `reasoning`): configuration, secrets, scheduled tasks, skills, messaging, slash commands, Gateway restart and every other administration route stay with the Android and Desktop apps. REST answers HTTP 403; the WebSocket answers the request id in-band with JSON-RPC error `4403` and `data.code = "HR-WEB-001"`. Nothing reaches the Mac in either case | 网页版不支持此功能，请使用 Android 应用。 | This feature isn't available in the Hermes GO web app. Use the Android app instead. | No |
| `HR-WEB-002` | The browser has no `WebSocket` implementation, so the Web app cannot hold a live Hermes connection | 当前浏览器不支持实时连接，请升级 Safari 或更换浏览器。 | This browser doesn't support live connections. Update Safari or use another browser. | No |
| `HR-WEB-003` | A Web app request got no HTTP response at all while the browser reports it is online (offline uses `HR-CONN-001`) | 无法连接 Hermes GO 服务器，请稍后重试。 | Couldn't reach the Hermes GO server. Try again shortly. | Yes |
| `HR-WEB-004` | The Gateway answered the Web app with 5xx or 429 without a structured error code, outside the account, history and download flows that have their own codes | 服务器暂时不可用，请稍后重试。 | The server is temporarily unavailable. Try again shortly. | Yes |
| `HR-WEB-005` | The Web app got an unexpected status without an error code (for example a bare 404) or an unparseable 2xx body, outside history (which uses `HR-SYNC-004`) | 服务器返回了无法处理的响应，请刷新页面后重试。 | The server sent a response this page can't handle. Reload and try again. | No (reload) |
| `HR-WEB-006` | The Web app refused a selected attachment before upload: more than 9 in one message, images larger than 6 MB after downscaling or ordinary files larger than 50 MB, empty, or an executable type. The rejected names and reasons go to diagnostics; nothing is uploaded | 附件不符合要求：每条消息最多 9 个，图片不超过 6 MB、文件不超过 50 MB，且不能是空文件或可执行文件。 | This attachment isn't allowed: up to 9 per message, images up to 6 MB, files up to 50 MB, and no empty or executable files. | No |
| `HR-WEB-007` | The Web app could not write to the clipboard for a copy action (reply, code block, table): the browser refused both the async Clipboard API and the `execCommand("copy")` fallback. The refusal reason goes to diagnostics; the text stays selectable in place | 无法复制到剪贴板，请长按文字手动选择复制。 | Couldn't copy to the clipboard. Press and hold the text to select and copy it. | No (select the text by hand) |
| `HR-WEB-008` | The Web app could not turn a Markdown table into a PNG ("保存为图片" on a table card): the canvas could not be created or encoded, or the table would exceed the 12,000 px image budget. The cause goes to diagnostics; the table stays on screen and can still be copied as cells | 无法生成表格图片，请重试或改用复制表格。 | Couldn't create the table image. Retry, or copy the table instead. | Yes |
| `HR-WEB-009` | The selected Mac's profile default model could not be read or validated. The Web app hides the default label and restore action; no upstream response or credential is exposed in diagnostics | 无法读取这台 Mac 的默认模型，请重试。 | Couldn't read this Mac's default model. Retry. | Yes |
| `HR-WEB-010` | The Web account page's display name was rejected (empty, over 40 characters, or containing control characters) or the Gateway could not save it. The rejected value is never echoed into diagnostics | 无法保存名字，请使用 1–40 个字符后重试。 | Couldn't save that name. Use 1-40 characters and try again. | Yes |
| `HR-WEB-011` | The Web account page's avatar upload was refused: a content type other than PNG/JPEG/WebP, more than 4 MB, an empty body, or bytes that do not match the declared image type. Nothing is stored | 头像不符合要求：请选择 PNG、JPEG 或 WebP 图片，且不超过 4 MB。 | That avatar isn't allowed: choose a PNG, JPEG or WebP image of at most 4 MB. | No |
| `HR-WEB-012` | Web Push state/subscribe/unsubscribe could not complete | 消息通知设置未完成，请检查网络后重试。 | Notification setup did not complete. Check your connection and retry. | Yes (retry or turn off; details redacted) |
| `HR-WEB-013` | The Web app's initial script or target first screen did not become usable within 15 seconds. The cold-start gate offers a document reload to release hung requests, including a shared auth refresh; late results cannot dismiss the failure. No cause is inferred from the deadline alone | 网页启动超时，请检查网络后重试。 | The web app took too long to start. Check your connection and retry. | Yes (reload) |
| `HR-BIND-001` | Account has no active Desktop Connector binding | 这个账号还没有连接 Desktop，请先在 Mac 上打开 Hermes Go Desktop。 | This account has no Desktop connection yet. Open Hermes Go Desktop on the Mac. | Yes |
| `HR-BIND-002` | Account already has another active Desktop Connector binding | 这个账号已经连接另一台 Mac；确认替换前，原连接会继续工作。 | This account is already connected to another Mac. The existing connection will keep working until replacement is confirmed. | No (verify and replace) |
| `HR-BIND-003` | First-binding or replacement request expired, or a single-use confirmation was consumed | Desktop 绑定确认已失效，请重新开始。 | The Desktop binding confirmation expired. Start again. | Yes (restart binding/replacement) |
| `HR-BIND-004` | This phone installation was revoked | 这台手机的访问已被移除，请重新登录。 | Access for this phone was removed. Sign in again. | No (interactive sign-in) |
| `HR-BIND-005` | Connector challenge proof, key generation, or active binding validation failed | Desktop Connector 身份验证失败，请在 Mac 上检查账号与设备。 | Desktop Connector authentication failed. Check Account & Devices on the Mac. | Yes |
| `HR-BIND-006` | This Desktop Connector binding was replaced or explicitly revoked | 这台 Mac 已不再绑定当前账号，请重新绑定或使用现有 Mac。 | This Mac is no longer bound to the account. Bind it again or use the current Mac. | No |
| `HR-BIND-007` | Connector replacement failed before commit and the original binding remains active | 未能更换 Mac，原来的连接仍在工作。 | Couldn't replace the Mac. The original connection is still working. | Yes |
| `HR-BIND-008` | Account authentication is available but the binding control plane is still disabled | 此 Relay 尚未启用 Desktop 绑定，可继续使用原有连接。 | Desktop binding isn't enabled on this Gateway yet. Continue with the legacy connection. | No (continue legacy) |
| `HR-BIND-009` | More than one accessible Mac exists but a device-scoped request did not identify one | 请先选择要使用的 Mac，再打开此内容。 | Choose which Mac to use before opening this content. | No (select a device) |
| `HR-BIND-010` | An atomic bind attempt would exceed the three-owned-Mac limit | 此账号已达到三台自有 Mac 的上限，请先移除一台。 | This account already owns the maximum of three Macs. Remove one before adding another. | No |
| `HR-BIND-011` | The requested opaque device ID is inactive, absent, or not owned by the authenticated account | 此 Mac 已无法由当前账号使用，请选择其他设备。 | That Mac is no longer available to this account. Choose another device. | No (select another device) |
| `HR-SHARE-001` | Whole-device sharing endpoints are disabled by their independent rollout flag | 此 Relay 尚未启用设备共享。 | Device sharing isn't enabled on this Gateway yet. | No |
| `HR-SHARE-002` | Accepting another grant would exceed the five-active-grantees-per-device limit | 此 Mac 已共享给五个账号，请先撤销一个共享。 | This Mac is already shared with five accounts. Revoke one share first. | No (manage sharing) |
| `HR-SHARE-003` | Accepting another device would exceed the ten-active-shared-devices-per-account limit | 你的账号已接受十台共享 Mac，请先退出一台。 | Your account already has ten shared Macs. Leave one first. | No (manage sharing) |
| `HR-SHARE-004` | A share invitation token is malformed, expired, cancelled, consumed, or no longer targets an active binding | 此共享邀请无效、已过期或已被取消，请让设备所有者重新邀请。 | This invitation is invalid, expired, or cancelled. Ask the device owner to invite you again. | No (request another invitation) |
| `HR-SHARE-005` | The authenticated account has no verified identity matching the invitation mailbox | 请使用收到邀请的已验证邮箱登录此账号。 | Sign in with the verified email address that received the invitation. | No (use the invited identity) |
| `HR-SHARE-006` | A share creation or acceptance omitted the exact whole-device disclosure acknowledgement | 请先确认被邀请者可访问这台 Hermes 暴露的会话、文件和配置。 | Confirm that the invited account may access sessions, files, and configuration exposed by this Hermes. | No (review sharing disclosure) |
| `HR-SHARE-007` | The same owner/recipient invitation or grant already exists, is a self-share, or conflicts with current state | 此邀请或共享已存在，或目标账号不符合共享条件。 | This invitation or share already exists, or the target account isn't eligible. | No (manage sharing) |
| `HR-SHARE-008` | The transactional provider did not accept the device-sharing invitation email; the pending invitation remains retryable | 邀请邮件发送失败；邀请已安全保留，请稍后使用相同邮箱重试。 | The invitation email wasn't sent; the invitation was safely retained. Retry with the same email shortly. | Yes (retry the same invitation) |
| `HR-MIGRATE-001` | Managed installation preflight, signed package/component preparation, or pre-mutation cleanup failed before service mutation | 暂时无法升级连接，现有连接未被修改。 | The connection can't be upgraded yet. The existing connection was not changed. | Yes |
| `HR-MIGRATE-002` | Migration detected multiple, unknown, or mismatched Connector processes/ownership | 检测到异常的 Connector 运行状态，已停止升级以避免重复连接。 | An unexpected Connector state was found. Upgrade was stopped to prevent duplicate connections. | No (inspect diagnostics) |
| `HR-MIGRATE-003` | The managed Hermes/Connector candidate failed authentication or health and automatic rollback restored the prior connection | 新连接验证失败，已恢复原来的连接。 | The new connection failed validation, so the original connection was restored. | Yes |
| `HR-MIGRATE-004` | Automatic rollback could not prove a known-good Hermes/Connector topology and stopped further mutation to avoid a retry loop. The diagnostic names the operation, the error that started the rollback and the error that stopped it (`rollbackFailed operation=managed-upgrade cause=… recovery=…`) | 自动恢复未完成，系统已停止继续变更。请按诊断步骤检查 Hermes 与 Connector。 | Automatic recovery did not finish, so further changes were stopped. Follow the diagnostic steps to inspect Hermes and Connector. | No (manual recovery) |
| `HR-MIGRATE-005` | Migration committed, but its private temporary download workspace could not be removed | 新连接已生效，但下载临时文件尚未清理。请重试清理；不要重复安装。 | The new connection is active, but temporary download files still need cleanup. Retry cleanup; do not install again. | Yes (retry cleanup only) |
| `HR-MIGRATE-007` | A startup repair of committed managed-Hermes token storage or LaunchAgent search path failed. The active services remain available and a separately safe managed upgrade remains actionable; this is not evidence of a duplicate Connector. The diagnostic carries the repair stage, while raw exceptions remain behind Details | 当前服务仍可使用，后台补救未完成；请查看详情后重试。 | The current services remain available, but a background repair did not finish. Review the details and retry. | Yes |
| `HR-MIGRATE-008` | This Mac already has Hermes, but not in the standard layout Hermes GO can run on the owner's behalf (`HERMES_HOME=~/.hermes`, checkout `~/.hermes/hermes-agent`, venv entrypoint, default data home with existing profiles preserved, version at or above `DesktopLocalHermesDetector.minimumVersion`). Raised by local runtime mode (`docs/DESKTOP_PHASE0.md`, "Local Hermes runtime") for a custom `HERMES_HOME`, a second install or entrypoint outside the checkout, Hermes data without the checkout, an incomplete/unsafe/too-old checkout, or an unreadable `HEAD`/version. Nothing is switched, and a fresh managed install is refused rather than placing a second copy of Hermes beside the owner's; an existing installation keeps running whatever it runs. The reason is carried behind Details as `reason=<name>`; paths under `/Users/<name>` are redacted to `/Users/<user>` (`SecretRedactor`). Not shown while an upstream update holds its lock. Also raised as `reason=dependenciesInconsistent` when the venv does not match the checkout before Desktop would start new code: a version mismatch that persists beyond ten minutes, or zero or several `hermes_agent-*.dist-info` (shown at once) | 这台 Mac 已有 Hermes，但安装方式不是 Hermes GO 能直接使用的标准形式；为避免出现第二份 Hermes，未做任何更改。请查看详情。 | This Mac already has Hermes, but not in the standard layout Hermes GO can use. To avoid a second copy of Hermes, nothing was changed. Review the details. | No (change the Mac's Hermes setup) |
| `HR-MIGRATE-009` | Desktop could not switch its Hermes service to this Mac's own Hermes, restart it onto updated code, reload an agent launchd was running with different arguments, or return it to the bundled copy — or the owner's Hermes keeps stopping after Desktop restarts it (three Desktop starts within 30 minutes pause further restarts until the window passes). Every failure path leaves the Hermes job loaded: a failed switch restores and restarts the bundled agent; a failed return to bundled restores and restarts the local agent when the owner's Hermes is still usable (the setting-off rollback) and otherwise keeps the bundled agent loaded; a failed restart onto new local code restores the agent file and loads it again, and is **not** rolled back to the bundled copy, because that would put pinned code back on a database the new code may already have migrated. Desktop retries after a five-minute back-off; another operation holding the migration lease is not an error and is retried on the next refresh. The diagnostic carries the stage and the underlying error; when the restore failed too it names the operation, the original error and the restore error (`rollbackFailed operation=… cause=… recovery=…`), with home-directory names redacted. If the job could not be loaded at all the code is `HR-MIGRATE-013` instead | Hermes GO 未能启动或切换本机 Hermes；能恢复的已恢复为原来的服务。请查看详情，稍后会自动重试。 | Hermes GO couldn't start or switch to this Mac's Hermes. Whatever could be restored was restored. Review the details; it will retry automatically. | Yes (automatic, after back-off) |
| `HR-MIGRATE-010` | Local runtime mode is configured, the owner's Hermes is gone, and no usable bundled agent is kept to return to — the kept agent is missing, malformed, stores its token inline, or names a program or Python runtime that no longer exists (for example after component garbage collection). Nothing is changed; retrying cannot help | 这台 Mac 上的 Hermes 已被移除，且没有可恢复的内置 Hermes。请重新安装 Hermes 或 Hermes GO。 | This Mac's Hermes was removed and there is no built-in Hermes to return to. Reinstall Hermes or Hermes GO. | No (reinstall Hermes or Hermes GO) |
| `HR-MIGRATE-011` | Automatic Hermes runtime changes paused after repeated failures (`DesktopHermesRuntimePlanner.maximumAttempts`, two): either switching to this Mac's own Hermes failed on the same commit (typically it never printed `HERMES_BACKEND_READY` within the readiness window; each attempt costs the phone its Hermes for minutes), or, with the setting off, returning to the kept bundled agent failed and the owner's Hermes was restored each time. The current service stays as it is. A switch resumes when the owner's commit changes or the setting is turned off and on; a rollback resumes when the kept bundled agent changes or the setting is turned on | 多次尝试切换 Hermes 均未成功，已暂停自动切换，当前服务保持不变。更新 Hermes 或重新开关本机 Hermes 设置后会再试。 | Switching Hermes failed several times, so automatic switching is paused and the current service is unchanged. It will try again after Hermes is updated or the setting is toggled. | No (update Hermes or toggle the setting) |
| `HR-MIGRATE-012` | The local-runtime setting is off, but no usable bundled agent is kept to return to while this Mac's own Hermes is intact and keeps running. Distinct from `HR-MIGRATE-010`: nothing was removed, and the Mac is not without Hermes | 本机 Hermes 设置已关闭，但没有可用的内置 Hermes 可恢复；Hermes GO 会继续使用这台 Mac 自己的 Hermes。重新安装 Hermes GO 后可恢复。 | The setting is off, but there's no usable built-in Hermes to return to, so Hermes GO keeps using this Mac's own Hermes. Reinstall Hermes GO to restore it. | No (reinstall Hermes GO) |
| `HR-MIGRATE-013` | The managed Hermes job (`com.hermesgo.hermes-server`) is not running — Desktop stopped it during a runtime switch, restart, restore or reload, or found it not loaded — the operation failed, and launchd then refused every attempt to load the job again (three bootstrap attempts with 2 s and 4 s back-off, because launchd can refuse transiently right after a bootout). Nothing serves the phone until the job is loaded; distinct from `HR-MIGRATE-009`, whose failures leave a job loaded. Desktop retries after the five-minute runtime back-off — a bundled job that is not loaded is loaded again by every reconciliation, with the setting on or off. The diagnostic names the operation, the original error and each refusal, with launchd's own standard error in `Managed/logs/desktop-runtime.log`; home-directory names are redacted | Hermes 服务没有在运行，Hermes GO 多次尝试载入均未成功，手机暂时无法使用这台 Mac。稍后会自动重试；请查看详情。 | The Hermes service isn't running and Hermes GO couldn't load it, so the phone can't reach this Mac for now. It will retry automatically; review the details. | Yes (automatic, after back-off) |
| `HR-MIGRATE-014` | The managed Hermes job is not loaded (Desktop found it so; it stopped nothing), and one probe shows `127.0.0.1:9119` already accepting connections — or not provably free — so another process holds the port (for example the owner's own Hermes or dashboard). Desktop does **not** load the job: it would only crash-loop on `EADDRINUSE`, opening the shared `state.db` on every start. There is no 75-attempt stop wait and no reload. Desktop retries after the five-minute runtime back-off; the fix is to stop whatever holds the port | Hermes 服务没有在运行，但端口 9119 已被这台 Mac 上的其他程序占用，Hermes GO 未启动它以免冲突。请关闭占用端口的程序；稍后会自动重试。 | The Hermes service isn't running, but another program on this Mac is using port 9119, so Hermes GO didn't start it to avoid a conflict. Close that program; it will retry automatically. | Yes (automatic, after back-off) |
| `HR-MIGRATE-015` | Installing Hermes on a Mac that had none (install-when-missing, `docs/DESKTOP_PHASE0.md`) could not reach the network: Desktop's HTTPS download of upstream's `install.sh` failed with a transport error or a non-200 answer, or a stage of the installer failed with output that matches a network signature (`DesktopHermesInstaller.networkSignatures` — unresolved host, refused/timed-out connection, TLS failure, proxy 407, `curl: (6/7/28/35/56)`, git `early EOF`, npm `ETIMEDOUT`/`ENOTFOUND`). The owner decided on 2026-09-22 to install from upstream directly through the macOS system proxy, so the copy points at the network and the proxy. Nothing was switched; whatever finished stays in `~/.hermes` and a retry resumes it. The diagnostic carries `stage=<name>` and the last lines of that stage's output, redacted (`/Users/<user>`, URL credentials). Offered actions: Retry, or use the bundled Hermes | 安装 Hermes 时无法连接 Hermes 官方安装源。请检查网络和系统代理设置后重试；也可以改用 Hermes GO 内置的 Hermes。 | Installing Hermes couldn't reach the official Hermes source. Check the network and the system proxy settings, then retry — or use the Hermes built into Hermes GO. | Yes (retry) |
| `HR-MIGRATE-016` | A stage of upstream's installer reported failure (`{"ok":false}`) for a reason that does not look like the network — for example a compiler or Python dependency failure — or Desktop could not prepare its private work directory or start the installer. Nothing was switched; completed stages stay in `~/.hermes`, and a retry resumes Desktop's own unfinished checkout — only the one its stages created, identified by inode and birth time — whether detection reads it as `incompleteInstallation` (otherwise `HR-MIGRATE-008`) or, after `python-deps`, already as usable; until upstream's completion marker exists that Hermes is not used for setup. The diagnostic carries `stage=<name>`, upstream's reason and the stage's last output lines, redacted. The full output is in `Managed/logs/hermes-install.log` | Hermes 官方安装程序的某一步失败，已完成的部分保留在 ~/.hermes。请查看详情后重试；也可以改用 Hermes GO 内置的 Hermes。 | A step of the official Hermes installer failed; what was done is kept in ~/.hermes. Review the details and retry — or use the Hermes built into Hermes GO. | Yes (retry) |
| `HR-MIGRATE-017` | Upstream's installer is not one Desktop can drive, so nothing was installed: the download is not a script (for example a captive-portal page), is over 2 MiB, or left the official origin after redirects; `--manifest` failed or printed no manifest; the manifest's `protocol_version` is not 1, or a stage is malformed; or a stage printed no JSON result frame (without a network signature in its output, which is `HR-MIGRATE-015`). Also raised when Desktop runs as root, where upstream's installer would choose a system-wide layout. Retrying would fail the same way; the recovery is the bundled Hermes, or a Desktop that speaks the new protocol (`docs/HERMES_CONTRACT.md` §8) | Hermes 官方安装程序与 Hermes GO 支持的方式不一致，未做任何安装。请改用 Hermes GO 内置的 Hermes，或更新 Hermes GO。 | The official Hermes installer isn't in a form Hermes GO supports, so nothing was installed. Use the Hermes built into Hermes GO, or update Hermes GO. | No (use the bundled Hermes or update Hermes GO) |
| `HR-MIGRATE-018` | Upstream's installer finished every stage, but local-mode detection does not report a usable, dependency-consistent standard install, or upstream's completion marker (`.hermes-bootstrap-complete`, written by the `complete` stage) is missing (for example a version below `DesktopLocalHermesDetector.minimumVersion`, or a venv whose `hermes_agent` dist-info does not match) — or, before anything ran, the Mac stopped qualifying: some other Hermes appeared in a shape Hermes GO leaves alone, or the checkout a resume would continue is no longer the one Desktop's own stages created (a different inode or birth time). Nothing was switched and nothing is removed; the detection reason is behind Details (`reason=<name>`, redacted) | Hermes 安装已结束，但这台 Mac 上的 Hermes 不是 Hermes GO 能直接使用的标准形式，未做任何切换。请查看详情，或改用 Hermes GO 内置的 Hermes。 | Hermes finished installing, but it isn't in the standard form Hermes GO can use, so nothing was switched. Review the details, or use the Hermes built into Hermes GO. | No (review details or use the bundled Hermes) |
| `HR-MIGRATE-019` | A committed managed installation has missing LaunchAgent files or unloaded jobs; explicit service repair is available after identity and installation preflight | 受管启动项缺失或尚未载入，请修复受管服务以恢复连接。 | Managed startup items are missing or unloaded. Repair the managed services to restore the connection. | Yes (explicit repair confirmation) |
| `HR-MIGRATE-020` | Managed service repair cannot prove the original account, machine credential, installation, runtime, or unique service topology | 修复前检查未通过。请按下方具体原因处理后重新检查；现有设备绑定与 Hermes 数据会保留。 | Repair preflight did not pass. Resolve the specific condition shown below and check again; device binding and Hermes data are preserved. | No (resolve the reported preflight condition) |
| `HR-MIGRATE-021` | Confirmed managed service repair or its rollback did not finish; the durable repair snapshot remains available when restoration cannot be proved | 受管服务修复未完成，请重新检查后重试；恢复未完成时请查看详情。 | Managed service repair did not finish. Check again before retrying; review the details if restoration is incomplete. | Yes (recheck and explicitly retry repair/recovery) |
| `HR-MIGRATE-022` | Desktop detects a retired Connector startup item or running job before account setup; old-mode migration and restoration are no longer supported | Desktop 已停止支持旧连接模式。请先停用并移除旧 Connector 启动项，再通过账号设置这台 Mac；无需删除 Hermes 数据。 | Desktop no longer supports the old connection mode. Disable and remove the old Connector startup item, then set up this Mac with your account. Keep your Hermes data. | No (resolve the startup-item conflict; view diagnostics) |
| `HR-RPC-001` | Gateway RPC returned an unmapped remote error | Relay 请求失败，请查看详情后重试。 | The Relay request failed. Review the details and retry. | Depends |
| `HR-RPC-002` | Gateway RPC response timed out | Relay 响应超时，请稍后重试。 | The Relay response timed out. Try again shortly. | Yes |
| `HR-RPC-003` | Model catalog could not be loaded | 无法加载模型列表，请重试。 | Couldn't load the model list. Retry. | Yes |
| `HR-RPC-004` | The conversation's session model switch was refused (for example bad credentials or unknown model). Android and capability-gated Web use `config.set`; older Web Gateways retain `slash.exec` | 无法切换本会话的模型，请重试。 | Couldn't switch this conversation's model. Retry. | Yes |
| `HR-RPC-005` | Setting the default model failed | 无法设置默认模型，请重试。 | Couldn't set the default model. Retry. | Yes |
| `HR-RPC-006` | Changing the conversation's reasoning effort failed | 无法调整推理强度，请重试。 | Couldn't change the reasoning effort. Retry. | Yes |
| `HR-RPC-007` | The Mac's Hermes could not run a slash command at all — its slash worker died on spawn (`slash.exec` 5030). Every slash command is affected, the model switch among them, so this is a broken Hermes install rather than a refused switch, and retrying cannot help | Mac 上的 Hermes 无法执行命令，请查看详情。 | The Hermes on your Mac can't run commands. See the details. | No |
| `HR-RPC-008` | A session model-switch RPC was sent but its reply never arrived or lacked a valid applied result; the model may already have changed, so this is not a confirmed refusal | 模型切换未收到确认，请查看当前模型后再操作。 | The model switch was not confirmed. Check the current model before trying again. | No (check model first) |
| `HR-CONFIG-001` | Configuration could not be loaded | 无法加载配置，请重试。 | Couldn't load the configuration. Retry. | Yes |
| `HR-CONFIG-002` | Configuration could not be saved | 无法保存配置，请重试。 | Couldn't save the configuration. Retry. | Yes |
| `HR-CONFIG-003` | Relay URL is invalid | Relay 地址格式无效，请检查后重试。 | The Relay URL is invalid. Check it and retry. | Yes |
| `HR-CONFIG-004` | Desktop pairing configuration is missing its local name, Relay URL, or App Token | 请填写配置名称、Relay 地址和 App Token。 | Enter a configuration name, Relay URL, and App Token. | Yes |
| `HR-CONFIG-005` | Relay URL and App Token exceed the reliable v1 QR payload limit | Relay 地址和 App Token 过长，无法生成可扫描的二维码。 | The Relay URL and App Token are too long to fit in a scannable QR code. | Yes |
| `HR-CONFIG-006` | Desktop account mode has no valid Google macOS OAuth client configuration | 此版本尚未配置 Google 登录，请继续使用原有连接。 | Google sign-in is not configured in this build. Continue with the legacy connection. | No (continue legacy) |
| `HR-STORE-001` | Per-profile identity settings (display name, avatar photo, colour, style) could not be written to DataStore | 无法保存身份设置，请重试。 | Couldn't save the profile settings. Retry. | Yes |
| `HR-STORE-002` | Android device-local output-haptics preference could not be read or saved; feedback stays disabled until a successful read/save, and Retry repeats the failed operation | 无法读取或保存输出触感设置，请重试。 | Couldn't read or save output haptics settings. Retry. | Yes |
| `HR-STORE-003` | Android could not durably remove a local unknown-delivery record. Keep its bubble and allow retry; this operation never cancels Mac work or deletes server history | 无法移除本机提示，原提示已保留，请重试。 | Couldn't remove the local notice. It has been kept; retry. | Yes |
| `HR-HAPTIC-001` | User-requested Android haptics preview was suppressed, unsupported, rejected or failed; check system touch settings or select another supported effect before retrying | 无法播放触觉试听，请检查系统触觉设置或更换反馈类型。 | Couldn't play the haptics preview. Check system haptics settings or choose another effect. | Yes (after checking settings/effect) |
| `HR-UPDATE-001` | Unmapped update check, download, verification, or installer failure | 更新操作失败，请重试。 | The update operation failed. Retry. | Yes |
| `HR-UPDATE-002` | Update index could not be fetched or parsed | 无法检查更新，请检查网络后重试。 | Couldn't check for updates. Check your network and retry. | Yes |
| `HR-UPDATE-003` | The in-app download task could not be started or persisted | 无法开始下载更新，请重试。 | Couldn't start the update download. Retry. | Yes |
| `HR-UPDATE-004` | The update transfer failed on a non-retryable HTTP or protocol error | 更新下载失败，请重试。 | The update download failed. Retry. | Yes |
| `HR-UPDATE-005` | Downloaded APK failed size/hash/identity/signature verification | 安装包校验未通过，已阻止安装，请重新下载。 | The package failed verification and was blocked. Download it again. | Yes (re-download only; installation stays blocked) |
| `HR-UPDATE-006` | Persisted download record or completed file is missing | 下载记录已丢失，请重新下载。 | The download record was lost. Download the update again. | Yes |
| `HR-UPDATE-007` | System package installer could not be opened | 无法打开系统安装器，请重试。 | Couldn't open the system installer. Retry. | Yes |
| `HR-UPDATE-008` | The download task, its journal, or the residual APK could not be cleaned up | 无法清理更新下载，请重试。 | Couldn't clean up the update download. Retry. | Yes |
| `HR-UPDATE-009` | A restored/downloaded APK is no longer the manifest's latest release | 已发布更新版本，请删除旧下载后获取最新版。 | A newer release is available. Delete the old download and get the latest version. | No (delete old download, then download latest) |
| `HR-UPDATE-010` | Not enough free space for the update APK and its working copy | 设备存储空间不足，无法下载更新。请清理空间后重试。 | There is not enough storage for the update. Free some space and retry. | Yes (after freeing space) |
| `HR-DESKUPDATE-001` | The Desktop app or managed-release update index could not be fetched, decoded, or validated | 无法检查更新，请检查网络后重试。 | Couldn't check for updates. Check your network and try again. | Yes (retry) |
| `HR-DESKUPDATE-002` | This Desktop build has no app update index configured, so checking is unavailable rather than failed | 此版本未配置更新检查，暂时无法检查更新。 | Update checking isn't configured in this build, so updates can't be checked. | No |
| `HR-DESKUPDATE-003` | The new Desktop app package could not be downloaded from the index | 新版本下载失败，请稍后重试。 | The update download failed. Try again shortly. | Yes (retry) |
| `HR-DESKUPDATE-004` | The downloaded Desktop app package failed its size, SHA-256, or bundle-identity check and was discarded | 下载的更新包未通过完整性校验，已停止安装，请重新下载。 | The downloaded update failed its integrity check and was not installed. Download it again. | Yes (re-download only; installation stays blocked) |
| `HR-DESKUPDATE-005` | The verified Desktop app package could not be staged or scheduled for replacement | 新版本已下载并校验，但未能安排替换安装，请重试或手动安装。 | The new version was downloaded and verified, but the replacement could not be scheduled. Retry or install it manually. | Yes (retry) |
| `HR-DESKUPDATE-006` | Application replacement has no matching live startup acknowledgement, or an unfinished transaction requires explicit recovery. Preserve backup and journal; never replay automatically. | 应用更新尚未确认，请查看更新结果；旧版本备份会保留，可确认后恢复。 | The app update is unconfirmed. Review the result; the previous app is retained for confirmed recovery. | No (review details; explicitly restore previous app) |
| `HR-DESKUPDATE-007` | The installed app or signed component content/runtime identity does not match the expected installation. Discovery is not installation permission. | 本机安装身份未通过校验，请查看详情并确认修复。 | The installed identity could not be verified. Review the details before confirming repair. | No (review details and explicitly confirm repair) |
| `HR-RELEASE-001` | Gateway image prerequisites, source cleanliness, dependency build, or release packaging gate failed | 无法生成可验证的 Gateway 镜像，请检查构建环境和源码状态。 | Couldn't build a verifiable Gateway image. Check the build environment and source state. | Yes (inspect details, fix prerequisites, retry) |
| `HR-RELEASE-002` | Gateway candidate image identity, architecture, isolation, startup, readiness, or Connector attachment check failed | Gateway 候选镜像未通过身份、隔离或就绪检查。 | The Gateway candidate image failed its identity, isolation, or readiness checks. | Yes (inspect details and retry) |
| `HR-RELEASE-003` | Gateway candidate image REST, WebSocket, authentication, or release-contract smoke failed | Gateway 候选镜像的端到端验证失败，请检查诊断后重试。 | The Gateway candidate image failed end-to-end verification. Review diagnostics and retry. | Yes (inspect details and retry) |
| `HR-RELEASE-004` | Desktop managed release archive packaging, Ed25519 signing, or local artifact integrity verification failed | Desktop 受管发布包未通过生成、签名或完整性校验。 | The Desktop managed release failed packaging, signing, or integrity verification. | Yes (inspect details, fix the release input, and retry) |
| `HR-RELEASE-005` | Android distribution packaging cannot verify the build's MissionGo feedback configuration before compilation | Android 发包配置检查未通过，请使用 CI 正式构建，或修正构建环境后重试。 | Android distribution configuration checks failed. Use the CI release build, or fix the build environment and retry. | Yes (use android-release.yml, or fix configuration and retry) |
| `HR-RELEASE-006` | A generated Android BuildConfig is missing/invalid, or its feedback constants are absent from the APK | Android 安装包的反馈配置校验未通过，请重新构建后重试。 | The Android package failed feedback configuration validation. Rebuild and retry. | Yes (rebuild without configuration cache and retry) |
| `HR-RELEASE-007` | Android release preparation source/inputs or development checks failed before a release PR could be prepared | Android 发布准备未通过，请检查源码、发布说明和开发验证后重试。 | Android release preparation failed. Check the source, release notes and development checks, then retry. | Yes (fix preparation inputs/checks and retry; no APK was approved) |
| `HR-RELEASE-008` | Release prerequisite inputs are absent, or the Android public catalog is unavailable, invalid, full, or already contains the proposed version | 发布前置检查未通过，请检查发布配置、版本和公共索引后重试。 | Release preflight failed. Check the release configuration, version and public index, then retry. | Yes (inspect safe reason/input names, fix prerequisites and retry; no package was approved) |
| `HR-RELEASE-010` | Android Firebase inputs or compiled APK fields missing or mismatched | Android 推送配置校验未通过，请核对 Firebase 配置并重新构建。 | Android push configuration verification failed. Check Firebase settings and rebuild. | Yes (fix Firebase inputs and retry) |
| `HR-RELEASE-009` | Combined publication gate or publisher failed | 发布检查或执行未完成，请核对产物、索引和发布记录再重试。 | Release incomplete. Check artifacts, indexes and release history before retrying. | Yes (reconcile any partial release first) |
| `HR-CI-001` | A build benchmark cannot prepare safe outputs, a command fails, or test counts differ between samples | 构建对比测试未完成，请查看测试日志并修正后重试。 | The build comparison did not complete. Review the test logs, fix the cause and retry. | Yes (inspect benchmark logs, fix the cause and retry) |
| `HR-OPS-001` | Cloud Ops configuration, host platform, dependency, input-file safety, or preflight requirement is invalid | Cloud Ops 配置或主机前置条件无效，请修正后重试。 | The Cloud Ops configuration or host prerequisites are invalid. Fix them and retry. | Yes (fix configuration/prerequisite, retry) |
| `HR-OPS-002` | OCI bundle manifest, archive hash, image identity, or architecture verification failed | Gateway 制品身份或完整性校验失败，已阻止安装。 | Gateway artifact identity or integrity verification failed, so installation was blocked. | No (replace the artifact) |
| `HR-OPS-003` | Staging bootstrap, stage recovery, managed-file installation, service start, or smoke did not complete | Staging 初始化未完成，请检查阶段状态后安全重试。 | Staging bootstrap did not complete. Inspect its stage and retry safely. | Yes (inspect recorded stage, retry the same configuration) |
| `HR-OPS-004` | One or more systemd, Nginx, container, image, liveness, or readiness status layers are degraded | Staging 服务未全部就绪，请查看分层状态。 | Not all staging services are ready. Review the layered status. | Yes (inspect status and retry) |
| `HR-OPS-005` | A bounded allowlist-only diagnostic bundle could not be created safely | 无法生成安全的诊断包，请检查输出位置后重试。 | Couldn't create a safe diagnostic bundle. Check the output location and retry. | Yes (check output and retry) |
| `HR-OPS-006` | Source and target Gateway release versions, schemas, protocols, or rollback policy are incompatible | 源版本与目标 Gateway 发布合同不兼容，请选择可升级或可回滚的版本。 | The source and target Gateway release contracts are incompatible. Select a compatible upgrade or rollback version. | No (select a compatible release) |
| `HR-OPS-007` | Candidate slot preparation, deployment journal, or deployment lock did not complete before public routing changed | Gateway 候选版本准备未完成，旧服务保持不变。请检查部署阶段后重试。 | Gateway candidate preparation did not complete; the existing service was left unchanged. Inspect the deployment stage and retry. | Yes (inspect the deployment stage and retry) |
| `HR-OPS-008` | Lifecycle-state handoff, public route switch, observation, or automatic recovery did not complete | Gateway 路由切换未完成，已尝试恢复原服务。请检查恢复状态。 | The Gateway route switch did not complete. Recovery of the existing service was attempted. Inspect the recovery state. | Yes (inspect the recovery state and retry) |
| `HR-OPS-009` | PostgreSQL version validation, advisory migration lock, ordered migration, or exact schema verification did not complete | Gateway 数据库迁移或版本校验未完成，已阻止发布。请检查数据库状态后重试。 | The Gateway database migration or version check did not complete, so the release was blocked. Inspect the database state and retry. | Yes (inspect database state and retry; public routing remains unchanged) |
| `HR-OPS-010` | One or more read-only production-promotion gates for host identity, resources, artifact, legacy rollback, loopback routing, Docker, PostgreSQL, or off-host restore evidence are incomplete | 生产晋级前置门禁尚未全部通过，线上服务保持不变。请补齐阻断项后重新审计。 | Production promotion gates are incomplete; the live service was left unchanged. Resolve the blockers and audit again. | Yes (resolve the reported gates and rerun the read-only audit) |
| `HR-OPS-011` | Legacy Gateway capture, encrypted artifact validation, file restoration, or isolated service compatibility smoke did not complete | 旧 Gateway 恢复制品的捕获或隔离验证未完成，线上服务保持不变。请检查恢复阶段后重试。 | Legacy Gateway recovery capture or isolated verification did not complete; the live service was left unchanged. Inspect the recovery stage and retry. | Yes (inspect the reported recovery stage and retry; the live service remains unchanged) |
| `HR-OPS-012` | Production root disk is below its warning threshold, or the encrypted PostgreSQL backup status is missing, invalid, stale, not confirmed off-host, or mismatched | 生产主机磁盘或数据库备份监控发现异常，请检查告警项并尽快处理。 | Production disk or database-backup monitoring found a problem. Inspect the alert and resolve it promptly. | Yes (inspect the local high-priority alert, resolve its reported condition, and rerun the read-only monitor) |
| `HR-OPS-013` | PostgreSQL encrypted backup, immutable-artifact account smoke, or off-host restore verification did not complete; valid backup status remains unpublished | PostgreSQL 加密备份或异机恢复验证未完成，未更新有效备份状态。请检查失败阶段后重试。 | PostgreSQL encrypted backup or off-host restore verification did not complete, so no valid backup status was published. Inspect the failed stage and retry. | Yes (inspect the failed database-recovery stage and retry; do not enable the production monitor timer until a valid status is installed) |
| `HR-OPS-014` | Production managed-baseline admission, legacy identity binding, candidate adoption, route switch, or automatic legacy recovery did not complete | 生产 Gateway 受管基线接管未完成，已阻止切换或尝试恢复旧服务。请检查接管阶段后重试。 | The managed production Gateway baseline was not established. The switch was blocked or legacy recovery was attempted. Inspect the adoption stage and retry. | Yes (inspect the adoption journal and verified legacy rollback point before retrying) |
| `HR-OPS-015` | Production PostgreSQL role/database initialization, least-privilege verification, or atomic URL installation did not complete | PostgreSQL 生产数据库初始化未完成，账号功能保持关闭。请检查初始化阶段后重试。 | Production PostgreSQL initialization did not complete; account features remain disabled. Inspect the initialization stage and retry. | Yes (inspect the initialization stage and retry; account features remain disabled) |
| `HR-OPS-016` | Routine production Gateway release (R5-F1) admission, slot-to-slot candidate, route switch, or automatic restore of the current release did not complete | 生产 Gateway 常规发版未完成，已阻止切换或已恢复当前版本。请检查发版阶段后重试。 | The routine production Gateway release did not complete. The switch was blocked or the current release was restored. Inspect the release stage and retry. | Yes (inspect the deployment journal and the `previous` rollback point before retrying) |
| `HR-OPS-017` | Staging transactional-email submission, signed webhook receipt, or expected final-delivery aggregate did not complete | Staging 邮件发送或最终投递验收未完成，请检查邮件配置、Webhook 和聚合指标后重试。 | Staging email submission or final-delivery acceptance did not complete. Check mail configuration, the webhook, and aggregate metrics before retrying. | Yes (inspect email delivery and retry in isolated staging) |
| `HR-OPS-018` | Public SPF TXT, Return-Path MX, DKIM TXT, or DMARC TXT records do not match the reviewed mail-domain contract | 邮件域名的 SPF、DKIM、DMARC 公共记录尚未通过验收，请修正 DNS 后重试。 | The mail domain's public SPF, DKIM, and DMARC records did not pass acceptance. Fix DNS and rerun the read-only audit. | Yes (fix DNS and rerun the read-only audit) |
| `HR-OPS-019` | The bounded account-retention sweep could not complete; the login service remains available and the next scheduled sweep will retry | 账号数据定期清理未完成，登录服务仍可使用，系统将在下一周期重试。 | Account-data maintenance did not complete. Login remains available, and the system will retry on the next cycle. | Yes (inspect the private retention snapshot and database health) |
| `HR-OPS-020` | Production email-login migration, secret installation, restart, smoke verification, or restoration of the disabled state did not complete | 生产邮箱登录灰度启用未完成，已阻止启用或恢复为账号关闭。请检查灰度阶段后重试。 | The production email-login rollout did not complete. Enablement was blocked or account mode was restored to disabled. Inspect the rollout stage and retry. | Yes (inspect the protected rollout journal and retry only after confirming account mode is disabled) |
| `HR-OPS-021` | Production single-Mac binding/Desktop-bootstrap enablement, route installation, restart, smoke verification, or restoration of email-only mode did not complete | 生产 Desktop 绑定灰度未完成，已阻止启用或恢复为邮箱登录状态。请检查灰度阶段后重试。 | The production Desktop-binding rollout did not complete. Enablement was blocked or email-only mode was restored. Inspect the rollout stage and retry. | Yes (inspect the protected binding-rollout journal and retry only after confirming email-only mode is restored) |
| `HR-OPS-022` | Production multi-device route/flag installation, restart, smoke verification, or restoration of exact single-device state did not complete | 生产多终端灰度未完成，已阻止启用或恢复为单终端状态。请检查灰度阶段后重试。 | The production multi-device rollout did not complete. Enablement was blocked or single-device mode was restored. Inspect the rollout stage and retry. | Yes (inspect the protected multi-device journal and retry only after confirming the original single-device environment and routes are restored) |
    | `HR-OPS-023` | Production email-identity and Web account-center route/flag installation, restart, security smoke verification, or restoration of exact multi-device state did not complete | 生产身份与 Web 账号中心灰度未完成，已阻止启用或恢复为多终端状态。请检查灰度阶段后重试。 | The production identity and Web account-center rollout did not complete. Enablement was blocked or multi-device mode was restored. Inspect the rollout stage and retry. | Yes (inspect the protected identity-Web journal and retry only after confirming the original multi-device environment and routes are restored) |
    | `HR-OPS-024` | Production whole-device sharing route/flag installation, restart, guard verification, or restoration of exact identity-Web state did not complete | 生产整机共享灰度未完成，已阻止启用或恢复为身份与 Web 账号中心状态。请检查灰度阶段后重试。 | The production whole-device sharing rollout did not complete. Enablement was blocked or the identity and Web account-center state was restored. Inspect the rollout stage and retry. | Yes (inspect the protected sharing journal and retry only after confirming the original identity-Web environment and routes are restored) |
    | `HR-OPS-025` | Production Desktop component-manifest validation, capability enablement, restart, smoke verification, or restoration of the previous capability state did not complete | 生产 Desktop 组件安装灰度未完成，已阻止启用或恢复为原组件能力状态。请检查灰度阶段后重试。 | The production Desktop component rollout did not complete. Enablement was blocked or the previous component capability was restored. Inspect the rollout stage and retry. | Yes (inspect the protected component-rollout journal and retry only after confirming the previous Gateway environment and capability are restored) |
    | `HR-OPS-026` | Production Web app enablement (R5-F7: `/app/` edge include, Web app environment flags, restart, smoke verification) or restoration of the component-install state did not complete | 生产 Web 版灰度未完成，已阻止启用或恢复为组件安装状态。请检查灰度阶段后重试。 | The production Web app rollout did not complete. Enablement was blocked or the component-install state was restored. Inspect the rollout stage and retry. | Yes (inspect the protected web-app-rollout journal and retry only after confirming the previous Gateway environment and edge configuration are restored) |
| `HR-OPS-027` | A production release that migrates the database schema (R5-F8: fresh off-host-verified backup, target-image migration, candidate, switch) did not complete; once the migration ran the database is forward-only and a restored older release serves without readiness | 带数据库迁移的生产发布未完成。若迁移已执行，数据库只能前进，旧版本仅作降级服务，请修复后以更新版本前进。请检查发布阶段。 | The production release with a database migration did not complete. If the migration ran, the database cannot go back and the old release only serves degraded; fix forward with a newer release. Inspect the release stage. | Yes (inspect the protected schema-release journal; before migration retry as is, after migration fix forward) |
| `HR-OPS-028` | Production push enablement (R5-F9: FCM service-account key install, push environment flag, restart, capability verification) or restoration of the push-off state did not complete | 生产推送开启未完成，已阻止启用或恢复为未开启推送的状态。请检查灰度阶段后重试。 | The production push rollout did not complete. Enablement was blocked or the push-off state was restored. Inspect the rollout stage and retry. | Yes (inspect the protected push-rollout journal and retry only after confirming the previous environment and key file are restored) |
| `HR-FILE-001` | A selected attachment could not be read | 无法读取所选文件，请重新选择。 | Couldn't read the selected file. Choose it again. | Yes |
| `HR-FILE-002` | An exported transcript file could not be written or shared | 无法生成对话文件，请重试。 | Couldn't create the transcript file. Retry. | Yes |
| `HR-FILE-003` | A Hermes-delivered artifact resolved outside `FILES_ROOT`, or the Mac refused to open it (Connector 403) | 这个文件不在 Mac 允许访问的目录内，无法下载。请让 Hermes 把它放到允许的目录。 | The file sits outside the folder the Mac allows, so it can't be downloaded. Ask Hermes to place it inside that folder. | No (move the file, or widen `FILES_ROOT`) |
| `HR-FILE-004` | A Hermes-delivered artifact exceeds the active transfer safety ceiling (legacy Android/`MAX_FILE_BYTES`, or independent `MAX_DOWNLOAD_BYTES`; preflight or HTTP 413) | 文件超过传输上限，无法下载。请让 Hermes 压缩或拆分后再发。 | The file exceeds the transfer limit. Ask Hermes to compress or split it. | No (compress or split the artifact) |
| `HR-FILE-005` | A Hermes-delivered artifact is gone or is not a regular file (Connector 404 / `invalid_file` / `invalid_path`) | 这个文件在 Mac 上已不存在，请让 Hermes 重新生成。 | The file is no longer on the Mac. Ask Hermes to produce it again. | No (ask Hermes to regenerate it) |
| `HR-FILE-006` | Artifact transfer failed for any other reason (network, timeout, unexpected status) | 文件下载失败，请重试。 | The download failed. Retry. | Yes |
| `HR-FILE-007` | The artifact downloaded, but no installed app can open its MIME type | 手机上没有能打开这种文件的应用。文件已下载，请改用「分享」保存到其他应用。 | No app on this phone can open this file type. It downloaded fine — use Share to save it elsewhere. | No (use Share to hand the file to another app) |
| `HR-FILE-008` | An outgoing PDF or ordinary file exceeds the 50 MB client-upload limit, detected during local staging or by Gateway | 文件超过 50 MB 上传上限，请选择较小的文件。 | The file exceeds the 50 MB upload limit. Choose a smaller file. | No (choose a smaller file) |
| `HR-FILE-009` | Another large upload is already using this Mac's Connector tunnel | 这台 Mac 正在接收另一个大文件，请稍后重试。 | This Mac is receiving another large file. Retry shortly. | Yes (retry after the other upload finishes) |
| `HR-FILE-010` | An outgoing file within the phone's 50 MB limit received HTTP 413 from an older or misconfigured edge, Gateway, or Connector | 文件在 50 MB 范围内，但服务端拒绝了上传。请检查 Relay 和 Mac 端版本或配置。 | The file is within 50 MB, but the service refused it. Check the Relay and Mac versions or settings. | No (repair the service before retrying) |
| `HR-FILE-011` | Source generation changed during an independent download or resume | Mac 上的文件已改变，请重新下载。 | The file on the Mac changed. Download it again. | No (discard the partial and explicitly restart) |
| `HR-FILE-012` | Selected Relay/Mac lacks the independent download contract | 当前服务不支持独立下载，请更新 Relay 和 Mac 端后重试。 | Independent downloads are unavailable. Update the Relay and Mac components, then retry. | No (update components) |
| `HR-FILE-013` | Independent file channel is at per-Mac/global capacity | 这台 Mac 正在传输文件，请稍后重试。 | This Mac is transferring a file. Retry shortly. | Yes (retry with backoff) |
| `HR-FILE-014` | Insufficient Android storage before or during download | 手机存储空间不足，请清理空间后继续下载。 | Phone storage is full. Free some space, then resume. | No (free space, then resume) |
| `HR-FILE-015` | An opaque download reference expired or its Mac connection restarted | 下载引用已失效，请重新获取文件后继续。 | The download reference expired. Fetch the file again to continue. | Yes (prepare a fresh reference, preserving only a matching source generation) |
| `HR-FILE-016` | Video container or codec cannot be decoded on this device | 此设备无法播放该视频，请下载后用其他播放器打开。 | This device cannot play this video. Download it and open it in another player. | No (download and use an external player) |
| `HR-FILE-017` | Playback failed without a more specific file/auth error | 视频播放中断，请重试或下载后观看。 | Video playback stopped. Retry, or download it to watch. | Yes (retry from the saved position or download) |
| `HR-FILE-018` | Device/player rejected a requested video speed | 此设备未能应用该倍速，已保留实际播放速度。请选择其他倍速。 | This device could not apply that speed. The actual playback speed is retained. Choose another speed. | No (choose another speed) |
| `HR-CACHE-001` | Local video-cache inspection, preference persistence or explicit cleanup failed | 无法管理视频缓存，请重试。已下载文件不受影响。 | Couldn't manage video cache. Retry. Downloaded files are unaffected. | Yes |
| `HR-CACHE-002` | Low device storage temporarily suspends new preview-cache writes | 手机可用空间不足，已暂停新增视频缓存。清理空间后会自动恢复，仍可在线播放。 | Device storage is low. New video caching is paused and resumes when space is available. Online playback remains available. | No (free storage; caching resumes automatically) |
| `HR-CACHE-003` | Preview precaching reached its cache budget or cannot retain further verified blocks | 已达到预览缓存容量，暂停继续缓存。可在设置中调大上限，或下载完整视频。 | Preview caching reached its capacity and has stopped. Increase the limit in Settings, or download the full video. | No (increase capacity and reopen, or download) |
| `HR-MEDIA-001` | Image save, preparation, or share operation failed | 图片操作失败，请重试。 | The image operation failed. Retry. | Yes |
| `HR-MEDIA-003` | The transcript image could not be rendered or shared | 无法生成对话长图，请重试或改用 Markdown 文件。 | Couldn't render the transcript image. Retry, or share it as a Markdown file. | Yes |
| `HR-MEDIA-002` | A picked avatar photo could not be decoded, cropped, or encoded (ImageDecoder/BitmapFactory failure, unreadable URI, empty image) | 无法读取所选照片，请换一张再试。 | Couldn't read the selected photo. Try a different one. | Yes |
| `HR-MEDIA-004` | An image could not be decoded for viewing or editing: pixel count over budget, `BitmapFactory` failure, or `OutOfMemoryError` while decoding | 无法打开这张图片，可能已损坏或过大。请换一张再试。 | Couldn't open this image — it may be damaged or too large. Try a different one. | Yes |
| `HR-MEDIA-005` | An edited image could not be composited or encoded, or stayed above the 6 MB attachment cap after the quality ladder | 编辑结果保存失败，请重试；你的修改仍在屏幕上。 | Couldn't save the edited image. Retry — your edits are still on screen. | Yes |
| `HR-MEDIA-006` | The in-app gallery could not query MediaStore after photo access was granted | 无法读取手机图库，请重试。 | Couldn't read the photo gallery. Retry. | Yes |
| `HR-PERM-003` | Android blocks installation from this source | 需要允许安装未知应用，授权后请重试。 | Permission to install unknown apps is required. Grant it and retry. | Yes |
| `HR-PERM-004` | The in-app gallery has neither full nor user-selected photo access | 需要照片访问权限，请允许全部或部分照片。 | Photo access is required. Allow all or selected photos. | Yes |
| `HR-PERM-005` | The user did not grant Android microphone access for voice input | 需要麦克风权限，请在设置中允许后重试。 | Microphone access is required. Allow it in Settings and retry. | Yes (after permission) |
| `HR-PERM-006` | Browser microphone capture is denied, unsupported, or unavailable in this context | 无法使用麦克风，请检查浏览器权限或改用键盘。 | Can't use the microphone. Check browser permissions or use the keyboard. | Yes (after permission or browser change) |
| `HR-VOICE-001` | The configured Gateway speech route or recognition service is unavailable | 语音识别暂不可用，请稍后重试或改用键盘。 | Voice recognition is unavailable. Retry later or use the keyboard. | Yes |
| `HR-VOICE-002` | Recognition ended without a usable final result; any partial text is retained for review | 语音识别失败，请重试或改用键盘。 | Voice recognition failed. Retry or use the keyboard. | Yes |
| `HR-VOICE-003` | An established speech connection disconnected | 语音连接中断，请检查网络后重试或改用键盘。 | The voice connection was interrupted. Check your network and retry, or use the keyboard. | Yes |
| `HR-VOICE-004` | Final recognition timed out after recording stopped | 等待识别结果超时，请重试或改用键盘。 | The final recognition result timed out. Retry or use the keyboard. | Yes |
| `HR-VOICE-005` | Recognition completed without any recognized text | 没有识别到文字，请重试或改用键盘。 | No speech was recognized. Retry or use the keyboard. | Yes |
| `HR-VOICE-006` | Local recording storage is unavailable, full or failed; only confirmed saved audio may be retried | 无法完整保存录音，请检查设备存储。已保存的片段仍可转文字。 | The recording could not be saved completely. Check device storage. Saved audio can still be transcribed. | Yes |
| `HR-SESS-001` | Session no longer exists. The send path uses this terminal outcome only when durable lookup (`session.resume` → 4007) confirms the conversation is missing and it cannot safely be replaced. `session.reclaimed` only reclaims a live runtime; resume the original durable session first (HG-211). The bubble offers **no** retry | 会话不存在或已被删除。 | The conversation no longer exists or was deleted. | No |
| `HR-SESS-002` | Live session handle is stale | 会话连接已失效，正在重新挂接。 | The live conversation handle expired. Reattaching now. | Yes |
| `HR-SESS-003` | Project folder for a move/create no longer exists on the Mac (`session.workspace.move` 4017, or a derived project without a known path) | 项目文件夹在 Mac 上不存在，请重新加载项目后重试。 | The project folder no longer exists on the Mac. Reload projects and retry. | Yes |
| `HR-SESS-004` | Session is mid-turn, so its project cannot be changed (`session.workspace.move` 4009) | 会话正在运行，无法移动项目，请等待完成后重试。 | The conversation is running, so its project can't be changed. Wait for it to finish and retry. | Yes |
| `HR-SESS-005` | Unmapped failure moving a session to another project | 无法移动会话到该项目，请重试。 | Couldn't move the conversation to that project. Retry. | Yes |
| `HR-SESS-007` | A user message could not be submitted (`prompt.submit`/attachment upload raised, the bounded live-handle preparation timed out, or navigation cancelled preparation before submission); the bubble stays on screen as 未发送 with tap-to-retry and retains attachments. Cancellation or a response timeout after submission starts cannot prove non-delivery and stays pending for server reconciliation. Does **not** cover a missing durable conversation (`HR-SESS-001`) or another running client (`HR-SESS-013`) | 消息未发送，点按气泡重试。 | The message was not sent. Tap the bubble to retry. | Yes |
| `HR-SESS-006` | New session was requested in a project folder the Mac no longer has; the gateway created it in the default project instead | 项目文件夹在 Mac 上不存在，会话已建在默认项目。 | The project folder no longer exists on the Mac, so the conversation was created in the default project. | No |
| `HR-SESS-008` | Archiving a conversation failed (`PATCH /api/sessions/{id}` raised) from the chat screen or the sessions list; nothing was archived and the conversation stays where it was. Since HG-250 the sessions-list path surfaces failures at all — the list used to swallow them, and upstream Hermes ≥ 0.22.5 (2026-10-16) refusing the unfenced write made every archive a silent no-op | 无法归档会话，请重试。 | Couldn't archive the conversation. Retry. | Yes |
| `HR-SESS-009` | A project edit named an id the gateway no longer has (`projects.*` 5062) — usually deleted from the Mac since the list was fetched | 项目已不存在，请重新加载。 | That project no longer exists. Reload the list. | No |
| `HR-SESS-010` | The gateway rejected a project name or folder as invalid (`projects.*` 5063), e.g. an empty name | 项目名称无效，请换一个。 | That project name isn't valid. Try another. | No |
| `HR-SESS-011` | Unmapped failure creating, renaming or removing a project (`projects.*` 5061) | 无法保存项目改动，请重试。 | Couldn't save the project change. Retry. | Yes |
| `HR-SESS-012` | The Mac could not list a folder while picking a project directory (`GET /api/fs/list` returned an error, or the request failed) | 无法读取该文件夹，请换一个位置。 | Couldn't read that folder. Try another location. | Yes |
| `HR-SESS-013` | Another client already owns the conversation. A managed Hermes with the read-only `session.access` projection reports this on open/reconnect and the composer becomes read-only before a send; older Hermes versions still surface it when `prompt.submit` is refused with 4090. The conversation still exists and the conflict clears as soon as the other side finishes | 该会话正在另一个客户端上运行，请在那边结束后重试。 | This conversation is running on another client. Finish it there, then retry. | Yes |
| `HR-SESS-014` | Fetching another conversation's transcript failed while turning it into a Markdown attachment (「添加会话」, HG-38). Not `HR-SYNC-001`: nothing is out of sync and the open conversation is untouched — one conversation the user asked to reference could not be read. The conversations that did load still become attachments | 无法读取所选会话的内容，请重试。 | Couldn't read the selected conversation. Retry. | Yes |
| `HR-SESS-015` | A refused send restored after the app restarted (or after the chat screen was left and re-entered — the ViewModel dies either way), whose staged attachments cannot be read back. Since HG-208 the record points at each attachment's disk copy (`data/repository/UnsentStore.kt`: images through the media cache, ordinary files at their staged path), so a restore that reads them all replays the turn whole with its retry intact. This code is what remains when any listed copy is gone — a v1 record that never listed paths, or a cache entry size- or age-evicted since. Replaying the text alone would deliver less than the user meant, so the bubble keeps the words and names this instead of the generic `HR-SESS-007`, and the tap is withheld — a retry that silently drops the images is the kind of offer HG-29 ruled out. Its failure row does carry 撤回 (HG-162): discarding the restored turn outright is a real option, and it clears the persisted record so the next cold start does not put the bubble back | 附件已丢失，请重新选择附件后发送。 | The attachments are gone. Pick them again and send. | **No** |
| `HR-SESS-016` | The Mac's Hermes could not find its PDF rendering dependency, so a PDF attachment was refused (`pdf.attach` 5028). The binary (`pdftoppm`, from poppler-utils) may well be installed — upstream's wording means "not on my PATH", and the managed Hermes runs as a launchd agent whose PATH is the bare `/usr/bin:/bin:/usr/sbin:/sbin` (HG-58). Either way nothing about the conversation is wrong and retrying changes nothing until the Mac side is fixed, so the tap is withheld the way HG-29 requires | Mac 上的 Hermes 找不到 PDF 渲染依赖，无法附加 PDF。 | Hermes on the Mac can't find its PDF rendering dependency, so the PDF can't be attached. | **No** |
| `HR-SESS-017` | The Mac answered, but its answer was larger than the relay carries one frame in, so the Connector dropped it and synthesized a JSON-RPC `-32001` in its place (`connector/src/oversized-frame.ts`). What is oversized is the conversation, not the request: Hermes stores an attachment as a reference but re-inlines it as base64 on every read, so one 37-page PDF makes a `session.resume` answer 12.59 MiB and the whole transcript 26.3 MiB (HG-65). The next attempt is the same bytes and the total only grows, so the tap is withheld the way HG-29 requires. The conversation is still readable — history goes over the chunked REST path, which the frame ceiling does not apply to | 这个会话的内容太大，Mac 无法把它传过来，请开新会话继续。 | This conversation is too large for the Mac to send. Start a new one to continue. | **No** |
| `HR-SESS-018` | `session.create` was sent but its reply never arrived. This action carries no prompt, so an orphaned empty session is not a visible or durable conversation; the client renews its silent socket but does not automatically replay the request. On Android, an unbound local first-turn draft remains available for manual recovery with its original input | 新建会话未收到确认，连接正在恢复，请稍后重试。 | New conversation was not confirmed. The connection is recovering; try again shortly. | Yes (manual retry after reconnection) |
| `HR-SESS-019` | A delegated child reported `failed`, `timeout`, or `interrupted`. The compact status card withholds raw child error text; the user can ask for the task again in the parent composer | 子代理未完成，可在输入框重新说明任务。 | Subagent did not finish. Ask again in the composer. | Yes (new parent prompt) |
| `HR-SESS-020` | Withdraw/edit was requested after prompt or remote attachment staging RPC started, or its delivery cannot be proved. Keep the original bubble and reconcile authoritative history; never cancel/replay an ambiguous prompt | 消息已提交，正在确认投递结果，暂时无法撤回或替换。请稍后查看消息状态。 | The message was submitted and delivery is being checked. It cannot be withdrawn or replaced yet. Check its status shortly. | No (wait for delivery reconciliation) |
| `HR-SESS-021` | Restoring an unsent message would overwrite an existing composer draft or attachments. Preserve both and let the user send or clear the current draft first | 输入框已有草稿，请先发送或清空，再编辑或撤回这条消息。 | There is already a draft. Send or clear it before editing or withdrawing this message. | No (review current draft) |
| `HR-SESS-022` | A prompt submission may have reached Hermes but acknowledgement was lost (timeout, disconnect or cancellation). Persist unknown and query status; neither elapsed time nor matching text proves non-delivery or identity | 消息投递结果未知，请重新核对状态。暂时无法撤回或重发。 | Message delivery is unknown. Check its status; it cannot be withdrawn or resent yet. | No (status query only) |
| `HR-SESS-023` | Renaming a conversation from the sessions list failed (`PATCH /api/sessions/{id}` raised); the row keeps its previous title. Registered with HG-250, which gave the list's rename a failure surface for the first time | 无法重命名会话，请重试。 | Couldn't rename the conversation. Retry. | Yes |
| `HR-SESS-024` | Deleting a conversation from the sessions list failed (`DELETE /api/sessions/{id}` raised); the row stays on screen. Registered with HG-250, which gave the list's delete a failure surface for the first time | 无法删除会话，请重试。 | Couldn't delete the conversation. Retry. | Yes |
| `HR-SESS-025` | Archive/unarchive may have executed but its acknowledgement was lost or malformed and a fresh read did not confirm the requested state; no automatic write replay | 归档状态尚未确认，请刷新列表核对后再操作。 | The archive state is unconfirmed. Refresh the list before another action. | No (refresh/status read only) |
| `HR-SESS-026` | Archive/unarchive was explicitly refused, or another archive action for this target is still in progress; preserve its state and inspect redacted details | 当前无法更改归档状态，请查看详情并刷新列表。 | The archive state cannot be changed now. View details and refresh the list. | No (details/refresh) |
| `HR-SESS-027` | Rename/delete outcome is unconfirmed; never replay a destructive mutation automatically | 操作结果尚未确认，请刷新列表核对后再操作。 | The operation outcome is unconfirmed. Refresh the list before another action. | No (refresh/details) |
| `HR-SESS-028` | Rename/delete was refused or the same target has another write in progress | 当前无法更改会话，请查看详情并刷新列表。 | The session cannot be changed now. View details and refresh the list. | No (refresh/details) |
| `HR-SESS-029` | Creation or resume returned an unknown or different profile. Discard the live handle before sending. | 无法确认会话所属的身份，请检查 Mac 上的 Hermes 版本后重新打开会话。 | The conversation profile could not be confirmed. Check the Hermes version on your Mac and reopen the conversation. | No |
| `HR-SESS-030` | The client could not durably save a message and its attachments before taking ownership of delivery | 无法保存待发送消息，请检查本机存储后重试。 | Could not save the pending message. Check local storage and try again. | Yes |
| `HR-SESS-031` | Hermes explicitly refused deletion while the session was in use | 此会话仍在使用，暂时无法删除。 | This session is still in use and cannot be deleted yet. | No (refresh state, then confirm again) |
| `HR-SESS-032` | Pin state could not be confirmed, including unsupported backends | 无法确认置顶状态，请刷新列表并检查 Hermes 版本。 | Could not confirm pin status. Refresh the list and check your Hermes version. | No (refresh before another edit) |
| `HR-SESS-033` | Local import dismissal could not be saved | 无法保存导入进度，重启后可能再次提示。 | Could not save import progress. You may be prompted again after restart. | No (check local storage) |
| `HR-CLARIFY-001` | Clarify answer arrived after the request expired server-side. f159e581: `clarify.respond` answers `expired`. Newer Hermes: `clarify.lock` / `request.answer` answer `expired` — the request timed out, the run was interrupted, or another surface answered it first (that last case sends no `request.cancel`, so only the answer can reveal it) | 这个提问已失效，agent 没有收到这次回答，请在输入框直接说明你的选择。 | The clarify question expired before the answer arrived; tell the agent your choice in the composer. | No |
| `HR-APPROVAL-001` | An approve/deny reached a request Hermes had already timed out and decided for itself. `approval.respond` returns nothing, so this is inferred: the run was confirmed over and its terminal predates the answer | 这次审批没有送达，Hermes 已按超时自行处置了这条命令，请在输入框重新说明。 | The approval didn't reach the agent — Hermes had already timed out and decided on its own. Ask again in the composer. | No |
| `HR-APPROVAL-002` | The conversation is waiting on an approval whose request did not survive the app restart. An approval carries no id and `approval.respond` addresses only the session, so a card rebuilt from a local snapshot could approve a command the user never saw; it is deliberately not restored. Not shown when a newer Hermes hands the open approval back in `session.resume`'s `open_requests`, because then the card is restored by Hermes itself | 这条会话在等你确认，但那次审批请求没能在 App 重启后保留下来，这里无法再批准它，请在输入框直接说明你的决定。 | This conversation is waiting for your approval, but the request didn't survive the app restart, so it can't be approved from here. Tell the agent your decision in the composer. | No |
| `HR-APPROVAL-003` | An approve/deny for a server→client approval request (newer Hermes) reached a request that was no longer open: `request.answer` answered `expired` because it timed out, the run was stopped, or another surface (desktop, another phone) answered first. Unlike `HR-APPROVAL-001` this is reported by Hermes, not inferred, and it does not claim who decided | 这次审批没有送达：这条审批已不再等待回答（可能已超时、运行已停止，或已在其他设备上处理）。如仍需要，请在输入框重新说明。 | This approval didn't reach the agent: the request was no longer waiting (it may have timed out, the run stopped, or it was answered on another device). If you still want it, say so in the composer. | No |
| `HR-SYNC-001` | Final history reconciliation failed | 无法同步完整会话内容，请重试。 | Couldn't synchronize the complete conversation. Retry. | Yes |
| `HR-SYNC-002` | Run stopped without a confirmed terminal state (Relay observed `run.interrupted`/`run.unknown`, or the phone marked it interrupted) | 任务停止了，但没有确认完成，请打开会话检查。 | The task stopped without a confirmed completion. Open the conversation to check. | No (open the conversation) |
| `HR-SYNC-003` | The Mac's Hermes answered the transcript request with a 5xx. The conversation and the connection are both fine; the failure is inside Hermes, and the relay forwarded it faithfully (its own log reads `outcome=streamed`). Retrying repeats it, so the tap is withheld and the copy points at the Mac. Registered after 2026-09-19, when a schema drift made every affected transcript 500 and the phone said only `HR-RPC-001` — two hours went into a cause the status code would have named | Mac 上的 Hermes 返回了错误，请检查 Mac 端。 | Hermes on the Mac returned an error. Check the Mac. | **No** |
| `HR-SYNC-004` | The transcript arrived but could not be parsed — a shape this build does not understand. Distinct from a 5xx (the Mac is fine) and from a dropped connection (the bytes arrived). Retrying cannot help, because the same bytes parse the same way; the app has to be updated. The 2026-09-18 content-block arrays were this, and they read as a generic failure until `MessageContentSerializer` landed | 无法解析会话内容，请更新 App。 | This conversation could not be read. Update the app. | **No** |
| `HR-SYNC-005` | The Connector could not safely parse a bounded opt-in history page, or the requested full row could not be found within the bounded neighboring pages after offsets shifted. The folded content stays available for retry; no partial text is silently offered as full text | 无法读取折叠内容，请重试。 | Couldn't load the folded content. Retry. | Yes |
| `HR-SYNC-006` | Account profile field CAS failed; never silently rebase an offline edit. Refresh, review the current value, then explicitly save again with a new operation | 资料已在其他设备更新，请刷新后重新确认修改。 | Your profile changed on another device. Refresh and confirm your edit again. | No (refresh and review) |
| `HR-SYNC-007` | The account-profile cursor or operation lease expired, was tampered with, belongs to another account, or points beyond the current snapshot. Fetch a new snapshot; do not replay an expired operation | 同步记录已失效，请刷新资料后重试。 | This sync record is no longer valid. Refresh your profile and try again. | No (refresh) |
| `HR-SYNC-008` | Account-profile sync display name is empty, over 40 UTF-16 units, or contains controls. Never echo rejected text in diagnostics | 无法保存名字，请使用 1–40 个字符后重试。 | Couldn't save that name. Use 1–40 characters and try again. | No (edit name) |
| `HR-SYNC-009` | Account-profile sync avatar is empty, over 4 MB, unsupported, or its signature disagrees with its declared type. Never log image bytes | 无法保存头像，请选择不超过 4 MB 的 PNG、JPEG 或 WebP 图片。 | Couldn't save that avatar. Choose a PNG, JPEG or WebP image up to 4 MB. | No (choose image) |
| `HR-SYNC-010` | Another account-profile edit is pending durable delivery. Wait for it to finish before editing again | 资料修改仍在等待同步，请联网后重试。 | A profile edit is waiting to sync. Connect to the network and try again. | No (wait for sync) |
| `HR-SYNC-011` | The browser could not durably store an account-profile edit (storage denied/full). No network mutation is sent | 无法保存待同步修改，请检查浏览器存储空间后重试。 | Couldn't store the pending edit. Check browser storage and try again. | Yes |
| `HR-SYNC-012` | Model preference field CAS conflict. The pending choice is preserved; use the cloud value or explicitly apply the local choice with a new operation | 模型偏好已在其他设备更新，请选择保留云端值或重新应用本机选择。 | Model preferences changed on another device. Keep the cloud value or apply your local choice again. | No (review conflict) |
| `HR-SYNC-013` | Model-sync cursor/write lease invalid, expired, wrong account/installation/login session, or beyond the retained log. Refresh the snapshot; never silently renew an expired pending operation | 模型同步记录已失效，请刷新并确认待同步选择。 | This model-sync record expired. Refresh and review your pending choices. | No (refresh and review) |
| `HR-SYNC-014` | Invalid model tuple, reasoning enum, revision or operation shape. Do not echo model identifiers or rejected values in diagnostics | 无法保存此模型偏好，请检查选择后重试。 | Couldn't save this model preference. Check your choice and try again. | No (edit choice) |
| `HR-SYNC-015` | Account model preferences reached the 500 active-model quota or the bounded cancellation-marker/replay budget. Existing preferences and local pending data remain intact | 模型偏好存储已达上限，本机待同步选择仍保留。 | Model preference storage is full. Your pending local choices are retained. | No (review preferences) |
| `HR-SYNC-016` | Another durable operation for the same model field is pending. Other fields remain editable | 此模型偏好仍在等待同步，请联网后重试。 | This model preference is waiting to sync. Connect to the network and try again. | No (wait for sync) |
| `HR-SYNC-017` | Model-sync cache/outbox could not commit durably. No mutation is sent and no optimistic change is shown | 无法保存待同步模型偏好，请检查本机存储后重试。 | Couldn't store the pending model preference. Check local storage and try again. | Yes |
| `HR-PERM-001` | Camera permission denied | 相机权限未开启，请前往系统设置允许。 | Camera permission is disabled. Allow it in system settings. | Yes |
| `HR-PERM-002` | Notification permission denied | 通知权限未开启，后台任务可能无法及时提醒。 | Notifications are disabled, so background alerts may be delayed. | Yes |
| `HR-NOTIF-001` | A notification action (approve/deny/reply/choice) could not be delivered to the gateway | 通知操作未能发送，请重试。 | The notification action couldn't be sent. Try again. | Yes |
| `HR-NOTIF-002` | Registering this phone's FCM push token with the Relay failed (HG-94): the token could not be obtained from Firebase — including a `getToken` that has not completed within 30 s, which is what an app excluded from the VPN in mainland China sees (HG-102; the diagnostic says `stage=fcm_token`) — the capability check or `PUT /v2/installations/current/push-registration` failed with a network error or a non-2xx other than 404/405/501 (those mean the Gateway has no push and are shown as 「未配置」, not as this code). Nothing is lost — the 15-minute periodic sync and the foreground socket keep delivering, only more slowly. Shown on the notification settings 「实时推送」 row with Retry; the FCM token never appears in the message or the diagnostic | 实时推送注册失败，暂用定时同步，请重试。 | Real-time push registration failed; using periodic sync for now. Retry. | Yes |
| `HR-LINK-001` | A link in app content (an assistant answer, a setup guide link) could not be handed to any app (no browser or handler installed, or the launch was refused). The link is copied to the clipboard so it can still be used | 没有能打开链接的应用，链接已复制。 | No app can open this link. It was copied to the clipboard. | No (paste the link elsewhere) |
| `HR-LINK-002` | A link in app content is not an openable web address: its scheme is outside the http/https/mailto/tel allowlist, or it has no scheme at all (a relative or anchor-only target). Refused before reaching the system, so a crafted `intent:`/`file:` target cannot launch anything | 这个链接无法打开。 | This link can't be opened. | No |
| `HR-SEARCH-001` | Gateway message search (`/api/sessions/search`) failed: transport error, non-2xx response, or unparseable body. The title matches on the search screen stay; only the message section shows the error with Retry | 消息搜索失败，请重试。 | Message search failed. Retry. | Yes |
| `HR-CRON-001` | A scheduled job ran successfully but its output never reached the target channel (Hermes reports `last_status = delivery_failed`; the cause is in `last_delivery_error` and `last_error` is null). The job itself did not fail, so the recovery is on the channel, not the job | 任务运行成功，但结果没能送到目标渠道。 | The task ran successfully, but its result could not be delivered to the target channel. | Yes |
| `HR-CRON-002` | A scheduled job's own last run failed (Hermes reports `last_status = error`/`failed` and puts the cause in `last_error`). The opposite of `HR-CRON-001`: the job is what broke, so the fix is the job — its prompt, its schedule, or whatever it calls — not the channel. The detail screen labelled this case `HR-RPC-001` until 2026-09-12, a transport code that said nothing about a schedule | 任务上次运行失败，请查看详情。 | The task's last run failed. Check the details. | Yes |
| `HR-CRON-003` | An action on a scheduled job was refused or could not be sent: `POST /api/cron/jobs/{id}/{pause\|resume\|trigger}` returned a non-2xx the client cannot map to a stable code, or the request never completed. Distinct from `HR-CRON-002`, which is about a run that ALREADY happened — this one is about the tap the user just made. When the server does send a stable code, that code is shown instead of this one. **A timeout or trigger HTTP 409 is not by itself this code**: 「立即运行」 runs the job synchronously upstream (`docs/HERMES_CONTRACT.md` §7c), so a job slower than the REST timeout times out while running, while a concurrent scheduler can acquire `fire_claim` before the tap. The client re-reads the job and, when `fire_claim` is held or `last_run_at` has moved, reports 「已触发，正在后台运行」 instead — this code is left for an uncertain response with no run behind it | 操作没有成功，请查看详情后重试。 | The action didn't go through. Review the details and retry. | Depends |
| `HR-MSG-001` | The messaging channel list could not be loaded (`GET /api/messaging/platforms` raised or returned non-2xx) | 无法加载消息渠道，请重试。 | Couldn't load messaging channels. Retry. | Yes |
| `HR-MSG-002` | Saving a channel's credentials or enabled flag failed (`PUT /api/messaging/platforms/{id}`) | 渠道设置未能保存，请重试。 | The channel settings couldn't be saved. Retry. | Yes |
| `HR-MSG-003` | Enabling the channel would break a multiplexed gateway because another profile already owns its listener (server returns 409) | 该渠道已被另一个身份占用，同一个渠道不能同时启用两次。 | Another profile already owns this channel; it can't be enabled twice at once. | No |
| `HR-MSG-004` | Hermes reports the platform as `startup_failed`: it is configured and enabled, but its adapter did not come up. The technical cause is the server's `error_message`, kept behind a details toggle | 这个渠道没能连上，请检查设置。 | This channel didn't connect. Check its setup. | No (fix the setup) |
| `HR-MSG-005` | Restarting the gateway failed (`POST /api/gateway/restart`), so channels saved as `pending_restart` stay disconnected | 网关重启失败，请重试。 | The gateway restart failed. Retry. | Yes |
| `HR-FEEDBACK-001` | The build carries no MissionGo endpoint/token, so the SDK was never initialized (a fresh clone, another machine, ordinary CI). Entry points are hidden in this state; the code exists for the boundary that is reached anyway | 这个版本没有开启反馈功能。 | Feedback is not enabled in this build. | No |
| `HR-FEEDBACK-002` | Submitting a report failed for any other reason — network, an unparseable response, an expired local draft, or a server code we do not special-case. Retryability comes from the SDK, which reports what it used for its own retries, rather than from a local table of codes | 反馈没有提交成功，请重试。 | The feedback wasn't submitted. Retry. | Depends (as reported) |
| `HR-FEEDBACK-003` | The feedback service refused the report's credentials (`http_401` / `http_403`): the SDK token was revoked, mistyped, or belongs to another product. Retrying cannot help; the build has to be fixed | 反馈服务拒绝了这次提交，请联系开发者。 | The feedback service rejected this report. Contact the developer. | No |
| `HR-FEEDBACK-004` | The feedback service applied its per-token rate limit (`http_429`) | 反馈提交过于频繁，请稍后再试。 | Too many reports just now. Try again shortly. | Yes |
| `HR-MSG-006` | **RETIRED (HG-34, 2026-09-12): the 转到消息渠道 handoff feature was deleted, so nothing in this repo emits this code any more. The number stays allocated and must never be reused.** Handoff refused because the conversation is mid-turn (gateway 4009). The move is queued only between turns, so the fix is to wait rather than retry immediately | 会话正在运行，等这一轮结束再转。 | The conversation is mid-turn. Wait for it to finish, then move it. | Yes (after the turn) |
| `HR-MSG-007` | **RETIRED (HG-34, 2026-09-12): the 转到消息渠道 handoff feature was deleted, so nothing in this repo emits this code any more. The number stays allocated and must never be reused.** Handoff refused because the destination channel is not enabled in the gateway (4025) | 这个渠道没有启用，先在消息渠道里开启。 | That channel isn't enabled. Turn it on under Messaging first. | No |
| `HR-MSG-008` | **RETIRED (HG-34, 2026-09-12): the 转到消息渠道 handoff feature was deleted, so nothing in this repo emits this code any more. The number stays allocated and must never be reused.** Handoff refused because the destination channel has no home channel (4026); scheduled delivery to it fails for the same reason | 这个渠道还没设默认投递落点，要先在目标聊天里用 /sethome 设置。 | That channel has no delivery target yet. Set one with /sethome in the destination chat. | No |
| `HR-MSG-009` | **RETIRED (HG-34, 2026-09-12): the 转到消息渠道 handoff feature was deleted, so nothing in this repo emits this code any more. The number stays allocated and must never be reused.** Handoff refused because one is already in flight for this conversation (4027) | 已经有一次转移在进行，稍后再试。 | A move is already in flight. Try again shortly. | Yes |
| `HR-UNKNOWN-001` | Unmapped boundary failure | 出现未知错误，请复制诊断信息协助定位。 | An unknown error occurred. Copy diagnostics to help investigate. | Depends |


### Connection and diagnosis: what each code points at (HG-152)

A user who cannot connect should be able to tell **which link** failed — the phone's network, the
Relay, the Mac, or Hermes on the Mac — instead of only being told "can't connect, retry". The
diagnosis (Android `ConnectionDiagnostics`, then `GatewayHealthMonitor`) already distinguishes these
cases; this table records the mapping so the copy stays tied to the evidence that produced it.

The rule from `docs/DESIGN.md` §5.11 (HG-139) still holds: **name a link only when the evidence
points at one.** When the bounded checks disagree, the copy must not guess between the phone and the
server.

| Code | Diagnosis behind it | Link it names | Recovery offered |
|---|---|---|---|
| `HR-CONN-001` | No usable network **and** the probe failed | the phone's network | check Wi-Fi/mobile data; reconnects by itself |
| `HR-CONN-002` | WebSocket failed, bounded diagnosis reached no verdict | none — says the cause is undetermined | retry |
| `HR-CONN-003` | `gateway.ready` timed out | the Relay↔Mac handshake | retry |
| `HR-CONN-004` | Connection dropped mid-operation | none; a self-healing progress state | automatic reconnect |
| `HR-CONN-005` | Relay reachable, Mac Connector offline | the Mac | open Hermes Go on the Mac |
| `HR-CONN-006` | Device known, its Hermes service unreachable | Hermes on the Mac | check Hermes on the Mac |
| `HR-CONN-007` | Repeated accept-then-drop | the connection, with the Mac as the place to look | retry, or check the Mac |
| `HR-CONN-008` | Hostname resolution fails | the phone's network / the address | switch Wi-Fi or mobile data |
| `HR-CONN-009` | Connect fails or times out, no stronger verdict | none — either side is possible | switch Wi-Fi or mobile data |
| `HR-CONN-010` | Public entry answers, the Relay health/status route fails | the Relay | try again later |
| `HR-CONN-012` | Secure connection could not be established | none | switch network and retry |
| `HR-CONN-011` | Checks disagree | none — the copy says so explicitly | automatic retry already happened |
| `HR-COMPAT-001/002/003` | Connector contract check against the Mac's own Hermes | Hermes on the Mac (version / interfaces) | update Hermes GO or Hermes |

One copy, one place. These sentences live in `android/.../ui/localization/AppErrorLocalization.kt`;
the health strip, the health sheet, the startup failure page, the chat banner and the account-device
error text all resolve them from there (`localizedSummary`, `localizedSummaryForValue`,
`localizedShortLabel`). Before HG-152 the same sentence was typed in four files and had already
drifted — `HR-CONN-002` read "将自动重试" in this registry while the app said "请重试". Changing a
connection code means changing its registry row and its `AppErrorCode` entry; the surfaces follow.

Not in this pass: the connection-settings "test connection" feedback
(`ui/settings/ConnectionSettingsViewModel.kt`) keeps its own shorter, action-specific lines. It is
per-action feedback on the settings screen the user is already editing, not a registered failure
surface, and it names the code inline.

### Artifact download failures (decision 2026-09-05)

`HR-FILE-001` means an *outgoing* attachment the user picked could not be read. It must not be
reused for an *incoming* artifact Hermes delivered — that reversed the direction of the reported
problem. Downloads now map onto `HR-FILE-003`–`HR-FILE-007` at the boundary
(`data/error/ArtifactErrors.kt`), which keeps a permission problem distinguishable from a transfer
problem and from "this phone has no viewer".

The Connector logs every rejected `GET /api/files` with its status and reason. It deliberately logs
only the requested path's extension and length: a refused download previously left no trace on
either side, so diagnosing one meant reading `FILES_ROOT` by hand, while logging the path itself
would put the Mac's directory layout into shipped diagnostics.

## Implementation and review checklist

For every new or changed failure path:

- Reuse the correct registered code or allocate and document a new one.
- Provide Chinese and English summaries and explanations.
- Decide retryability and recovery action explicitly.
- Preserve a sanitized technical cause and operation stage.
- Render the same semantics consistently in UI and notifications.
- Test mapping, localization, actions, serialization where relevant, and redaction.
- Verify that reconnect/retry progress is not incorrectly presented as a terminal error.
- Include the affected error codes in the change summary and release notes when user behavior changes.

Legacy unstructured errors should be migrated by subsystem. Do not perform blind global string
replacement: map each failure at its owning boundary so codes remain meaningful and testable.

### Official website (HG-200)

Website errors contain only the code, localized copy, retryability, recovery action and a fixed
operation stage. Exceptions, request bodies, invitation codes and cookies are never serialized.
The website gate authorizes website downloads only; it does not authorize a client or Web session.

| Code | Condition / recovery | Chinese | English | Retryable |
|---|---|---|---|---|
| `HR-SITE-001` | Invalid invitation; ask the administrator for a valid code | 邀请码不正确，请向管理员确认后重新输入。 | Incorrect invitation code. Confirm it with the administrator and enter it again. | No |
| `HR-SITE-002` | Attempt limit; wait for Retry-After, then retry | 尝试次数过多，请稍后再试。 | Too many attempts. Please try again later. | Yes |
| `HR-SITE-003` | Missing/expired download session; enter invitation again | 下载资格已过期，请重新验证邀请码。 | Download access has expired. Verify your invitation code again. | No |
| `HR-SITE-004` | Release index unavailable/invalid; reload release information | 暂时无法获取版本信息，请稍后刷新。 | Release information is unavailable. Refresh later. | Yes |
| `HR-SITE-005` | Invalid request/origin/path; return to the download page | 请求无法处理，请返回下载页重新操作。 | This request couldn't be processed. Return to Downloads and try again. | No |
| `HR-SITE-006` | Unexpected website failure; retry without exposing cause | 官网暂时无法处理请求，请稍后再试。 | The website couldn't process this request. Please try again later. | Yes |
| `HR-SITE-007` | Browser network failure; check connection and submit again | 网络连接失败，请检查网络后重试。 | Couldn't connect. Check your network and try again. | Yes |
| `HR-SITE-008` | Invalid website configuration/listener; administrator checks protected config | 官网配置无效，请联系管理员检查配置。 | Website configuration is invalid. Ask the administrator to check the configuration. | No |

### Offline table charts (HG-192)

| Code | Condition and recovery | Chinese | English | Retryable |
|---|---|---|---|---|
| `HR-CHART-001` | The fixed offline chart renderer failed to load/render or its process exited. Keep the original table; Retry creates a fresh isolated renderer. No message HTML is executed. | 图表暂时无法显示，请重试或查看原始表格。 | The chart couldn't be displayed. Retry or view the original table. | Yes |
| `HR-CHART-002` | Local chart preferences/state could not be read or saved. Keep the current view and source table; retry the save. No cross-client sync is attempted. | 无法读取或保存图表设置，请重试；原始表格仍可查看。 | Couldn't read or save chart settings. Retry; the original table remains available. | Yes |
| `HR-CHART-003` | A requested filter extends beyond the source table. Recovery: reset the local filter or prepare a fresh-data question for the user to review and send. This is not a network request. | 所需范围超出原表，请准备重新取数提问并检查后发送。 | The requested range exceeds the table. Prepare a new-data question, review it, then send. | No |

Unsuitable data, ambiguous columns and duplicate dimensions are explanatory empty states, not renderer failures. They never replace the original table. Technical diagnostics contain codes/stages only; table contents and credentials are excluded.

### Inline previews (`::preview{file="…"}`, docs/DESIGN.md §5.23)

Fetching the page reuses the artifact download codes at the same boundary
(`artifactDownloadError`, stage `inline_preview`): `HR-FILE-003` outside the Mac's allowed folders,
`HR-FILE-005` gone from the Mac (seven of the thirteen files previewed in production had already
been deleted when this shipped), `HR-FILE-006` transfer failure. Only the frame itself has codes of
its own. Both are shown in the card's place with Retry where retryable — never as a toast, because
cards load as they scroll into view and a toast per card would be a storm.

| Code | Condition and recovery | Chinese | English | Retryable |
|---|---|---|---|---|
| `HR-PREVIEW-001` | The isolated preview WebView could not render the page: its document failed to load, `load` never arrived within 10 s, or the renderer process exited. Retry builds a fresh WebView from the page already fetched; Share hands the file to another app | 网页预览暂时无法显示，请重试，或分享文件后用其他应用打开。 | The preview couldn't be displayed. Retry, or share the file to open it in another app. | Yes |
| `HR-PREVIEW-002` | The page is larger than the 16 MiB a frame loads (upstream's `REMOTE_HTML_PREVIEW_MAX_BYTES`), or the Mac answered 413 for it. Nothing is loaded; Share still offers the file | 网页文件超过 16 MB，无法在聊天中预览。可以分享文件后用其他应用打开。 | The page is larger than 16 MB, so it can't be previewed in the chat. Share the file to open it in another app. | No |

Diagnostics carry the code, stage and a short cause (`renderer crashed`, `load timed out`,
`document error -6`); never the page's contents or its path.

Only Android produces these codes today. The Desktop menu-bar app renders no conversation, so it has
no card to fail. The Web app still shows the directive as text; when it renders §5.23 cards it reuses
both codes for the same conditions rather than registering its own.


HG-224 uses the existing retryable `HR-SYNC-001` when an older-history page cannot be joined to
its held boundary after bounded reads. The shown transcript remains; retry resynchronizes the
latest page before paging again. Diagnostics contain only the fixed boundary-failure explanation,
not message text, row IDs, profile/device identifiers or credentials. The registered Chinese/English
summary and meaning are unchanged; no new error code is allocated.

## Desktop account-only recovery (2026-10-24)

Desktop no longer offers a legacy-connection recovery action. For disabled email/account/binding
capabilities and missing account configuration, its localized recovery points to settings or an
updated, correctly configured Desktop. The underlying registered error meanings and other clients
are unchanged. Desktop no longer emits the removed App Token and v1 pairing validation errors;
those published IDs remain reserved and must not be reassigned.

### Desktop repair clarification — 2026-10-24

HR-MIGRATE-020 retains its preflight-blocked meaning. Desktop distinguishes unsupported local
runtime reasons and incomplete dependencies from missing Desktop records, account mismatch,
port occupancy and unknown services. Present the actionable reason on Overview and Diagnostics;
raw causes remain redacted in details. Profiles alone no longer emit HR-MIGRATE-008 or block repair.
No error IDs, wire payloads or Android/Web/Cloud behavior change.

## HG-240 · 实例模型偏好

| Code | Meaning | 中文 | English | Retryable |
|---|---|---|---|---|
| `HR-MODEL-001` | Instance preference transport, storage or protocol failure | 无法同步此 Mac 的模型偏好，请联网后重试。 | Couldn’t sync this Mac’s model preferences. Connect and retry. | Yes |
| `HR-MODEL-002` | Instance identity or field revision conflict | 模型偏好已在其他客户端更新，请刷新后重新选择。 | Model preferences changed on another client. Refresh and choose again. | No |
| `HR-MODEL-003` | Only the device owner may mutate instance preferences | 共享访客不能修改设备主人的模型偏好。 | Shared guests can’t change the device owner’s model preferences. | No |
| `HR-MODEL-004` | Android new-chat profile default model could not be read or was missing/invalid. Retry the read in the model picker; never guess a model or change the Mac default. | 无法读取当前角色的默认模型，请重试。 | Couldn't read this role's default model. Retry. | Yes |
| `HR-MODEL-005` | Explicit first-turn model could not be verified before submission | 未能确认所选模型，消息未发送。请核对模型后重试。 | Selected model not verified. Message not sent. Check the model and retry. | Yes, manual only |

001 covers transport/storage/protocol failures, 002 covers field CAS or instance identity conflicts, 003 is the Gateway-enforced owner-only mutation boundary. Diagnostics never include preference payloads or credentials. A 404/405 capability absence uses an explicit legacy-mode notice, not a sync-success claim.

## HG-243 · Android 视频批注

| Code | Meaning and recovery | 中文 | English | Retryable |
|---|---|---|---|---|
| `HR-ANNOT-001` | Local annotation read/write failed. Retry the failed operation; retain edits and never overwrite an unreadable document with an empty one. | 无法读取或保存视频批注，请重试；当前编辑仍保留。 | Couldn't read or save video notes. Retry; current edits are retained. | Yes |
| `HR-ANNOT-002` | Markdown file export or staging failed. Retry Save/Attach; retain notes and existing composer content. | 无法导出批注文件，请重试；批注和会话草稿仍保留。 | Couldn't export video notes. Retry; notes and the conversation draft are retained. | Yes |
| `HR-ANNOT-003` | Invalid time, interval, empty note or annotation limit. Correct the note before saving. | 请填写有效时间和批注；片段结束须晚于开始且不超过视频时长。 | Enter a valid time and note. The end must follow the start and stay within the video duration. | No |
| `HR-ANNOT-004` | The original composer's attachment slots are full. Return to the chat, remove an attachment, then attach the notes again. | 原会话附件已满，请先移除一个附件，再加入批注文件。 | The original chat's attachments are full. Remove an attachment, then attach the notes again. | No |

These are Android-local codes; no Gateway, Connector, Desktop or Web contract changes. Diagnostics
contain only a fixed operation stage and exception class, never note text, paths or account identifiers.

### HG-292 · Online transcript links
| Code | Condition | 中文 | English | Retry |
|---|---|---|---|---|
| HR-SNAPSHOT-001 | Preparation, transport or storage failure | 无法完成分享操作，请重试。 | Sharing failed. Please retry. | Yes |
| HR-SNAPSHOT-002 | Missing history | 对话记录不完整，请刷新后重试。 | Incomplete history. Refresh and retry. | Yes |
| HR-SNAPSHOT-003 | Missing image | 图片无法加载，请重试或关闭图片。 | Retry or exclude unavailable images. | Yes |
| HR-SNAPSHOT-004 | Capacity | 分享容量不足，请减少图片或清理分享。 | Reduce images or remove old shares. | No |
| HR-SNAPSHOT-005 | Missing, revoked or unauthorized | 分享不存在或无权访问。 | Share unavailable or access denied. | No |
| HR-SNAPSHOT-006 | Invalid or sensitive content | 内容敏感或格式不支持，请检查后再分享。 | Review sensitive or unsupported content. | No |
| HR-SNAPSHOT-008 | Owner check | 请登录并使用自己的设备，确认服务支持网页分享。 | Sign in, use your own device and check that link sharing is supported. | No |
| HR-SNAPSHOT-007 | System handoff | 无法打开，请复制链接。 | Unable to open. Copy the link instead. | No |
