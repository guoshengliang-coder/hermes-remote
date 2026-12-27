# 排查手册（DIAGNOSTICS.md）

> For agents: the incident runbook for Hermes GO session-state problems, in Chinese (the product
> owner's working language, like `docs/DESIGN.md`). It turns the 2026-09-05 HG-6/7/8 reconstruction
> — a day of cross-referencing four data sources — into a ten-minute procedure. Read it before
> touching any log or database on the production hosts; every step here is read-only.

## 读历史和跨端状态

HTTP 200 只说明已发响应头。按时间和设备路由比对手机 EOF、边缘发送字节、代理临时文件权限错误和 Gateway 取消记录。不要据此推断 WebSocket 已断开。
电脑任务静默时分别核对上游任务、连接器进程内句柄和同角色分页项目行的运行标记。缺行不足以证明空闲。仅记录脱敏时间、长度和状态。

「列表说思考中、聊天页空白」「跑完了气泡还在转」「重连后等待态变成思考中」——这一类问题永远归结为
**三个问题**。按顺序回答，每一步都写明去哪里看、看什么。

**系统已经弹「无响应」时先查主线程（HG-215）。** 这三问用于会话状态／事件问题；ANR 是
另一个取证入口，不能只凭白屏、骨架或日志里的连接超时推断传输故障。先对齐视频、截图与
日志的时间、App 版本和进程；不同时段的日志不能冒充那一次卡死的堆栈。

在已授权设备上，固定 `adb -s <serial>`，读取 `shell dumpsys activity lastanr` 的时间和 Reason；
系统 ANR trace 或 bugreport 里看 Hermes GO 进程的 `"main"` 栈。采集及分享前只保留相关
进程／时间段并脱敏，不收集整机无关内容。没有原始 ANR 栈时明确说缺失，不把普通诊断日志
当作主线程证据。模拟器合成复现也要标明合成输入，不能声称证明了原机唯一根因。

HG-215 的 API 37 合成取证确认两条阻塞：缓存重新打开停在
`ChatViewModel.open → organizedForDisplay → parseEmbeddedObject`；消除重复扫描后，超长
单段文本还可停在 `LineBreaker.computeLineBreaks / GreedyLineBreaker`。前者需要有界扫描和
后台准备，后者需要有界纯文本渲染块。仅看 REST/WS 仍正常不能排除这两条 UI 路径。

## HG-237 prompt submission evidence

Android unknown delivery uses `HR-SESS-022`; Check status only reads history/state. It cannot prove
non-delivery from an absent row, elapsed timeout or equal text. See `HG_237_SEND_RECOVERY.md`.
After the separate Gateway/Connector rollout, correlate Android connection/RPC ID with Gateway
`clientConnectionId`, tunnel ID and Connector local RPC ID. Both relay hops now track `prompt.submit`
in addition to create/switch: receipt, response `ok` and local duration, or unresolved IDs on close.
Only bounded request frames (256 KiB) are inspected and at most 16 outstanding IDs retained per
socket. Bodies, params/results, attachments and credentials are not logged. No trace for an old
release, an oversized frame or an untracked ID is evidence of non-delivery. Cross-machine clocks do
not justify precise per-hop latency; compare local durations and causal IDs.

## HG-248 recovery/recheck evidence

Android `[recovery] cycle=<process-random-id>-<sequence> trigger=... phase=start/complete` distinguishes
AUTOMATIC, MANUAL, FOREGROUND, COLD_START, HEALTH_RECOVERED, RPC_TIMEOUT and STALLED. Each socket
opening and retry schedule names its cycle alongside the existing generation/connection ID. A
`phase=classification-stopped` record means a bounded authorization classification attempt stopped;
only a later valid foreground recovery cycle can resume it. Persisted account/device repair gates
still win. Manual checks record completion even when their failure code stays unchanged; cancellation
is explicit. The added fields carry no endpoint, credential, account/device name or remote text.
Correlate `conn` to Gateway `clientConnectionId`; cross-host clock offsets still prevent exact latency
claims. See `HG_248_CONNECTION_RECOVERY.md` for this incident and its separate reproduced recovery gap.

## 三个问题，三个数据源

| # | 问题 | 谁知道答案 | 在哪 |
|---|---|---|---|
| 1 | T 时刻 Mac 上这一轮**到底在不在跑**？ | Hermes 自己的数据库 | Mac mini `~/.hermes/state.db` |
| 2 | 事件 X **手机收到了吗**？没收到丢在哪一层？ | 网关的 inbox 记录 + 边缘 Nginx | HK `lifecycle-events.json`、`hermes-edge.access.log` |
| 3 | T 时刻**手机自己认为**的状态是什么？ | 设备诊断日志 | App 设置 → 诊断（0.1.97 起有 `[phase]` 行） |

**先 3，再 2，最后 1。** 设备日志能直接给出"App 何时、因为什么把状态改成了什么"；答不上再往上游走。

## 第 0 步：拿到会话 id

会话 id 形如 `20260905_102612_6d5fd4`（创建时间 + 6 位散列）。来源：诊断页的会话筛选芯片；
或 Mac mini 上按标题查：

```bash
sqlite3 "file:$HOME/.hermes/state.db?mode=ro" \
  "SELECT id, title, datetime(started_at,'unixepoch','+8 hours') FROM sessions WHERE title LIKE '%关键词%' ORDER BY started_at DESC LIMIT 3;"
```

## 第 3 问：手机认为什么（设备日志）

前提：详细诊断已开启并复现了问题（debug 构建默认开启、release 构建默认关闭，用户选择优先；
开启后跨进程死亡保留 7 天）。让用户在诊断页选中该会话的芯片、点「分享」，得到的就是这一条会话的全部行。
即使详细诊断关闭，最近 5 条连接自愈、连接失败与 RPC/就绪超时也会脱敏后留在私有目录 7 天，
并随用户主动提交的反馈附上。WebSocket 失败只记阶段、异常类和 HTTP 状态，不记异常原文或 URL。

要看的行：

| 行 | 含义 | 该出现的时机 |
|---|---|---|
| `[phase] s=<id> A→B gen=… streaming=N cause=…` | 状态机每次可见变化及**原因** | 每轮十几到几十条 |
| `cause=event:message.complete` | 完成信号走了实时 socket | 正常路径 |
| `cause=lifecycle:run.completed` | 完成信号走了 inbox 补投 | socket 没听到时 |
| `cause=probe:gave-up` / `cause=reconnect` | 兜底探测 / 重连恢复 | 见 §5.4 |
| `[phase] restored N runtime(s) from disk (skipped M already live)` | 冷启动从磁盘恢复了多少条运行状态，以及多少条被先到的实时事件让位 | 每次冷启动一行 |
| `cause=restore` | 这个相位来自磁盘快照，不是来自事件 | 只在冷启动；**之后应当紧跟一条 `cause=reconnect` 或 `[session] probe`** |
| `[lifecycle] run.completed s=<id> late=124s` | inbox 事件比发生时刻晚了多久（手机时钟 − Mac 时钟） | 26% 的完成 >30s |
| `[history] reconcile s=<id>: N messages, accepted=false` | 对账为何拒绝某次快照 | 阶梯每一档 |
| `[event] buffered … / replaying N buffered event(s)` | 别名未建立时事件被缓冲、随后重放 | Mac 端发起的运行 |
| `[event] unmatched sessions.changed without session id` | **0.1.128 及更早才有**。上游的列表级广播被整条丢弃 | 见下方 HG-57 |
| `[session] probe s=<id> failed (n)` | 探测失败次数 | 网络差 / Mac 失联 |
| `[ws] opening socket (gen=N, conn=<UUID>)` / `socket closed (gen=N): … · net=<transports>` | socket 生死；`conn` 对应 Gateway 的 `clientConnectionId`；HG-140 起关闭行尾部带当时活跃网络的传输类型（`wifi` / `cellular` / `vpn` 组合），失败记录（`[rest]` 失败行、`ConnectionIncidents`）同样附 `net=`——「VPN 规则说 DIRECT」从此可对账 | 每次重连 |
| `[ws] socket upgraded (gen=N)` | HTTP 升级完成，此后在等 `gateway.ready` | 每次连接 |
| `[ws] state A → B` | 连接状态每一次转换，**含恢复方向** | 每次变化 |
| `[ws] snapshot state=… gen=… manuallyClosed=… readyGate=… watchdog=… socket=… connectingFor=… sinceReady=…` | 横幅升起或提交报告时，socket 内部状态的全量读数 | 只在异常时 |
| `[error] handshake timeout (gen=N): no gateway.ready in 20000ms` | socket 接上了但网关始终没发 `gateway.ready`，看门狗把它拆掉重连 | 见下 |
| `[ws] handshake watchdog skipped (gen=N): <原因>` | 看门狗到点却没动手，以及是哪条 guard 拦下的 | 罕见；出现即异常 |
| `[ws] ws ticket minted` / `ws ticket refused: HTTP …` / `ws ticket failed: …` | 网关票据环节（票面本身永不入日志） | gated 模式每次连接 |
| `[ws] ws endpoint discarded (gen=N): <原因>` | 票据拿到时这一代已经作废 | 竞态 |
| `[ws] reconnect scheduled in Nms (gen=N, attempt=N)` | 退避已排期 | 每次断开 |
| `[ws] reconnect dropped (gen=N): <原因>` | **排期的重连没有执行，以及为什么** | 见下 |
| `[ws] close() requested: <理由>` / `cancelNow()` | App 主动关闭，以及是哪一个调用方 | 退后台 / 关通知 |
| `[ws] opening socket refused: closed by the app` | 已关闭的客户端拒绝重新进入 `Connecting`（HG-42 的入口守卫） | 竞态；出现即说明守卫拦住了一次 |
| `[ws] connect() forcing a fresh socket — stalled: <snapshot>` | 一个超过握手超时仍 `socket=none` 的 `Connecting` 被强行换掉 | 罕见；出现即异常，见下 |
| `[error] connection stalled in <state> — repairing: <snapshot>` | 监督者发现某个非终态不再推进，强制重连 | 罕见；出现即说明有一条没被想到的停滞路径 |
| `[health] <上一档> → <这一档>` | `/api/status` 探测的结论变化（`healthy` / `unreachable` / `device-offline`），红条就由它驱动 | 只在换档时 |
| `[session] upstream reclaimed <id>; next send will recover` | 上游把这个会话回收了（`event session.reclaimed`），它之后的任何 prompt 都会失败 | 掉线超过 120s 后重连 |
| `[session] recreated <旧id> as <新id> → handle=…` | 被回收的空会话已被静默换成新会话，消息照常送达 | 承接上一行 |
| `[ws] rpc#N conn=<UUID> session.create/slash.exec ← ok (…ms)` | 操作收到成功回包；这两类前台操作总记回包 | 每次新建或切换模型 |
| `[lifecycle] app foregrounded` / `app backgrounded` | 前后台切换 | 每次 |
| `[lifecycle] monitoring mode <MODE>` | 保活策略每次选定的模式 | 每次变化 |

**只有 `cause=restore` 而始终没有后续的 `cause=reconnect` / `[session] probe` 行**，说明恢复出来的状态
从未被对账过——手机整段时间离线，或该会话的 deviceId 不在当前传输路由上。此时行内显示的是**最后已知**
状态，不是此刻的真相；判断前先确认这一点（HG-31）。

**`cause=restore` → `cause=reconnect` 之后只剩一串 `[session] probing`，中间没有任何 `[phase]` 行
（HG-100）**：这看着符合上面那条「健康」判据，其实是坏的。配套特征是同一秒内有一条
`[history] reconcile … accepted=true`——**那一轮其实早已结束，冷启动把一个死掉的 claim 复活了**。
这是客户端裁决问题，不要往第 2 问、第 1 问走。三处成因：`session.access` 上游永久 `-32601`，
拿不到答案时重连按磁盘原样相信；不改变任何东西的事件（`session.info` 不带 `running`）照样刷新
`lastEventAt`，把自愈的沉默门槛一再推远；历史对账拿到完整回复也刻意不改 phase。
0.1.142 起：重连与对账都不再算作「已证实」，未经证实的 claim 用 30 秒而不是 3 分钟的门槛去读历史，
并要求 REST 的最后一条会话行是助手行（还在跑的那一轮，上游只落了用户行）。
自愈成功时仍写作 `cause=probe:history-settled`；因尾行是用户行而放弃时写
`[session] settle s=… transcript ends on a USER turn -- still running`。

**握手停滞（HG-19）**：`Connecting` 只有两个出口——收到 `gateway.ready`，或 socket 死掉。曾经有
第三种情形无人处理：socket 建立了、既不完成握手也不关闭。表现是横幅一直「正在连接 Relay…」、每个
动作各自在 15 秒后报 `gateway readiness timeout`、而 `/api/status` 全程 200（REST 走 HTTP 隧道，
与 WS 控制通道不同路），只有强杀 App 能脱身。0.1.105 起有 20 秒握手看门狗自动拆掉重连。

排查时的判据：找 `opening socket (gen=N)` 之后**既没有 `gateway.ready` 也没有 `socket closed`** 的
那个 gen——那就是停滞的 socket。它后面有没有 `socket upgraded` 决定了责任方：有，是网关接了升级
然后不出声；没有，是这一端根本没拨通（再往前看 `ws ticket …` 那几行，票据环节卡住是同一种沉默）。

看到 `handshake timeout` 说明看门狗接管了这一次。**这不等于问题结束**：看门狗只是让 `Connecting`
循环起来，网关一直不出声时横幅仍然一直是「正在连接 Relay…」。

**看门狗自己没出声怎么办（HG-27）**：如果那个 gen 后面连 `handshake timeout` 都没有，说明看门狗
没有动手，去找 `handshake watchdog skipped (gen=N)` —— 它会写明是哪条 guard 拦下的。两条都没有，
就是协程体没跑到，这时 `[ws] snapshot` 那一行（横幅升起时写的）给出当时的全部内部状态。
HG-27 就停在这里：那一版还没有这些行，四处缺陷叠加，只能靠杀进程脱身。

**红条与 socket 是两件事**：顶部粉色的「Relay 暂时无法连接」由 `[health]` 驱动（`/api/status` 探测），
聊天页的「正在连接 Relay…」由 `[ws]` 驱动（WebSocket 状态）。两者可以互相矛盾，而且矛盾本身就是线索：
REST 一路 200 而 socket 卡死，是 HG-19 那一类；socket 已经 `gateway.ready` 而红条还挂着，是探测结果
过期。探测在前台每 30 秒一次、退后台完全停止，所以红条**必须**在 socket 恢复时立刻重探一次，否则它
描述的是上一个坏时刻而不是现在（HG-42）。HG-90 又补了另一条复核入口：健康档仍失败时，任一真正经
Connector 路由的非 status `/api/*` 请求拿到 2xx，也会合并触发一次 `/api/status`；**2xx 本身不改健康
结论**。排查时按时间对齐这三类行：`[health] … → healthy` 应当紧跟 `gateway.ready` 或首个恢复的
REST 成功之后，而不是落后半分钟。

**Connector 显示在线但控制通道不再处理请求（HG-90）**：Gateway 现在独立向每条 legacy/account
Connector 控制 socket 发 ping；超过 `CONTROL_HEARTBEAT_TIMEOUT_MS` 未收到 pong，会记录结构化事件
`connector.heartbeat_timeout` 并终止旧 socket，Connector 随即按既有退避重连。若手机先取消请求、
Gateway 自己超时或拒绝流式序列，Gateway 还会发 `tunnel.http.cancel`；新 Connector 记录
`http.cancelled`，并中止本地 fetch、文件读写和分块 ACK 等待。看到超时后旧请求仍持续占资源，通常说明
Gateway/Connector 尚未一起升级；滚动升级期间旧 Connector 会忽略这个新增消息，安全但不会获得取消收益。

**双向心跳反复失联（HG-219）**：先分清谁作出的超时决定。Gateway 写
`connector.heartbeat_timeout`，Connector 写 `relay.heartbeat_timeout`，并在 `relay.disconnected`
里沿用本地 `controlConnectionId`。两端日志都有 `bufferedBytes`、最近消息/ping/pong 的相对时间、
`pingWriteState`、最近 ping 排队/写出时间，以及定时器延迟（Connector `tickDelayMs`、Gateway
`sweepDelayMs`）。`pending` 表示本地写回调尚未完成，`written` 只证明本地写完成，不证明对端已收到；
收到普通消息也不能证明反向链路可用。字段缺失表示还没观测到该事件，不是距今 0 ms。计时器延迟大时，
结合该主机的负载/睡眠证据再判断，不直接归因为网络。实际部署前旧日志不会有这些字段。
M4 的 2026-10-20 只读证据与未解决边界见 `HG_219_CONNECTION_DIAGNOSTICS.md`；其托管日志在
`~/Library/Application Support/Hermes Go/Managed/logs/`，旧 `Hermes Remote/` 日志不能替代。

**故障记录随反馈一起到**：详细诊断可能被关闭，而 HG-27 和 HG-42 都是用户先发现、事后
才想起开日志——App 其实早就自己检测到了故障，只是没有地方把它留下来。现在客户端每次**自己修好**一次
停滞（`connect()` 强换，或下面那条监督者兜底），都会在一个**始终开启**的小记录里存下时间、类型和当时
的快照，最多 5 条；新建会话或模型切换等 RPC 超时也记录 `rpcId`、方法、连接 ID 和快照。记录在私有目录
跨进程保存 7 天，并在用户提交反馈时作为 `connection` 上下文送出（旧字段名 `selfHealCount` 是累计
次数，`selfHeal1..5` 是最近几条故障）。所以拿到一份写着「连不上」的报告时，**先看这个上下文**：有
`selfHealCount` 就说明这台设备确实反复停滞过，而且当时的 `[ws] snapshot` 已经在手上，不必再请用户
复现一次。健康设备不会带这个上下文。

**Connecting 但根本没有 socket（HG-42）**：上面几种停滞里，至少还有一个 socket 或一个看门狗在场。
最后一种什么都没有：`[ws] snapshot` 读作 `state=Connecting … manuallyClosed=true … watchdog=finished
socket=none`，而 `connectingFor` 一路涨到几百秒。这是**已被关闭**的客户端却停在 `Connecting`——
`onSocketClosed()` 需要一个 socket 才会触发，看门狗早已按「closed by the app」退场，于是之后每一次
`connect()` 都被打印成 `connect() no-op — already Connecting`，每一个 RPC 都以
`rpc … blocked: no gateway.ready in 15000ms` 失败。判据就是这三者同时出现：`Connecting`、
`manuallyClosed=true`、`socket=none`。

0.1.124 起这个组合不应再出现：`openSocket()` 会拒绝一个已关闭的客户端（日志写
`opening socket refused: closed by the app`），而一个超过握手超时仍然 `socket=none` 的 `Connecting`
会被下一次 `connect()` 强行换掉，写作 `connect() forcing a fresh socket — stalled: …`。看到后面这行，
说明兜底生效了、而某条路径仍然制造了停滞的 `Connecting`——把那一行连同它前面的 `close() requested`
一起带走，那是定位入口的全部线索。

**最后一道兜底：谁都不调用 connect() 时怎么办。** 上面那条要有人调 `connect()` 才生效。握手看门狗
只管「socket 开着但不说话」，退避只管「socket 死了」，三者加起来覆盖的是**我们想到过的每一条路径**
——而 HG-42 之前也是这么以为的。所以另有一个监督者，它只问一个跟成因无关的问题：**还在动吗？**
任何非终态（`Connecting` / `Reconnecting`）停留超过 `stallDeadlineMs`（> 握手超时 + 最长退避）就
写一行 `[error] connection stalled in <state> — repairing: <snapshot>` 并强制重连。它由状态本身驱动
（`collectLatest`，状态一变就取消等待），所以空闲或健康时不排任何东西。看到这一行，意味着**又有一条
没被想到的路径**造出了停滞——它已经被自动修好了，但那行快照就是下一次排查的起点，值得开条目。

**连接停下来了但没人说为什么**：`reconnect scheduled in Nms` 之后应当出现下一个
`opening socket`。若换来的是 `reconnect dropped`，那一行会说明是 App 主动关闭（对应前面的
`close() requested: …`，多半是退到后台，属正常省电）还是被更新的一代顶掉。两者都没有、日志就此
停住，才是真的异常。

**会话在 Mac 上跑着，手机却一点运行状态都没有（HG-57）**：判据是该会话**一条 `[phase]` 行都没有**，
而它的历史条数在涨（连着两次 `history(<id>) → N messages`，N 变大）。0.1.128 及更早有两条成因：
① 自愈是单向的 —— `probe` / `probeActiveRuntimes` / `resumeRunningSessions` 以及手动刷新的候选集都
要求 `phase.isActive`，于是「以为结束了其实在跑」没有任何一条路；

> **更正（HG-59，2026-09-18）：** 这里原本还写着「以为在跑其实结束了」**能**纠正。它不能。
> `probe` 成功本身从不改 phase，它只 `bindLiveHandle`；把 THINKING 拉回完成的一直只有上游推来的
> `session.info{running:false}` 一条路。上游不推时，86 次成功的 probe 一次也纠正不了 —— 那正是
> HG-59。0.1.130 起补上第二条：静默超过 `STALE_RUN_MS` 的 probe 会去读一次 REST 历史，
> 上游已落下最终回复就判 `COMPLETED_UNREAD`，写作 `cause=probe:history-settled`。
② 上游的 `sessions.changed` 没有 session id，被会话级事件路径整条丢弃，日志里表现为成片的
`unmatched sessions.changed without session id`（或多个活动 run 时的 `ambiguous … across N runs`）。
之后：`sessions.changed` 改为触发「去重新对账 / 刷新」，手动刷新无条件先探测一次。排查时若仍看到
成片的 unmatched 行，说明装的是修复前的版本。

**手机仍显示生成中，PC 同一 Gateway 已空闲（HG-155）**：前台可见聊天或手动刷新后，先找
`cause=active_list:idle`，它表示手机从 Hermes 与 PC 共用的只读实时快照确认结束；
`cause=active_list:working` / `waiting` 表示确认仍在运行 / 等待用户。若只有
`active_list … unavailable`，走旧版 Hermes 的 `session.resume` / `session.access` / 历史兜底，
记录方法错误与路由设备。完成事件后出现迟到的 `reasoning.delta` 不应再有
`COMPLETED_UNREAD→THINKING`；新一轮 `run.started` 或实时快照确认工作中才可重新运行。

**发出去了但四分钟没动静，被当成没发出去（HG-56）**：判据是 `prompt.submit` 之后有 `message.start`
（消息确实送达了），而首个 `cause=event:message.delta` 距它很久 —— HG-56 是 4 分 28 秒。这段时间里
0.1.128 及更早的聊天页只有一枚标记和一个停止按钮，用户多半会按停止再发一次，于是转写里出现两条
一样的用户气泡、日志里两次 `submit … chars=N`，两次都是真的送达。看到成对的重复 submit 夹着一次
`session.interrupt`，先按这条读，不要当成发送失败。

**消息发不出去、点重试也没用（HG-29）**：先找 `event session.reclaimed session=<id>`。有这一行，
答案就结束了 —— 上游的孤儿回收器（掉线 120 秒后触发，见第 1 问的 `ws_orphan_reap`）已经把这个会话
收走，之后 `prompt.submit` 必答 4001、跟着的 `session.resume` 必答 4007。两者在日志里都写作
"session not found"，但含义不同：**4001 是 live handle 过期（resume 一次就好），4007 是持久会话在
该 profile 的 state.db 里根本不存在（终态，重试永远不会成功）**。0.1.119 起客户端会处理这个事件：
空会话静默重建（看 `recreated … as …`），有历史的会话报终态 `SESS-001` 且不再给重试。

顺带一个**不是**故障的现象：新会话在首条消息落库前，`GET /api/sessions/<id>/messages` 一直返回
404 `{"detail":"Session not found"}`，首条消息发出后立刻变 200。这不代表 create 失败。0.1.119 起
这种 404 记在 `[history]` 而不是 `[error]`，也不再弹「无法加载历史消息」。

判读：
- 列表卡「思考中」但没有任何 `→COMPLETED_UNREAD` / `→IDLE` 行 → 终止信号一条都没到，去第 2 问。
- 有 `[lifecycle] … late=600s` → 手机睡着了，不是服务端慢；去看 `[ws] socket closed` 是否早于结束时刻。
- 有 `rejected: userTurns N<M` / `assistantTurns N<M` 连续四档 → REST 落后于本地，看第 1 问的
  `finish_reason` 是否已经 `stop`。**但 `rejected: last user turn differs` 不属于这一类** —— 它是
  文本对不上，与新旧无关，REST 往往反而**领先**本地（HG-59 里 REST 已有 47 条而本地停在 31 条）。
- `rejected: last user turn differs` 反复出现，且该会话每轮提交都带附件 → HG-59：上游把自己的附件
  记号贴在持久化的 user 行上，0.1.129 及更早要求文本完全相等，于是那个会话的每一次对账都被拒，
  连下拉刷新也一起被挡成 `BUSY`。0.1.130 起改为「远端包含本地」，与 assistant 那一支一致。
- `stale local lead expired (HG-124), accepting over: …` → 本地领先是服务端永远不会有的行（一次失败或
  中断的发送留下的）。运行时闲置且安静超过 10 分钟、快照末行又严格新于本地末行时，对账接受这份快照、
  本地那行退场。HG-124 第二轮修复之前它会**永远**被拒（20260924_102646_68e7a7：三小时里六次全量拉取
  全被拒，只有手动刷新能救），同一修复也让 open() 重进不再被 keepLive 条款丢弃覆盖性快照 —— 若日志里
  还有「重进后旧内容、手动刷新才出新内容」而**没有**这行过期日志，说明走的是别的路径，按第 1 问继续。
- 带附件的发送只留下一条 `[session] send(<id>) failed: timeout`，既没有 `prompt.submit` /
  `image.attach` 的 `rpc#` 行，也没有 `[rest]` 行 → 失败发生在**附件上传**里，不在提交里。0.1.158
  及更早上传路径一行诊断都不写，能看的只有失败时刻距 `submit stored=…` 的间隔（HG-161 是整整
  10.0s，正是 OkHttp 当时继承下来的写超时默认值）；之后每次上传都写一行
  `POST /api/files/upload?name=… ← <码>` 或 `✗ <异常类>: <消息>`，带耗时与字节数，先读它再决定
  是连接、写超时还是服务端拒绝。裸 `timeout` 是手机侧传输层的超时，**不是** Hermes 的答复——Hermes
  的拒绝会带 HTTP 码和 body。预算现在是 connect 30s < write 120s < 整次调用 10min，任何一档到点都会
  留下上面那一行。

## 第 2 问：事件丢在哪一层（HK 网关主机）

```bash
ssh kkk@mrlgs.net
```

网关 0.4.1 起写结构化 JSON 行（`GATEWAY_LOG_LEVEL`，默认 info）。**先看它**，答不上再看 2a/2b。
注意两点：① R5-D 接管后网关是容器，日志跟着**活动槽**走（`readlink /opt/hermes-go/current` 加
committed journal 能告诉你哪个槽在线；下面以 blue 为例，绿槽把容器名换掉即可；同名 systemd 单元的
journal 是同一份），旧的 `hermes-remote-gateway` 单元已停，只剩接管前的历史；② 线上跑的 0.4.0 镜像
还没有这些行，要等 0.4.1 经 R5-F1 常规发版路径上线（见 docs/DEPLOYMENT.md）。

```bash
sudo docker logs --since 2026-09-05T10:20:00Z hermes-go-gateway-blue 2>&1 | grep <会话id>
```

> **先确认版本，否则你会对着空日志找原因。** 结构化日志是 Gateway **0.4.1** 才有的，而 HK 生产
> 至今仍跑 **0.4.0**（`docs/DEPLOYMENT.md` 记着 0.4.1 需要一轮 ops 才能上）。2026-09-07 实测：容器
> 运行 42 小时，全部输出只有一行启动日志——**这一节在 0.4.1 部署前拿不到任何证据**，不是查得不够。
> 版本看 `sudo docker inspect hermes-go-gateway-blue --format '{{index .Config.Labels "org.opencontainers.image.version"}}'`。
>
> 单元名也变了：本文早先写的 `hermes-remote-gateway.service` 今天是 **inactive**，真正在跑的是
> Docker 容器 `hermes-go-gateway-blue`（`journalctl -u hermes-go-gateway-blue` 只有启动行，日志在
> 容器里）。`docs/DEPLOYMENT.md` 的对应命令尚未更新。

| kind | 回答什么 |
|---|---|
| `connector.hermes_health` | 账号模式 Connector 的首次预检、健康状态变化或 15 秒网关探测超时；`reachable` 与 `timedOut` 区分失败和超时，`durationMs` 是网关等待耗时。新版本保留已认证控制连接，20 秒后复检；新业务请求在 Hermes 不健康时返回 HTTP 502 `HR-CONN-006`。旧版网关仍可能以 `4408 preflight timeout` 在 5 秒断开。探测降级不解释 `1006` 或心跳超时，应另查网络、Mac 负载与事件循环 |
| `app.tunnel.open` / `app.tunnel.close` | 手机 socket 何时开、何时关、关时连接器是否在线、双向各跑了多少帧——"终止事件发出时有没有人在听"就看这两行 |
| `app.tunnel.revalidation_failed` / `app.tunnel.revalidation_exhausted` | 手机隧道的会话与绑定重验为何失败（HG-140 起）：空闲查询每 5 秒启动一次，单个查询超过 10 秒即以可重试 `1013` 关闭，不积压并发查询；使用升级时记录的 session，而非已轮换或过期的旧 bearer；`failureKind` 区分 `transient`（连接器瞬断、数据库抖动——容忍不踢）/`authorization`/`binding`（终态，立即 4403）/`configuration`，`accountErrorCode` 是 `HR-*` 码；`exhausted` 表示连续三次临时失败或单次超时后以 `1013` 关闭。2026-09-26 事件的 `4403 account authorization changed` 误踢在旧版无任何日志可查，这两行就是补上的审计 |
| `lifecycle.received`（`lagMs`） | 连接器→网关的延迟（实测恒 ≤1s） |
| `lifecycle.served` / `lifecycle.acked` | 手机何时来取、取到了哪几条、何时确认——`received` 到 `served` 的间隔就是手机没来取的时间 |
| `http.tunnel` | 每次 REST 隧道：路径、结果、状态、解码后字节数 `bytes`、流式分块数 `chunks`、首字节 `ttfbMs`、耗时；同一秒多次 `/messages` = 对账阶梯 |
| `connector.online` / `connector.offline` | Mac 侧连接器上下线 |

连接器侧（Mac，`~/Library/Application Support/Hermes Remote/connector.log`，`CONNECTOR_LOG_LEVEL`）
是**唯一能看到 Hermes 事件类型**的地方：`tunnel.frame` 在每个终止事件（`message.complete` /
`session.info` / `error` / `approval.request` / `clarify.request`）经过时记一行，带它走的 tunnel id；
`tunnel.close` 带 `lastTerminal`。"运行 10:31:08 结束、承载它的 tunnel 10:31:02 已关"这句话，
从这两行直接读出。

**新建会话 / 模型切换无回包**：新版诊断只对 `session.create` 和 `slash.exec` 记方法名、RPC 数字 id、
隧道 id 与耗时，不记参数或结果。手机的 `rpc#N →` / `← ok` / `timed out` 对照 Gateway 的
`app.tunnel.open.clientConnectionId`（手机快照里的 `conn`）可先找到唯一隧道，再看
`app.rpc.received`、Mac 受管 Connector 的 `tunnel.rpc.local_sent` / `tunnel.rpc.local_answer`、
Gateway 的 `app.rpc.returned`：最后出现在哪一跳，就继续排查它的下一跳。`app.rpc.returned`
表示回包已排入 Gateway 的手机 socket，不保证手机应用已读取；若背压触发关闭，此行不会写。
隧道关闭时，Gateway 的 `app.rpc.unanswered` 和 Connector 的 `tunnel.rpc.unanswered` 会逐条记下
仍未回答的前台 RPC（每条隧道最多 16 条，只有方法/id/等待时长）；这比仅看总数更容易区分是哪次操作断在中途。
Mac 当前受管服务的日志路径以
`launchctl print gui/$(id -u)/com.hermesgo.connector` 的 `stdout path` 为准，不能沿用已停用的旧
`Hermes Remote/connector.log`。`local_answer` / `app.rpc.returned` 缺失只表示没有观测到可解析的小型答复；
大于 1 MiB 的答复不解析诊断元数据，但仍照常转发，不能凭日志缺行断言 Hermes 没有回答。

部署此版本之前的时间段仍然只有起停行，退回 2a/2b：

### 2a · inbox 记录：服务端延迟 vs 手机没来取

```bash
sudo -n python3 - <<'PY'
import json,datetime
d=json.load(open("/var/lib/hermes-remote/lifecycle-events.json"))["events"]
SID="20260905_102612_6d5fd4"
for r in d:
    e=r["event"]
    if SID not in str(e.get("storedSessionId")): continue
    print(r["sequence"], e["event"], "occurred", e["occurredAt"][11:19], "recv", r["receivedAt"][11:19], "deliv", (r.get("deliveredAt") or "-")[11:19])
PY
```

时间全是 **UTC**（+8 = 北京）。`receivedAt − occurredAt` 恒 ≤1s 说明连接器→网关没有延迟；
`deliveredAt − receivedAt` 大就是**手机没来取**（Doze），不是服务端慢。`deliveredAt` 为空 = 至今没投递。

### 2b · Nginx：socket 生死与轮询节律

```bash
sudo -n grep "GET /api/ws" /var/log/nginx/hermes-edge.access.log | awk '{print $4, $9, $10" bytes"}'
```

WS 行是**连接关闭时**记录的，第 10 列是该连接累计字节。一条 868 KB、关闭于 10:31:02 的连接，
就是"承载了整轮、在结束前 6 秒断掉"的证据。

```bash
sudo -n grep "GET /api/mobile/events" /var/log/nginx/hermes-edge.access.log | grep -v ack \
  | grep -oE "05/Sep/2026:1[0-2]:[0-9]{2}" | cut -d: -f2,3 | uniq -c
```

每分钟轮询计数：活跃 1–2 分钟、静默 9–16 分钟的形态 = Android Doze。静默期内发生的完成，
手机只能在下一个活跃窗口知道。

```bash
sudo -n grep "sessions/<id>/messages" /var/log/nginx/hermes-edge.access.log | awk '{print $4, $9}'
```

历史拉取时刻。同一秒内 4–5 次 = 对账阶梯（250/1000/3000/10000 ms）或前台恢复（0/250/750/1500 ms）。

`error.log` 里若有 `upstream timed out` 才是 Nginx 掐了 socket（`/api/` 的 `proxy_read_timeout` 75s）；
2026-09-05 那次没有。

## 第 1 问：Mac 上的真相（Mac mini）

```bash
ssh -i ~/.ssh/hermes_macmini_ed25519 bs@100.119.73.80
```

只读打开（**不要**碰 WAL、不要写）：

```bash
sqlite3 -header "file:$HOME/.hermes/state.db?mode=ro" \
 "SELECT id, role, datetime(timestamp,'unixepoch','+8 hours') ts, coalesce(finish_reason,'') fin, length(coalesce(content,'')) clen, length(coalesce(reasoning_content,'')) rlen
  FROM messages WHERE session_id='<id>' AND role IN ('user','assistant') AND active=1 ORDER BY id;"
```

- `finish_reason='stop'` 的那一行的 `ts` 就是**这一轮真正结束的时刻**；`tool_calls` 行是中间步。
- `sessions.end_reason`：`ws_orphan_reap` = 被 120s 孤儿回收器收走（目前是移动端会话的主导终止方式，
  不算异常）。
- `reasoning_content` / `tool_calls` 列有值 → REST 会原样返回，App 端若看不到是 DTO 没建模
  （`Dtos.kt`，`ignoreUnknownKeys` 会静默吞字段）。
- `~/.hermes/sessions/sessions.db` 是 0 字节空壳，别看。

## 把三方对齐

按同一时间轴列表：DB 的 `stop` 时刻、inbox 的 `occurred/recv/deliv`、Nginx 的 socket 关闭时刻、
设备 `[phase]` 行。2026-09-05 的对齐结果作为范例：

| CST | DB | inbox | 手机 |
|---|---|---|---|
| 10:31:02 | | | Nginx：承载该轮的 socket 关闭 |
| 10:31:08 | `stop` | `run.completed` occurred 10:31:09、recv 10:31:08 | |
| 10:33:13 | | deliv 10:33:13 | ack + 对账突发；气泡此时仍「生成中」→ HG-6 |

对齐后如果**每一层都对、只有手机显示错**，是状态机问题（0.1.93–0.1.96 修的那一类）；
如果**手机根本没收到**，是传输问题（Doze / FCM 那条线）。

## 不要做的事

- 不要用带鉴权的方式打 dashboard 端点，也不要在会话里处理任何凭据；DB 只读 + 读源码足够。
- 不要在集成 worktree 里改任何东西；排查是只读的。
- 不要把服务端时间和手机时间直接相减当作服务端延迟：`late=` 已经包含了两台设备的时钟差，
  只能作量级判断。

相关：`docs/SMOKE_TEST.md`「Session state consistency」一节、`docs/DESIGN.md` §5.4 / §5.15。


## 历史条数在压缩后骤减（HG-224）

先对齐同一会话的 `history(id) → N messages`，不要把它当作用户提问数：它是映射后的消息条数，
工具行/摘要还会被过滤或合并。HG-224 的附件在 22:14 对账为166条，22:15:57重开只剩38条，
截图中“我的提问”为4条；这是强线索，尚不能单凭日志证明原记录已删除。

核对历史请求是否带 `include_compacted=true`。旧版默认只查活动上下文；压缩归档后，即使再次上滑、
提问列表翻到头也拿不到归档记录。新客户端的显示历史包括压缩归档但不包括 Undo/Rewind 移除项，
并按上游逻辑顺序读取（行 ID 可能变大后再变小）。旧 Android 缓存会重读一次。
`HR-SYNC-001` 也可能表示分页交界在请求途中变化；重试先同步最新页，不需要重启或改写数据库。
事故 Mac 未明确时保留这一步为未核验，不把本机另一个 Hermes 的源码当作事故主机事实。

## HG-244 negotiated lanes

With both transport-isolation flags enabled, correlate `relay.link_state` / `connector.link_state` by lane and the existing business connection ID. A control reconnect is not a business disconnect. At 15 seconds without a matching round trip the lane is suspect; at 45 seconds only that lane is rebuilt. Missing local reports become unknown after 60 seconds, distinct from a protected local read returning an authentication failure. Do not infer Hermes failure from a Gateway database-write error. Bulk work waits at its producer; own rate reduction cannot reclaim bandwidth consumed by Baidu Netdisk. See `HG_244_CONGESTION.md` for the verification matrix and remaining real-network checks.

Lane transitions include `cause` (`write_queue`, `round_trip_missing`, `round_trip_slow`, `round_trip_deadline`, `round_trip_valid`), `rttMs`, `pendingAgeMs`, and `lastRoundTripAgeMs`. Local-health transitions include `localState`, `localReason`, `healthAgeMs`, and `healthSequence` when an observation is present. These are transport/service measurements, not a diagnosis that a particular third-party process caused the delay. Credentials and chat contents are excluded.


## HG-270 创建回包排查

用 Android 的连接 ID 对应 Gateway 的 `app.tunnel.open`，再用 tunnel 和 RPC ID
对照 `app.rpc.received`、`app.rpc.send_started` 和 `app.rpc.send_completed`。
发送回调成功仅表示 Gateway 本机写入完成。Android 的 `create-reply` 记录区分
匹配、迟到和旧连接。等待期间的不可解析文本帧和二进制帧只记录帧类别，不能据此
把这些帧认定为该回包。用隔离测试会话在实际问题网络上比对，不采集消息正文。

### HG-284 · Android 连接阶段

账号刷新、设备读取、状态请求失败与公开检查可查看 `[net]` 下的 operation、stage、
connection、http、result、elapsedMs 和 net。dns、tcp、tls、http、response 是最后观察到的阶段，
不是责任方。http=0 表示未记录响应状态。dialed 表示曾尝试拨号，reused 表示获得连接前未观察到
拨号，unknown 表示未观察到连接分配。不要从缺失事件推定解析失败或缓存命中。
公开检查与账号请求使用隔离客户端。账号刷新可被多个调用者共享，端点准备失败次数不等于
握手次数。net 是记录时的默认网络快照，不能证明单个请求经过 VPN。按进程分段核对，
不要把应用重启与网络切换当作同一变量。原机对照步骤见 ANDROID_SMOKE.md 的 HG-284。
