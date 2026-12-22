# Hermes Go Desktop design contract

## 外部 Dashboard 与源码并存

概览和本机 Hermes 卡片将已核验的外部版本标为“Dashboard 安装版本”和“外部管理”。以中性说明列出源码版本、托管服务版本待确认和更新方式。服务健康时不显示通用安装告警，故障与过期状态仍独立显示。混合安装隐藏 Hermes 升级卡，保留打开和诊断入口。

## HG-269：本机存活探测

日常刷新使用轻量存活接口，旧版 Hermes 缺少该接口时沿用状态接口。本机可达、托管认证和云端手机访问分别显示各自的结果。本机存活探测失败沿用 HR-CONN-006，详情保留检查阶段与原因。

## HG-258：更新发现与安装结果

手动检查在概览、菜单和设置使用同一结果窗口，分别显示应用与后台组件的检查状态、目标和安装前提。一源失败不遮蔽另一源；未配置、未检查、无法确认安装与已是最新不能互换。公开发现不依赖登录，安装仍需原账户、绑定和能力校验。同版修复独立确认，正常更新不自动降级或覆盖同版。更新替换后显示持久结果，只有精确新版启动确认才能清理备份；失败保留备份，恢复需明确确认，不以启动命令成功代替运行成功。沿用语义颜色、原生 sheet、诊断错误码和折叠详情。

## 2026-10-30：重连入口与停止进程的自动恢复

概览 Desktop 卡片直接显示“重新连接”，诊断页在检查结果之前固定显示“重新连接这台 Mac”；入口不再依赖失败行是否展开或账号页当前选择哪台设备。动作始终核对本机已提交安装的原账号/绑定，仍通过现有确认框执行手动重连。尚未满足本机认证或身份条件时保留可见入口并禁用；结构性损坏仍走“修复 Desktop”。

启动时先刷新本机证据并尝试恢复已停止的原 Connector，再检查应用更新；运行期间同样监测退出。仅明确的 stopped 状态可自动恢复；验证私有文件、原凭据、原绑定、启动参数与本机认证，取得迁移操作锁后再次核对，仅 kickstart 原启动项，不终止进程、不改写安装或重启 Hermes。未知状态、已撤销/不匹配身份、文件缺失或未完成修复保持人工处理。每次应用会话最多三次自动尝试，间隔至少 60 秒，成功或手动恢复成功后重置；需新云端健康时间戳且进程运行才报成功。

自动恢复的执行/成功/失败信息内联展示，不弹进度窗口。后台状态按真实进程判断；仅加载启动项不能显示“正在运行”。更新或服务确认框展示时收起进度窗口，确认执行后再展示进度；更新刚开始准备时不显示“连接设置已取消”。

## 2026-10-28：旧版官方启动项识别

旧版 AppleScript 包装指向受支持安装时，沿用正常版本与状态展示，不要求用户转换启动方式。未知包装沿用“查看检测原因”，无新增界面和错误码。只有完成机器上的实际识别后才能声称设备问题已解决。

## 2026-10-27：官方启动包装的安装识别

官方 osascript 包装且实际目标属于标准安装时，使用现有版本与可用性展示，不再因包装程序位于 `/usr/bin` 显示升级受限。其他安装条件仍分别检查；无法解析的包装保留 HR-MIGRATE-008 与“查看检测原因”，详情只说明目标未确认，不展示脚本正文。没有新增界面或操作。

## 2026-10-27：可收起的操作进度窗口

具体操作名与执行状态分别展示，不能将等待用户确认、清理待处理和安装执行统称“正在处理”。进度使用独立 NSPanel，与执行前确认 sheet 分离；关闭/收起不会取消任务，底部常驻入口重新打开同一个任务。阶段变化、耗时和最近进展持续更新；收到真实字节统计才显示下载量/速度，不绘制估算百分比。45 秒无新进展显示中性提示；阶段及脱敏近期记录可用于诊断，不把历史日志当成当前任务结果。执行中可进入诊断，其他受互斥保护的操作保持原规则。失败沿用原有错误码及恢复入口；完成/取消/待清理/交接安装不可混为同一成功状态。窗口收起后终态再次展示结果，等待确认不另抢焦点。

服务探测与安装识别分开：探测通过但安装不受支持时总体为“服务可用，升级受限”，本机验证仍为绿色“已通过”；下方说明自动升级受限与 HR-MIGRATE-008，检测原因折叠。真实版本缺失显示“版本未识别”，管理方式“由 Desktop 管理”不充当版本号。


## 2026-10-27：登录设备包括 WebApp（0.2.47 / build 50）

账号面板把“登录设备 · 手机”改为“登录设备”，计数为登录记录数。手机用手机图标及“手机 App”，浏览器用地球图标及“WebApp · 浏览器”；显示已有名称、登录状态、最近活动，长文字允许换行，按钮保持单行。不同浏览器各算一条记录，Mac 不在本列表重复展示。

统一操作“撤销登录”，弹窗说明只撤销选中 App/浏览器登录，发送账号邮箱验证码后“验证并撤销登录”。不支持浏览器撤销的旧服务器保留可见记录和禁用按钮，并就地提示“服务器更新后可在此撤销登录”。正在提交、当前安装或已撤销记录不能重复撤销。空态明确涵盖手机 App 和 WebApp。


## 2026-10-27：升级下载、实际进度和阶段重试（0.2.46 / build 49）

本轮只改稳定版升级的下载、进度、手动重试。升级程序下载与子进程统一读取本机手动 HTTP/HTTPS 代理；显式环境代理优先且大小写归一，回环地址始终绕过。Git 对官方仓库使用进程内 HTTPS 重写覆盖，Node 原生 fetch 启用环境代理，旧 Electron 下载器也接收代理参数；不改用户 Git、系统网络或上游源码。PAC 仍只由 URLSession 处理，SOCKS-only 不保证 Node 下载代理，页面明确说明，未添加代理服务/镜像。

升级卡片显示下载网络、脚本真实字节/总量/平均速度、Git 实际接收字节/报告速度，以及识别出的 Python、Node、Electron、构建与打包子步骤。Git 对象百分比不当成字节百分比；管道中的回车进度即时交付。速度超过 5 秒未更新即隐藏；45 秒无输出仅提示无法据此判断卡住。没有数据的依赖阶段继续显示步骤和耗时，不生成百分比或 ETA。

同一 Desktop 会话内记录官方成功阶段。手动重试重新获取同一提交的安装器、读取当前代理，并核对脚本摘要、目标、checkout 身份和各阶段文件结果；只跳过连续有效的成功阶段，从首个失效/失败阶段继续。失败按钮直接指明重试阶段。文件证据不足时保守重跑该阶段；不把命令退出码单独作为成功证据。PM 的依赖选择记录、解释器和环境文件用于核对，配置凭据内容不读取。退出应用后不保留这些内存记录；本轮不包含后台任务恢复、兼容管理、自动回滚或服务端上报。错误继续使用 HR-HERMESUPDATE-004，检测失败沿用 HR-HERMESUPDATE-005。


## 2026-10-27：升级进度细化（0.2.45 / build 48）

升级卡片用确定的九步流程展示“第 N / 9 步”、当前阶段、按已完成步骤计数的进度条、总耗时和本步骤耗时。九步为下载升级程序、六个官方阶段、确认实际版本、GO 运行检测。明确标注各步骤耗时不同；不以步骤比例冒充下载百分比，不估算剩余时间。最近输出时间独立刷新；45 秒无输出仅提示仍在等待本步骤输出，不推断卡死。脱敏原始输出继续折叠。重试重新计数，运行检测结束后才完成流程；检测失败/待确认继续使用既有结果文案。

## 2026-10-27：Hermes 稳定版点击升级（首阶段）

本节替代下文 HG-199 的只读升级入口设计。使用现有本机检测，公共 GitHub latest stable release/tag 获取目标和发布说明；页面显示当前→目标版本、3–5 条关键更新（有经核对的中文摘要则用中文，否则明确显示官方原文）及完整官方说明链接。未装、同版、更高本机版本和检查失败分别展示；缺少说明不阻止升级。

“升级到 vX.Y.Z”一次点击运行该提交的官方安装器，更新本机已有 checkout。显示真实阶段及折叠的脱敏输出；执行期间不允许重复点击或并发 GO 安装/升级。无需 GO 推荐、管理员、组件身份或 Git 配置审核。保留上游安装器自身行为，不修改上游源码。

安装完成重新检测本机版本/commit，再复用概述/诊断的七项检查；短暂等待服务重启并刷新结果。成功、失败、待确认分别显示，失败不直接判定兼容问题；可重新检测、查看诊断。首阶段不上传、不建 MissionGo 条目，不实现维护停写/自动回滚/独立守护进程。升级期间保持 Desktop 运行，关闭窗口可以继续，退出应用会中断。


## HG-199：只读版本管理拆分

“本机 Hermes”在安装/可用状态下方显示“版本与升级”，包含检查版本、检查条件、刷新记录三项操作。
设置页继续只管理 GO app/后台组件更新。未登录仍可查看本机信息；网络失败不阻止独立读取记录。
上游稳定版与 GO 验证推荐分开，未知推荐显示“尚无验证结果”。没有升级、恢复执行或确认按钮。
记录区分未读取/无记录/无法核验/待恢复/历史终态；历史不代表当前健康，阶段不代表执行仍活跃。
条件仅显示本地修改、待恢复记录和其他更新状态；不会停止任务或修改数据。
自定义 Git 命令/filter/include 等被拒绝时，本地修改显示“自定义 Git 配置阻止安全检查，暂不能升级”，
与一般读取失败的“无法确认”分开。保留用户配置，不提示删除配置，不显示配置内容；沿用 HR-HERMESUPDATE-002。
沿用现有卡片、语义颜色、诊断 banner 与紧凑布局。范围见 HERMES_VERSION_MANAGEMENT.md。

## 2026-10-24：状态、账号与首次安装细化

保留三块概览和现有导航。打开 Hermes 使用普通按钮；本机验证、模型配置并列为独立状态，模型仅有“已配置 / 未配置 / 待确认”，已配置表示检测到选择，详情保留凭据及实际调用尚未验证的边界。未配置时才出现提示与配置操作。本机 Hermes 页采用状态标题、并列事实、条件提示、底部操作及折叠详情，正常状态使用“查看诊断”。

我的设备使用电脑图标。侧栏品牌副标题与辅助文字使用明确的深浅主题次级色。账号名字优先有效昵称，否则邮箱前缀；已登录侧栏仅显示头像、名称与竖向三点菜单，不常驻展示邮箱；完整邮箱在“我的账号”详情与账号菜单查看、复制。长名称单行截断并支持悬停查看；菜单无额外箭头。设置把更新状态放在版本号旁，不重复版本号。

首次安装明确分为安装 Hermes、连接这台 Mac、配置模型、手机验证（模型元数据需连接后才能读取）。安装进度展示真实阶段，不用阶段数量冒充下载百分比。网络失败有限重试并说明正在等待，失败可继续，已完成内容由官方安装程序复用；官方脚本和依赖不宣称分片加速。Desktop 签名组件仍使用已有按字节续传及大小/哈希验证。


## 2026-10-24：模型配置提示按需出现

概览和本机 Hermes 页仅在已发现 Hermes 且认证模型接口明确返回未选模型时，展示“尚未配置模型，请先配置模型再开始 AI 任务。”及同一提示内的“配置模型”按钮。普通操作栏不常驻配置入口；已选择模型时无提示，接口未知/不支持时不误报缺少配置。模型名称、凭据未验证与未知说明收进可展开详情。配置指引和默认 profile 命令保持不变。


## 2026-10-24：设备与缺省状态收敛

“我的设备”统一列出自有与他人共享的 Mac，每台 Mac 行内放切换、邀请账号及更多操作，邀请与访问权限按需展开。接受邀请放在页头弹窗；邀请授予的是其他账号对该 Mac 的访问权，自己的手机使用同一账号登录，不称为“邀请手机”。账号面板收纳“登录设备 · 手机”。

设置页移除纯说明的后台运行、安全边界大卡片。更新完成或已是最新版时按钮为“确定”，不再显示升级前说明、重复状态；有可用更新时保留“稍后”和更新操作。

本机 Hermes 的绿色状态表示“服务已就绪”；模型选择单独显示，不能以服务认证通过代替模型凭据验证。签出不屏蔽本机信息与诊断，云端相关操作就地引导登录。


## Overview visual hierarchy — 2026-10-24

Keep the three vertical Cloud / local Desktop / local Hermes sections. The headline is one impact
statement with a semantic status icon; remove the duplicate status-link boxes. Every section follows
icon + name + state, key evidence, divider + actions, and a collapsed evidence detail. Cloud emphasizes
only the fresh direct-probe latency; Desktop uses three independently colored marks for background,
cloud connection and mobile verification. Unknown, stale, future, signed-out and busy evidence stays
neutral. A healthy card cannot paint an unverified individual check green.

Normal-state explanation and actual check times move into expandable details; failures and specific
repair guidance remain visible. Healthy reconnect moves inside connection details and retains the
existing preparation/confirmation flow. Keep refresh, updates, diagnostics, Hermes open and mobile
onboarding reachable. Adaptive columns and native fitting layouts wrap long Mac names and actions at
compact widths. Use existing semantic colors and Hermes artwork, with no fabricated charts or scores.


## Status hierarchy and actionable diagnostics — 2026-10-24

Hide only native window title text, preserving traffic lights, drag behavior and semantic window identity.
Overview puts the Mac name in its Desktop section title with a quiet local badge; remove the redundant
page eyebrow. Cloud shows this Mac's direct HTTP probe latency, never a Connector-reported RTT; failed,
stale, missing and future samples have no numeric latency. Use the same small monochrome Hermes portrait
outline in sidebar and Overview, keeping upstream bob/headband/profile features distinct from GO branding.
Local Hermes has no placeholder version/data card or roadmap/update prose; an existing-install note
belongs beside its version, only when an existing installation was actually found.

Diagnostics reads top-to-bottom: one summary, seven check rows, a usable log viewer, collapsed technical
details. Each check has result, detail, evidence source and actual time. Include local authenticated
Hermes and cloud-reported Hermes separately in the same list. Missing/stale evidence is pending; all
seven must pass for an all-passed conclusion. A cloud refresh failure invalidates remote evidence.
Show repair beneath the failed background check; reconnect only alongside a failed/degraded remote
check and through the existing confirmation. No healthy-state repair card. Technical details separate
installed versions from the last installation preflight plan, which is not current runtime evidence.

Logs show bounded redacted records with source, text and warning-keyword filters, scrolling, refresh,
copy filtered results and open-directory actions. Explicitly state 20 lines/source and historic dates;
keyword matches are not current incidents. Preserve log source/security restrictions and do not read
Hermes conversation stdout. A carried-in issue is labeled historical and dismissible; it cannot turn
current healthy checks into a false alarm. No new error codes, runtime, account or service mutations.

## Recovery and page responsibilities — 2026-10-24 follow-up

Overview's headline is information only; the duplicate status links were removed by the visual-hierarchy follow-up. Actions belong to their
Cloud/Desktop/Hermes section. Devices contains only device selection, sharing, removal and authorized
phones; no local status, install-preflight or repair panels. Connection setup expands contextually
from Overview/Local Hermes so the existing root confirmation sheets still work (no nested setup modal).
Diagnostics retains repair, component/preflight details and logs. Blocked repair shows its concrete
reason next to “重新检查修复条件”, rather than inviting the same ineffective repair again.

Existing named profiles and the sticky active profile do not make Hermes unusable. GO continues the
original default data home, explicitly pinned in its private launcher; the confirmation explains this.
It never rewrites profiles, config, databases or sticky selection. Custom/ambiguous installation paths
remain an explained block; this iteration does not add arbitrary-home selection or version management.
Account-derived health expires after 180 seconds (future skew over 5 seconds is unknown). Diagnostics
uses the active local binding, never the selected remote Mac. Devices keeps each Mac's own freshness.

## Overview and global account — 2026-10-24

Overview always describes this Mac. Show an impact headline, then three vertical sections: Hermes GO Cloud, this Mac’s Desktop, and local Hermes. Each
section owns its evidence, actual check time and relevant actions. Unknown/stale evidence is neutral,
not healthy or a proven outage; public Cloud reachability is separate from account API availability.
Remote usability additionally needs a fresh local-binding end-to-end report. Never borrow the
selected remote Mac’s health. Installation/version presence is not authenticated Hermes usability.

The fixed sidebar footer is the global account entry on every route. Signed-out/expired users can
read the overview and open the existing email-code login from this entry or the Cloud section action.
Other management sections remain gated until setup is complete; existing onboarding and mutation
locks remain in force. Signed-in users see their avatar, display name and a single vertical-ellipsis
account menu. The full email is available in account details and the menu, not as a permanent footer
line. Account management opens separately; the Devices section owns bindings/devices/sharing, and Settings owns preferences
and updates. Remove duplicate overview login badges and Settings account summaries. Preserve the
explicit deletion receipt, installation confirmations, rollback and sign-out background-service rule.

## Account-only connection flow — 2026-10-24

Remove the Advanced legacy URL/Token/QR card, compatibility-observer settings, old-mode banner and
observer health row. Account unavailability points to settings/retry, never a legacy connection.
Keep download/onboarding QR links for account clients. Logs read only the bounded, redacted managed
log set; an empty set does not fall back to another installation's logs. Retired startup-item/job
conflicts show `HR-MIGRATE-022` and instructions to remove the old startup item while keeping Hermes
data. No automatic takeover or old-service restoration is offered.

This section supersedes historical legacy-observation/migration descriptions below.


## Desktop as one product (HG-235)

KEEP: native SwiftUI surfaces, existing type scale, cards, 34 pt page inset, sidebar width and dark-mode colors.
CHANGE: navigation is Overview / Local Hermes / Account & Devices / Diagnostics / Settings. Logs are
an expandable bounded, redacted section inside Diagnostics. Component names, versions and preflight
breakdowns belong there, with a copyable redacted diagnostic report. Overview describes user impact.
DO NOT CHANGE: account binding, Hermes configuration/data, remote task history, signed installers,
rollback, runtime ownership, and release gates. Task activity remains in Hermes, not diagnostic logs.

Local Hermes reads this Mac's installation and authenticated probe, never the selected remote device.
Installed files alone show “已安装，待验证”; only authenticated healthy status enables Open Hermes.
Unsupported layouts remain distinct from missing installs. Existing install/setup/repair entry points
are reused. Upstream Hermes upgrade, switch and rollback management remain future scope.

All update discovery leads to one Desktop update sheet and one action. Background changes run through
the existing verified prepare/confirm/commit transaction first; only success without pending cleanup
allows app replacement. Cancellation/failure stops the sequence. Successful background work is removed
from the remaining plan, so retrying an app failure does not repeat it. Explain phone interruption,
possible task interruption and app restart before confirmation. Automatic discovery cannot replace a
running plan. Component versions remain diagnostic facts, not competing product update buttons.

Settings explains login startup, close-window and quit behavior; quitting does not unload committed
launchd services, but installation/repair must finish with Desktop open. Sleep/logout/shutdown can
interrupt access and tasks. There is no new toggle that bypasses the existing service transactions.

Acceptance: ordinary pages use Desktop language; five navigation destinations; local/remote evidence
cannot be confused; failed/cancelled/pending-cleanup updates cannot trigger app restart; logs/report are
redacted; repair remains reachable from Diagnostics; compact and dark layouts remain readable.

## Managed setup progress (HG-226)

Both schema-v1 and schema-v2 confirmation sheets show the actual execution stage and elapsed time
after the owner confirms. Stages describe checking, staging, stopping the old services, waiting for
shutdown, starting/verifying Hermes, starting Connector, waiting for Cloud health, committing,
cleanup, and rollback. Show only stages the transaction actually reaches; there is no percentage
or promised completion time. Elapsed time uses a monotonic clock and updates once per second even
when a network callback has not arrived. The current stage is the primary line; elapsed time and
the instruction to keep Desktop open are secondary, in the existing native 540 pt sheet style.

Execution, including rollback, remains non-cancellable and non-dismissible. The lock begins with
the confirmation's final preflight, so double confirmation cannot start overlapping preflights.
A terminal success or failure closes the execution sheet before account/overview refreshes. Results
and existing structured errors remain on the main surface. A committed install with pending cleanup
keeps its retry handle and “重试清理”, but must not keep or reopen an installation confirmation.
Closing a sheet never implies cancelling a committed transaction.


## PM runtime and connection recovery (HG-212 follow-up)

Diagnostics' “重新诊断” and “再次尝试” refresh local evidence and the authenticated account snapshot
in one action. The spinner covers both reads. Each connection row shows its actual checked time;
Hermes/end-to-end rows retain the Connector report time, rather than borrowing a local probe's time.
An unknown report time says “检查时间未知”. A separate “这台 Mac 的 Hermes” card shows the local
authenticated probe and time, explicitly separate from the selected account device. Its success
cannot clear an unhealthy account chain. Account-refresh errors stay visible with copy diagnostics.

For the exact active owned local binding with a healthy local authenticated probe only, “重新连接” opens the existing 540 pt native recovery
sheet. It says that only the Hermes GO Connector restarts, phones briefly disconnect, and Hermes,
account/binding/credentials/data remain intact. Only the sheet's explicit “重新连接” commits. Service
identity, files and account are revalidated; all competing installation/account actions are locked.
Local authentication is checked again before commit. Unknown jobs, other/shared Macs, missing jobs/files and interrupted repair snapshots remain on the
existing repair path and codes. A new Cloud health timestamp is required before success.

Installation's “verifying” phase loads `serve --help` through the selected entrypoint before showing
success. A failed check remains `HR-MIGRATE-018`, with fixed details, retry guidance and no raw output.
Subsequent managed activation still requires fresh service stdout, public and authenticated local
HTTP health, then Cloud binding health; installing files alone does not mean phones can connect.

## Repairing a committed installation (HG-175)

A committed `account_active` install with either managed LaunchAgent file missing or job unloaded
shows “修复 Desktop” in the Overview Desktop section and Diagnostics. It replaces
that path's generic ownership alarm with `HR-MIGRATE-019`. Checking is read-only and cancellation
changes nothing. The 540 pt native confirmation names the original release and file scope, whether
Hermes uses the Mac's standard installation or the original bundled runtime, and any brief Connector
restart. It states that the account, binding, credentials and Hermes data are preserved; only
“修复并连接” changes the machine. Installer/account actions and dismissal are disabled during repair.
An interrupted repair offers “恢复上次操作”, restores the saved prior state first, and requires a new
check/confirmation for another attempt. Unsafe records, identity mismatch, unknown jobs or occupied
9119 show `HR-MIGRATE-020` with a specific next step; failed repair/restoration uses `021`, retains
any unresolved private snapshot and directs the owner back to the same recovery entry.


This document adapts the Android contract in `DESIGN.md` to the native macOS companion. Shared brand
decisions remain authoritative; macOS-specific navigation and controls follow native platform
conventions.

## Product form

- A standard macOS app with its canonical icon visible in the Dock while it runs, plus a menu-bar
  utility with a reopenable main window.
- Closing the main window does not stop the Connector.
- Users can choose Dock's native “Keep in Dock” option if they want the app to remain there after it
  quits; the app does not change personal Dock preferences automatically.
- The main window uses a fixed desktop sidebar: Overview, Diagnostics, Logs, Account & Devices,
  Settings. Account & Devices contains only account-managed connections.
- QR links in onboarding open download/sign-in destinations without embedded credentials.

The default-off E4-D managed setup surface sits directly beneath the account/binding summary. Existing
Connector installs and unknown Hermes responders remain read-only. A Hermes that answers on 9119 and
is provably this Mac's own usable checkout is neither: it is offered for **adoption**, which installs
no second copy and touches neither `~/.hermes` nor the checkout. Only a clean preflight with matching
packaged and Gateway runtime contracts shows “下载并验证安装包”. That first action may use network and
private cache space but cannot change an installation or process. After all signature, artifact,
checksum, and archive checks pass, a native sheet names the exact release and explains the managed
Hermes Server, Connector, two user LaunchAgents, account binding, and brief restart effects. Only its
explicit “安装并连接” action may enter the machine-changing phase — and on the adoption path the sheet
and that action both say what they will actually do instead (“接管并连接”, no Hermes installation);
the plan's readiness, not the intent, decides which wording applies. Commit/recovery disables dismissal
and duplicate installation. A successful install with pending temporary cleanup shows only “重试清理”
and `HR-MIGRATE-005`; it never suggests reinstalling.

For an active managed installation with a strictly newer signed target, the card changes to “可升级到
Hermes Go …” and the preparation action reads “下载并验证更新”. The confirmation action reads
“升级并重连” and states that the current account, device binding and local data are preserved, that
both services briefly restart, and that failed validation restores the old version. Same-version and
downgrade targets remain in the connected read-only state.

The componentized v2 preflight uses a separate native card before the machine-changing confirmation.
Its header names the target release. Three compact pills show direct reuse count, bootstrap download,
and deferred first-use download; the deferred pill is omitted when its byte total is zero. Every
component row has one unambiguous state: managed reuse, compatible system reuse, install-time download,
or on-demand download. Sizes use stable `KiB`/`MiB`/`GiB` units, and the footer always states that this
read-only scan does not modify Homebrew, the user's environment, or running services. The card has no
install action until a production v2 capability and signing configuration make the result actionable.
The packaged feature remains visually absent and performs no network or filesystem scan while its
default-off configuration gate is closed. With a complete development configuration, Desktop loads the
signed result after account bootstrap and again from the existing Refresh action only when Gateway also
advertises component manifest schema 2 and the exact `hermes-serve-v1` runtime contract. An absent or
future schema, runtime mismatch, failed download, signature check, or local scan stays fail-closed,
performs no component-manifest request, and does not expose a machine-changing fallback.
A successful refresh keeps the verifier-issued installation token only in model memory beside that
exact displayed result; the card itself still receives presentation data only and cannot manufacture
an installation request.
When the schema-v2 rollout gates are enabled and the existing-service preflight is also safe, the card
adds “下载缺失组件”. Its progress copy states that services are unchanged during preparation. A second
native sheet names the signed version, describes the managed component directory, two user LaunchAgents,
account binding, and brief service switch, and requires “安装并连接”. While either schema-v1 or v2
operation is preparing, awaiting confirmation, committing, recovering, or awaiting required cleanup,
the other installer, account mutations, and manual refresh remain disabled. A failed cleanup offers
only “重试清理”; successful migration with cleanup pending must not offer installation again.
Once Gateway selects schema 2 for a locally configured Desktop, a v2 trust/download/scan failure shows
the structured migration error and Refresh recovery; the schema-v1 download button must not silently
reappear as a fallback.

For the email-first release, the signed-out Desktop surface must use email plus a six-digit one-time
code as its only login action. It must not show or attempt Google when the Gateway advertises only
`email_otp`. The existing browser OAuth UI remains future-provider code and is not part of the first
release acceptance surface.

The future Google action uses the system default browser. Existing browser Google sessions appear in
Google's own account chooser, allowing direct authorization without re-entering credentials while
keeping browser cookies and profile data outside Hermes Go Desktop.

Implemented account states are capability checking/unavailable, signed out, email-code verification,
signed in with no binding, bound healthy/offline, pending/replacement/revoked, and session-needs-login.
The revoked card explains that a locally proven, safely rolled-back migration may be retried without a
new login; all other revoked bindings still require identity verification and replacement.
The same recovery rule applies when Cloud already committed the exact binding before the local machine
returned to a terminal rollback state: Desktop may resume only when the terminal journal's binding ID
and generation match the active Cloud binding and the active fingerprint matches this Mac's retained
machine key. This is recovery of the same binding, not replacement, so it does not request a second
replacement confirmation. Any ID, generation, fingerprint, or journal-state mismatch remains blocked
with the existing binding-conflict path.
The normal signed-in view shows the account, current Desktop, one binding, and independently removable
phones. Account errors appear with stable `HR-*` codes and copyable redacted diagnostics.
The signed-in dashboard follows the capability snapshot field by field: the account summary remains available after
email-only authentication, while phone installations and Connector binding are loaded only when their respective
identity-management and binding capabilities are enabled. A disabled optional surface is shown as empty/unavailable;
its absent route must not turn a successful email exchange into an account-service error.

Removing another phone opens a dedicated sheet rather than immediately mutating the account. The
sheet names the target, explains that only that phone's account login is revoked, sends a six-digit
code to the signed-in account email, and enables the destructive “验证并移除” action only for a
six-digit input. The code remains in view memory and clears on dismissal or success. A short-lived
`account.installation.revoke` grant and the mutation's idempotency key may remain only in the
account-session Keychain record while an ambiguous response is retried; they are cleared after a
definitive completion or stale-grant response.

Permanent Cloud-account deletion is shown only when the Gateway advertises `accountDeletion`. It is
visually separated as a danger-zone action and requires all three signals: typed `DELETE`, an
explicit permanence checkbox, and a fresh six-digit code sent to the current email identity. The
sheet must state that Cloud access and sharing stop immediately, Cloud PII is cleaned after 30 days,
the old account cannot be restored, and local Mac Hermes data is untouched. A pending or completed
request must be described as deletion “submitted” or “in progress” until the 30-day cleanup finishes;
client copy must not claim that Cloud data has already been erased. A pending
`account.delete` grant and exact mutation idempotency key may remain in the account-session Keychain
record solely to recover an ambiguous response; the six-digit code and typed confirmation remain in
view memory. Success removes the Desktop account session but preserves the Connector machine identity
and every local Hermes file/configuration. The current process lands on a dedicated “云端账号删除已提交”
status card with the immediate access-stop, 30-day cleanup, and local-data boundary; it must not fall
straight through to the ordinary sign-in card. An explicit “使用其他邮箱账号” action moves from that
terminal receipt to the empty sign-in state; it does not restore the deleted account. Because no
account credential remains, a later fresh launch starts signed out.

When the E5 sharing capability is present, the device list labels owned and “他人共享” Macs separately
and reports the independent 3-owned/10-shared limits. An owner gets a per-device share action; an
operator gets only “退出共享”. The sharing card displays masked pending/active recipients and the
five-grantee limit. Create and accept controls stay disabled until the user explicitly acknowledges
that this is whole-Hermes access, including sessions, files, and configuration metadata. Destructive
revoke/leave actions use native confirmation dialogs and explain which active access is terminated.
Invitation tokens are paste-only, never copied into diagnostics, and cleared after success.
Before an owner sends an invitation, the sheet locks the recipient and whole-device acknowledgement,
sends a fresh six-digit code to the owner's signed-in email, and accepts the invitation mutation only
after scoped verification. The code remains in view memory and clears after success or dismissal.

## Installing Hermes on a Mac that has none (2026-09-22)

On a fresh Mac about to be set up with no Hermes at all, a native card titled “这台 Mac 还没有 Hermes”
sits directly above the setup-preflight card. It recommends installing upstream's official Hermes,
says it lands in `~/.hermes` exactly as a manual install would and that Hermes GO then starts it, and
lists — as small secondary-label rows with regular SF Symbols — the source (official HTTPS installer,
branch `main`), destination with approximate size and time (2–4 GB, 10–20 minutes on a good
network), the network and the proxy that will be used (the system proxy summary in the owner's
words), that it runs as the owner without administrator rights or `sudo` and can be cancelled, and
that model providers are configured later with `hermes setup`. Two actions: bordered “改用内置
Hermes” and prominent “安装 Hermes…”. The prominent action never runs anything: it opens a 540 pt
native sheet that repeats the facts, names what the installer may do on its own (download Python,
Node.js and browser components; use an existing Homebrew; Apple's Command Line Tools dialog),
states the trust decision in one line (HTTPS from the official origin; upstream publishes no
checksum or signature), and only its default “开始安装” starts the install.

While the owner has not decided — offer shown, install running, failed or cancelled — the setup card's
download action is replaced by one secondary line asking to decide first, and the component card's
action is disabled. A running install shows one row per stage from the installer's own manifest,
with the manifest's order and Chinese titles for known stages (unknown stages keep upstream's
title): a small spinner for the running stage, a blue check for done, a grey minus with
“需要交互，稍后配置” for stages the installer skips non-interactively, a grey circle for pending, a
linear progress bar by completed stages, the private log path as selectable secondary text, and a
bordered “取消安装” (“正在取消…” while it stops). Success reads “Hermes 已安装” with the version and
says the setup below will use this Hermes and will not install a second one. Cancellation is not an
error: “已取消安装 Hermes”, no code, with “重试” (it resumes) and “改用内置 Hermes”. A failure keeps the
stage list with the failed stage in red and shows the registered code inline (`HR-MIGRATE-015`
network/proxy, `016` a stage failed, `017` installer not supported, `018` not usable afterwards)
with “复制诊断”, the log path, “重试” only when the code is retryable, and always “改用内置 Hermes”.
“改用内置 Hermes” asks once in a native confirmation dialog and explains that setup then installs the
built-in Hermes as before and that `~/.hermes` is left as it is. Macs with an existing or unusual
Hermes never see this card; the `HR-MIGRATE-008` rule below still holds — the product never implies
that installing a second Hermes is the fix. **One narrow exception:** when a fresh setup is refused
with `HR-MIGRATE-008` and the blocking checkout is the one Hermes GO's own install left behind
(never a Hermes the owner installed), a small card beside the code says so (“这份 Hermes 是 Hermes GO
之前的安装留下的”) and offers bordered “改用内置 Hermes” behind a confirmation dialog. For the owner's
own Hermes the card instead carries secondary guidance to fix or remove that install, and offers no
alternative.

## Sign-in gate and first-run onboarding (2026-09-25)

A full-window gate replaces the sidebar whenever the owner cannot use the app: launch-checking,
launch-failed, sign-in, session-expired, Gateway-without-account-support, and account-deletion
submitted. It keeps the shared tokens — cool canvas, one content column about 420 pt wide centred in
the window, the canonical app icon at the top, one prominent action — and shows no sidebar and no
alternative entry, because nothing it hides is usable before sign-in. Sign-in failures and the
expired-session banner use the registered `HR-*` code with the same "code · explanation" shape as
every other issue, and 「复制诊断」 sits in the window footer.

First-run onboarding keeps that shell and adds a four-step indicator (登录 · 准备 Hermes · 连接这台 Mac
· 连上手机) above the content, one screen per step, one prominent action below, and 「复制诊断」 in the
footer with 「查看详情」 where detail exists. Step 3 shows one progress card with a linear bar and at
most five rows the owner can read; internal plan step names stay behind 「查看详情」. Step 4 is the
only step with a secondary 「稍后再说」 exit, because a Mac that is already set up can wait for a
phone. Its 「Android ｜ iPhone / iPad」 segmented control switches wording and QR only; both QR codes
are rendered locally from the account Gateway's origin (`/` and `/app/`) and are never generated
placeholders. A Mac with a valid local binding and completed local install goes straight to main
after relaunch or upgrade, even with phones offline; the optional phone step is reserved for first setup. Existing active phone/Web
sign-in records satisfy it without another login. Another Mac's binding does not skip local setup
(2026-10-23).

Disabled primary actions are a defined state — a muted surface with a secondary-coloured label — not
the prominent blue at reduced opacity, which was unreadable in dark mode. The overview can carry a
problem card (a half-installed or inconsistent Mac) and, in manage-only mode, a "本机（…）只用于管理"
banner that names this Mac and the Mac it manages; a compatible, already-installed Mac gets neither.
The menu bar mirrors the gate: signed out it offers 「登录 Hermes GO」, a signed-in Mac with nothing
installed offers 「完成设置」, and manage-only mode replaces the Gateway/Hermes rows with the managed
Mac's name, Connector and Hermes rows. Before setup the menu bar never reads as a failure: its
headline counts the remaining steps (「还差 2 步完成设置」) and its single row says 「这台 Mac · 未连接」
instead of two Gateway/Hermes rows that would look like two faults caused by not having signed in.
The 17 screens of this flow are direction references in `docs/design/desktop-onboarding/`.

## Shared visual tokens

- Brand primary: `#0B5FD0` in light mode; blue is chrome/action color only.
- Light canvas: `#F7F9FD`; light card: `#FAFBFD`; hairline: `#EBEDF2`.
- Dark canvas: `#111820`; dark card: `#1A212A`; hairline: `#333A44`.
- Healthy, degraded, and failed use independent green, amber, and red semantic colors.
- Cards rely on a one-step surface difference, a 1 px hairline, and a restrained light-mode shadow.
- Controls use continuous 9–18 px radii and an 8 px spacing rhythm.
- Sidebar symbols use regular-weight SF Symbols at native macOS sizes. The product mark itself never
  uses a generated or substituted symbol.

## App icon decision

The only app-icon source of truth is
`android/app/src/main/ic_launcher-playstore.png`. The macOS app, DMG, sidebar identity, menu-bar
identity, About page, and QR center mark use that artwork without redrawing or recoloring it.
`desktop/Packaging/AppIcon.png` is a synchronized packaging copy, and the packaging gate fails if it
drifts from the canonical source. The packaged app declares `CFBundleIconFile=AppIcon` and is not an
`LSUIElement` agent, so the running app is represented by this icon in the Dock.
HG-116 keeps the same faceted H on both platforms but removes the solid white square from the
canonical 512 px artwork. Transparent space lets the mark sit cleanly in the macOS Dock; Android's
adaptive launcher continues to supply its platform background behind the same mark.

### Menu-bar status glyph

The menu-bar extra is an exception to the full-color identity treatment: it uses the native
monochrome `h.circle` template glyph at 15 pt, rather than the square app artwork. This keeps one
small system-tinted (gray in an inactive/light menu bar) indicator aligned with neighboring macOS
status icons, avoids a white app-icon tile, and remains legible in both appearance modes. The glyph
opens the same Hermes Go Desktop menu; it is a status affordance, not a replacement app icon.

## Update surface

- One "检查更新" action appears in two places: the menu-bar menu and Settings → 更新. Both call the
  same check; neither can install anything the other cannot.
- When a check finds an app update, a managed-release update, or both, one sheet opens titled
  “发现新版本”. It lists each available update in its own card — 应用更新 and 组件更新 — with the
  version, the release notes, and a single “立即更新”.
- 应用更新 downloads, verifies, and stages a replacement app, then quits and relaunches. 组件更新
  hands off to the existing signed prepare → confirm → commit sheet; the update sheet never replaces
  the exact-version confirmation the managed installer requires.
- “已是最新版本” is shown inline in Settings, not as a modal. A failed check shows a registered
  `HR-DESKUPDATE-*` code with its bilingual explanation and a retry action.
- Automatic checks run once at launch and then at most once every 12 hours; the owner can switch them
  off in Settings. A build with no update index reports that checking is unavailable rather than
  showing a failure.
- On a Mac with an existing managed installation and an index URL, a validated update discovery
  supplies the target version to the Account & Devices upgrade card immediately. The card still
  enters the signed prepare → confirm → commit flow; the discovered version is only a preflight hint.

## Status and error language

- Every layer keeps its own state: Desktop Agent, Gateway, local Hermes, optional observer, end to end.
- The Desktop Agent layer represents the effective connector mode. An exact active managed install
  supersedes the stopped legacy label instead of producing a false failure. If the managed services
  survive a Migration Assistant transfer but this-device-only account credentials do not, the layer
  stays visible as running-but-unverified and asks for sign-in; it never starts a duplicate Connector.
- An optional observer failure may degrade the product but cannot mark a working main path offline.
- “Cannot reach from this Mac” must not be rewritten as “Hermes is down.”
- New user-visible errors must be registered in `ERROR_HANDLING.md` before implementation.
- Startup repair cards preserve the severity of the failed boundary. Only a failure to prove a
  single Connector topology may replace the managed upgrade action with a blocking
  `HR-MIGRATE-002`. Token-storage and search-path repair failures use retryable `HR-MIGRATE-007`
  beside the still-actionable upgrade; an advisory repair must never masquerade as a Connector
  conflict.
- Which Hermes the managed service runs is its own card, beside the schema-drift card and never
  folded into the bootstrap state. A Mac whose own Hermes cannot be used reads non-retryable
  `HR-MIGRATE-008` and says that nothing was changed *to avoid a second copy* — the product must
  never imply that installing its own Hermes is the fix. A failed switch or restart reads
  `HR-MIGRATE-009`, says what was restored, and retries by itself; it offers no button that would
  restart Hermes on demand. A Mac left with no Hermes to run at all reads non-retryable
  `HR-MIGRATE-010`, which says to reinstall rather than promising a retry. Repeated failures pause with `HR-MIGRATE-011`, which says what will make it try again; setting off with no kept bundled agent while the Mac's own Hermes keeps running is `HR-MIGRATE-012`, which must not say Hermes was removed. A Hermes service that is not running and could not be loaded reads retryable `HR-MIGRATE-013` ("Hermes 服务未运行"), which says plainly that the phone cannot reach this Mac for now and that it will retry — never the softer "whatever could be restored was restored" of `HR-MIGRATE-009`, and never a claim that Desktop restarted it (it may have found it not loaded). A job that is not loaded while another program holds port 9119 reads retryable `HR-MIGRATE-014` ("Hermes 端口被占用"), which asks the owner to close that program. With the setting off the
  card never appears unless the Mac is actually in local mode. A successful switch or restart is silent: the Hermes row keeps reporting
  reachability, not which codebase answered.
- Technical details and logs are secondary, selectable, and redacted before presentation.
- HG-212 startup diagnostics carry fixed reasons for a fresh Python import failure, generic fatal
  startup exit or explicit port-conflict marker through the existing runtime issue. Primary bilingual
  summaries, retryability and recovery actions remain the registered ones. Raw Hermes stderr is never
  a preview or copy-diagnostics payload; old errors and nonfatal update warnings cannot override fresh
  health. No new UI controls or service-takeover action are introduced.
- Diagnostics and Logs prefer bounded, redacted managed Connector and Desktop service-operation
  tails only; the old Connector log directory is never read. Hermes stdout
  is not previewed because it may contain conversation content.
- Current reachability and historical log warnings are separate. Old warning lines may be counted and
  shown as history, but cannot by themselves mark a currently healthy connection offline.
- End-to-end failures show a registered `HR-*` code and recovery action; raw HTTP bodies and tokens
  never become primary UI text.
- Overview names the Desktop-selected Mac and projects its Connector, Gateway, Hermes and
  end-to-end health from the authenticated account snapshot. Local checks use the fixed loopback
  contract. Switching selected devices never changes a local service.
- A managed local Hermes WebSocket is authenticated with one private installation token shared by
  file path between Hermes and Connector. The value is never rendered, copied into diagnostics, or
  sent to Gateway; a missing or unsafe file leaves the path offline rather than weakening auth.

## Concept references

- [Overview and menu bar](design/desktop/overview.png)
- [Phone pairing](design/desktop/pairing.png)
- [Diagnostics and logs](design/desktop/diagnostics.png)
- [Phase-0 SwiftUI implementation](design/desktop/implementation-phase0.png)
- [Sign-in gate and first-run onboarding](design/desktop-onboarding/README.md) — 17 screens, rendered
  from `docs/design/desktop-onboarding/onboarding.html`

These are direction references, not pixel specifications. Generated placeholder QR codes are not
functional, and generated approximations of the H mark must be replaced by the canonical app icon.

## Explicit component migration (2026-10-25)

For a committed bundled-layout installation already running the Mac’s own usable Hermes, the unified Desktop updater discovers the signed component channel when the existing component capability/configuration is ready. Preparation remains private and cancellable. Its confirmation names the change to the managed component layout, preservation of Hermes/model configuration/conversations/account binding, temporary connection/task interruption and health-gated rollback. The action reads “迁移并重连”. Only that confirmed preparation authorizes conversion; setup, ordinary upgrades and inconsistent installations cannot silently cross layouts. See `DESKTOP_COMPONENT_MIGRATION.md`.

## HG-244 · 远程健康分层（2026-10-29）

账号设备与诊断显示业务链路、控制链路、本机健康的不同结果。拥塞/恢复用 degraded，健康观察过期用 unavailable，明确业务丢失或本机故障才 failed；保留现有重新检查操作。概述中未知不写成“不可访问”。开关仅作为受控发布配置，不新增设置入口。详见 HG_244_CONGESTION.md。
