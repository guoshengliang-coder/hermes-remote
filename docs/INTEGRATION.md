# 子项目集成规则（INTEGRATION.md）

> For agents: this is the cross-subproject integration contract, written in Chinese (the product
> owner's working language — the same deliberate convention as `docs/DESIGN.md` and the
> `docs/CLOUD_GATEWAY_R*` documents). `AGENTS.md` is the canonical agent policy and routes here;
> this document does not repeat it. Per-subproject release detail lives in the documents named in 表 1.

本仓库是单仓库多子项目：`android/`、`desktop/`、cloud（`gateway/` `connector/` `protocol/` `ops/`
`release-server/` `deploy/`）共用一条 `main`。它们的**发布物、版本真相源、门禁、可回滚性**四项全不
相同，所以"集成"对三者根本不是同一件事。本文用三张表把判断写死，避免每次临场发挥。

## 表 1 · 子项目基线

| | Android | Desktop | Cloud | Web |
|---|---|---|---|---|
| 路径 | `android/**` | `desktop/**` | `gateway/**` `connector/**` `protocol/**` `ops/**` `release-server/**` `deploy/**` | `web/**`（独立 npm 包，自带 lockfile，**不是**根 workspace） |
| 发布物 | 签名 APK + 公共发布索引 | `.app` / `.dmg` | HK 主机上**运行中的服务** | `web/dist` 静态包，放到 HK 主机的 `WEB_APP_DIR`，由 Gateway 在 `/app/` 托管；**不进 Gateway 镜像** |
| 版本真相源 | `android/app/build.gradle.kts` 的 `appVersionName` / `appVersionCode` | `desktop/Packaging/Info.plist` 的 `CFBundleShortVersionString` / `CFBundleVersion` | `gateway` `connector` `protocol` 三个 `package.json` 的 `version`，外加 `gateway/release-contract.json` | `web/package.json` 的 `version` |
| 门禁 | `scripts/package-debug-apk.sh` → `scripts/publish-android-apk.sh` | `npm run desktop:assets:test` / `desktop:test` / `desktop:app`（需 macOS）；发布清单走受保护 `desktop-release` environment 与 `scripts/publish-desktop-release.sh` 的验签、完整公网回读、指针切换/回滚门禁 | `npm run build && npm test`；生产变更走 R4 候选 → 切换 → 回滚状态机 | `cd web && npm ci && npm run typecheck && npm test && npm run build`；发布：`scripts/publish-web-app.sh`（打包 → 上传版本目录 → 校验哈希 → 原子切换软链接，`--rollback` 回滚）；首次启用走 R5-F7（`docs/DEPLOYMENT.md`），需要 Gateway ≥ 0.4.17 |
| 可回滚 | **否** —— Android 禁止覆盖降级，只能 roll-forward | app 装回旧包；发布清单用稳定指针成对恢复上一版 | 是，见 `release-contract.json` 的 `rollbackSupported` | 是，把 `current` 软链接切回上一版本目录，不重启 Gateway；Service Worker 对页面走网络优先，回滚随下次打开生效 |
| 细则文档 | `docs/APP_UPDATE.md`、`docs/SIGNING.md` | `docs/DESKTOP_PHASE0.md`、`docs/DESKTOP_TEST_PLAN.md`、`docs/DESKTOP_RELEASE_CHANNEL.md` | `docs/DEPLOYMENT.md`、`docs/CLOUD_GATEWAY_R4_PLAN.md` | `docs/ACCOUNT_MODE_API.md` §8（浏览器访问与托管）、`docs/ACCOUNT_MODE_SECURITY.md` §4、`docs/DESIGN.md` Web 章节 |

Web 与 Cloud **解耦发布**：只改 `web/**` 只发 Web 包，Gateway 不动；只改 Gateway 不动 Web 目录。
两边版本可以错开，Web 靠 `/v2/capabilities` 的 `accountAuth.webDeviceAccess` 判断 Gateway 是否支持，
不支持时提示而不是报错。改了 Web 依赖的 Gateway 接口时按兼容顺序先发 Gateway、再发 Web。
CI 的 `web` job 由 `web/**` 触发，也由 Web 直接调用的 Gateway 文件触发（见
`scripts/ci/changed-components.mjs` 的 `WEB_CONTRACT_FILES`）。

HG-200 的 `website/**` 是独立官网服务，**不是** `web/**` 的 Web App，也不是 Gateway 镜像的一部分。
官网门禁为 `cd website && npm run check && npm test`，使用独立 `website.yml` CI；发布目标为
`https://go.mrlgs.net`，生产发布仍需用户明确授权，步骤与回滚见 `docs/WEBSITE.md`。
官网只读取既有 Android/Desktop 发布索引，不发布客户端、不改变任何客户端或 Web 准入。
新增 `HR-SITE-*` 码仅由官网消费；Android、Desktop、Web 与 Cloud 的已有码和协议均不变。

`scripts/` 与 `docs/` **按文件归属，不按目录** —— 它们是三边工具混放：

- **android**：`scripts/android-release-train.mjs`、`scripts/package-debug-apk.sh`、`scripts/publish-android-apk.sh`、
  `scripts/bump-android-release.mjs`、`scripts/import-android-release-history.sh`、
  `scripts/lib/release_metadata.py`、`docs/DESIGN.md`
- **cloud**：`scripts/hermesctl.mjs`、`scripts/production-monitor.mjs`、`scripts/deploy-*.sh`、
  `scripts/bootstrap-release-server.sh`、
  `scripts/test/**`、`docs/CLOUD_*`、`docs/DEPLOYMENT.md`
- **集成**：`scripts/merge-when-green.mjs`（合并闸，见表 3）
- **共用**：`scripts/dev/**`、`scripts/mock-hermes*.mjs`（本地联调工具；不阻断合并，但改动要在提交
  信息里说明，因为三边都可能依赖它复现问题）

## 表 2 · 改了什么 → 判定

| 触发条件 | 判定 | 要求 |
|---|---|---|
| 改动只落在一个子项目，且未触及下方契约面 | 🟢 **绿** | 直接合。只跑该子项目的门禁基线 |
| 触及任一**契约面** | 🟡 **黄** | 同一分支内必须交代其他各侧（Android、Desktop、Web）：要么一起改，要么在提交信息里写明为何不需要改 |
| 改动任一**版本真相源**，或 `gateway/release-contract.json` | 🔴 **红** | 只能由集成 agent 处理，进表 3 的版本闸与发布闸 |

**契约面清单**（刻意保持在 5 条以内 —— 清单一长就处处黄灯，人会学会无视它；宁可漏一两条靠事故补）：

| 文件 | 为什么是契约面 |
|---|---|
| `protocol/src/index.ts` | 线上协议本体，含 `PROTOCOL_VERSION` / `ACCOUNT_CONNECTOR_PROTOCOL_VERSION` |
| `gateway/release-contract.json` | `minimumClients` / `protocolVersions` / `databaseSchemaVersion` |
| `gateway/src/gateway-http-router.ts`、`gateway/src/account/*-http-controller.ts` | Android、Desktop 与 Web 直接调用的 REST 面 |
| `android/app/src/main/java/com/hermes/client/data/network/Dtos.kt`、`HermesRestApi.kt` | 上述协议在 Kotlin 侧的**手抄镜像** |
| `docs/ERROR_HANDLING.md` | `HR-*` 码表；已发布的码不可复用于其他条件 |

**Cloud 兼容性硬规则**：任何使**已发布**的 Android 或 Desktop 版本无法继续工作的改动，必须在同一次
改动里更新 `minimumClients`；且 `minimumClients.android` **不得高于**公共发布索引
`latestVersionCode` 所对应的版本 —— 否则等于把现有测试者全部锁死在无法升级的状态。

## 表 3 · 三个闸

2026-11-05 用户批准的唯一纯升版 CI 例外：严格三文件元数据 PR 可由 BASE 提交中的校验器与
该 BASE 的成功 main CI 共同决定，省去该 PR 的 Android 单测与 lint。不确定时仍完整检查；
main、本地 `prepare` 和正式 package gate 不变。纯升版仍是红灯，版本确认与发布授权仍分别执行。
具体条件见 [ANDROID_RELEASE_METADATA_PLAN.md](ANDROID_RELEASE_METADATA_PLAN.md)。

"合并""升版""发布"是三件独立的事。**不要用一条指令同时触发它们** —— 绝大多数改动只需要过第一个闸。

| 闸 | 回答的问题 | 谁决定 | 前置条件 |
|---|---|---|---|
| **合并闸** | 能不能进 `main` | 集成 agent | PR 检查全绿；表 2 判定为绿，或黄灯已按要求交代。用 `scripts/merge-when-green.mjs <PR>` 执行：等全部检查、合并、再等 `main` 检查；红灯改动须加 `--allow-red` |
| **版本闸** | 要不要升版、升哪个子项目、升哪一位 | 集成 agent 提议，**用户确认** | 该子项目确实要交付新发布物。纯文档或纯服务端改动不升 Android 版 |
| **发布闸** | 要不要发布、发到哪 | **必须用户明确授权** | Android 走 `docs/APP_UPDATE.md`；Cloud 走 `docs/DEPLOYMENT.md` 与 R4 状态机；Desktop 需签名 + 公证 + 干净机器启动全部通过才算发布 |

**追远端判据**（合并闸的补充）：当 `origin/main` 领先于本地时，先确认三件事再合并 ——
(a) 双方是否改了同一个版本真相源；(b) 改动文件集是否相交；(c) 是否跨子项目。
三者皆否可直接合并；任一为是则停下，通过编排 agent 协调。

单仓单 `main` 意味着子项目之间**文件不重叠但发布节奏串行**：发一个 Android 版之前可能需要先合入
无关的 cloud 提交。这是 monorepo 的固有性质，不是异常，按上述判据处理即可。

## 已知盲区

表 2 的判定只能抓**结构耦合**（改了哪些文件），抓不到**语义耦合**。

具体地：`protocol/` 是 TypeScript，只有 `gateway/` 通过 import 消费它；Android 用 36 个手写
`@Serializable` Kotlin DTO 重述同一份协议，Desktop 用 Swift —— 二者都**没有**对 `protocol/` 的依赖。
因此在 gateway 内部改掉一个 JSON 字段名（文件全部落在 `gateway/` 内），判定必然是绿灯，而 Android
会在运行时静默解析失败。同理，`release-contract.json` 的 `minimumClients` 目前只被 TypeScript 侧读取，
Android 与 Desktop 没有任何代码校验它。

**契约面清单是唯一防线，它的质量决定整套规则的质量。** 两条计划中的缓解，均需独立立项：

1. **协议单一真相源** —— 由 `protocol/` 生成 Kotlin DTO，消除手抄
2. **跨端契约测试** —— Android 侧保存真实 Gateway 响应样本做解析回归，让字段变更在对面直接变红

在这两条落地之前，不要把本文的判定当作完备的安全网。

HG-192 adds a packaged offline table-chart renderer shared by Android and Web at
`android/app/src/main/assets/table-chart/`. `web/vite.config.ts` emits those exact four files;
CI selects both clients when that directory changes. Gateway serves the fixed chart document
with an opaque script-only sandbox and no connect permission; the normal Web shell only adds
same-origin frame permission. Deploying the Web bundle therefore also requires this Gateway
CSP change. No shared wire protocol, upstream RPC, Connector or Desktop contract changes.

## MissionGo 发布批次

Hermes GO 的发布前置走本仓库的 `node scripts/release-readiness.mjs --candidates <完整分页JSON> --batch <原批次JSON>`。
使用包含最新 `origin/main` 的独立工作树。输入保持完整，包括无需发布记录。合并后传入原批次完整工具响应，预检用其中的 `recovery` 核对候选身份转换。该入口只读，绑定当前 GitHub
主线、实际 PR head、冻结范围及本仓库发布工具的 Git 对象。它不要求覆盖其他产品的全机发布工具安装。

对本仓库的 Android、Desktop 内测和 Web 批次，`node scripts/hermes-release-publish.mjs` 校验精确 `--head`、全量
`--candidates`、同份候选的 `--candidates-digest` 与产物范围（`--android-version <version>` 、`--desktop-version <version> --desktop-config <file>` 和／或
`--web`）。默认只检查。经发布授权后加 `--publish`，依次执行所选的 Desktop 内测发布、Android 官方标签发布与 Web 原子切换。
含 Gateway、Web 和 Android 的批次另传 `--gateway-manifest <绝对路径>`，指向相同 main 提交的
Gateway OCI 清单和同目录归档。先执行不带 `--publish` 的完整覆盖检查，核对版本、来源和归档哈希。
登记发布开始后，按 `docs/DEPLOYMENT.md` 的 R5-F1 独立部署 Gateway，确认已提交并完成公网验证。
刷新候选和覆盖证据后，携带相同清单执行 `--publish`。入口只读核对生产 current 清单和公网版本，
再发布 Web 并回读公开首页，重新核对 Gateway 后发布 Android。任一失败立即停止，按实际结果对账。
组合入口以 `--expected-head` 固定 Android 标签提交，主线前移即停止并重新核对。
此组合不含 Desktop，不提供自动部署 Gateway 或重试已发布部分的能力。

它要求每条待发布交付的实际合并提交都包含在本次产物来源中。遇到未知来源、范围或其他产物时停止。
发布后还必须独立核实公开产物并完成原批次逐项交接。成功退出不能代替发布凭据或人工验收。

无条目交付由原批次 recovery 的唯一转换核对交付 ID、修订、PR、head 和落地提交。
Desktop 配置是本机 JSON，字段为 receipt、dmg、notes-file、evidence-dir、compatibility（绝对路径）
及 ssh-target（user@host）。使用当前主线新包的验证回执。默认只读核验 DMG、签名和兼容证据。
正式发布由官网内测入口完成上传与索引回读。多端无法原子发布，任一失败即停止，核实已生效的索引、
标签与凭据后再决定后续范围，禁止直接重跑全批。

PR #827 的会话分享官网边缘路由使用 `--website-transcript-edge`，同时传入 Web 和 Gateway 发布参数。
此参数将官网纳入全量候选覆盖。按 `docs/TRANSCRIPT_LINKS.md` 部署并验证 Nginx 路由。
组合入口切换 Web 后、继续 Android 发布前，从官网回读图表框架的完整文件与精确 CSP，并验证无效图表数据请求返回带隐私标头的 404。
官网首页和其他静态产物的发布继续使用官网原有流程。
