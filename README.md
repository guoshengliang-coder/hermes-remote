# Hermes GO

Your AI agent, in your pocket. Hermes GO securely connects the mobile app to Hermes running on your Mac, without exposing the Mac to the public internet or requiring Tailscale or a VPN. The Mac companion is called **Hermes Go Desktop**.

```text
Hermes GO Mobile -- HTTPS/WSS --> HK Gateway <-- outbound WSS -- Hermes Go Desktop --> localhost Hermes
```

## Status

The repository contains the first relay MVP:

- `android/` — Kotlin/Compose client derived from the pinned `adebnar/hermes-android` GPLv3 base
- `gateway/` — public HK relay with app/connector authentication, a Hermes-compatible facade, and a durable mobile event inbox
- `connector/` — outbound-only macOS agent with Basic Auth, Cookie, WS Ticket, REST/WebSocket forwarding, read-only task lifecycle observation, and a startup check of the local Hermes against the app's REST contract (`docs/HERMES_CONTRACT.md` §2)
- `desktop/` — native macOS menu-bar GUI with account sign-in, managed setup/upgrade and diagnostics; current source removes legacy Token pairing and observation mode (release pending)
- `website/` — mobile-first official site for `https://go.mrlgs.net`, with server-verified download invitations, release discovery and onboarding; publication is a separate authorized gate (`docs/WEBSITE.md`)
- `protocol/` — shared wire-message types and validation
- `deploy/` — Docker and macOS launchd templates
- `docs/` — architecture, intake checklist, and local smoke test

The first HK + Mac mini deployment and its verified operations are recorded in `docs/DEPLOYMENT.md`.

## Agent collaboration

Hermes may coordinate Codex, Claude Code, and other agents on this repository. Every agent must read
`AGENTS.md` before changing the project. `CLAUDE.md` provides the Claude Code entry point; `AGENTS.md`
remains the single source of truth for concurrency, security, testing, Android versioning, APK delivery,
and deployment rules.

## Local smoke test

1. Install Node.js 20 or newer.
2. Copy `.env.example` values into your shell or local `.env` files. Never commit real tokens.
3. Run `npm install` and `npm run build`.
4. Start the gateway with `APP_TOKEN=dev-app CONNECTOR_TOKEN=dev-connector npm run dev:gateway`.
5. Start the mock connector with `CONNECTOR_TOKEN=dev-connector HERMES_MODE=mock npm run dev:connector`.

See `docs/SMOKE_TEST.md` for the WebSocket test message.

Production clients use a single HTTPS/WSS edge at `https://mrlgs.net` on port 443. Nginx routes
Gateway and release paths to private service ports; see `docs/ENVIRONMENT.md`.

The first Hermes Go Desktop slice is documented in `docs/DESKTOP_PHASE0.md`. Its GUI, tests, design
contract, and concept images live alongside the existing system; it does not modify Hermes or start a
second Connector.

The historical Google-account onboarding, one-account/one-Connector rule, multi-phone client behavior,
legacy migration, and shared acceptance matrix are documented in `docs/ACCOUNT_MODE_DESIGN.md`.
The corresponding work breakdown, dependencies, estimates, test gates, and staged rollout are in
`docs/ACCOUNT_MODE_IMPLEMENTATION_PLAN.md`.
The proposed Android/Web account-data sync inventory, offline/conflict model, migration boundaries,
and staged acceptance plan are in `docs/ACCOUNT_DATA_SYNC_PLAN.md` (HG-216). It is a documentation
proposal; it does not implement sync or replace the current local-state contracts.
The P0 executable contract, approved follow-up decisions, and the still-unmet full-read-version
gate are in `docs/ACCOUNT_DATA_SYNC_P0.md`; its reference model runs only in tests.
The default-off P1a account-profile runtime and its rollout boundaries are documented in
`docs/ACCOUNT_DATA_SYNC_P1A.md`; other planned entities remain gated.
The separate pin-incarnation gate and reproducible upstream restore counterexamples are in
`docs/ACCOUNT_DATA_SYNC_PIN_IDENTITY.md`; cloud pin sync has not been implemented.
The I0 implementation contracts are split into `docs/ACCOUNT_MODE_API.md`,
`docs/ACCOUNT_MODE_SECURITY.md`, `docs/ACCOUNT_MODE_MIGRATION.md`, and
`docs/ACCOUNT_MODE_TEST_PLAN.md`; all are explicitly non-production until their go/no-go gate passes.
Current local I1 evidence, including the passed disposable-PostgreSQL gate, is recorded in
`docs/ACCOUNT_MODE_I1_TEST_RECORD.md`.
The completed local I2 binding, V2 Connector, account-aware routing, and multi-phone lifecycle backend gate is recorded in
`docs/ACCOUNT_MODE_I2_TEST_RECORD.md`.
The local I3-A Desktop account-client slice and its remaining live OAuth/binding gates are recorded in
`docs/ACCOUNT_MODE_I3_TEST_RECORD.md`.
The accepted next-stage account expansion—an email-code-only first release, up to three owned Macs,
whole-device sharing, a Web account center, and clean-Mac Desktop bootstrap—is specified in
`docs/ACCOUNT_PLATFORM_EXPANSION.md`. It extends the existing local account baseline without enabling
production features or changing Android until its later adoption gate. Google and Apple are deferred
providers; the existing Google implementation remains behind an independent default-off flag.
The Desktop E4-B signed-release, atomic-install, LaunchAgent, and rollback contract is documented in
`docs/DESKTOP_RELEASE_MANIFEST.md`; local automated evidence is in `docs/DESKTOP_E4_TEST_RECORD.md`.
For Connector updates, see [component signing and the M4 signing host](docs/DESKTOP_RELEASE_CHANNEL.md#connector-component-signing).
The follow-up plan for environment preflight, exact safe reuse, a shared component store, and
on-demand browser/speech/document capabilities is in `docs/DESKTOP_COMPONENTIZED_INSTALL_PLAN.md`.
The default-off E5 whole-device sharing implementation and its remaining live-provider, interactive
Web, multi-node, and physical acceptance gates are recorded in `docs/ACCOUNT_MODE_E5_TEST_RECORD.md`.
The default-off E6 secure Web-session foundation, first same-origin interactive account-center
slice, and remaining physical/staging gates are recorded in
`docs/ACCOUNT_MODE_E6_WEB_SESSION_TEST_RECORD.md`.
Credential-free mail-domain DNS audit and explicitly confirmed Resend staging delivery probes are
available through `npm run ops:email-domain` and `npm run ops:email-staging`; neither command deploys
or enables account mode.
The local E7 email-first Desktop flow, scoped phone-removal reauthentication, replay safety, and
remaining live-mail/packaged-device gates are recorded in
`docs/ACCOUNT_MODE_E7_DESKTOP_TEST_RECORD.md`.
The local E8 Android email-code, explicit owned/shared-Mac selection, transport-isolation, and
conversation-affinity evidence is recorded in `docs/ACCOUNT_MODE_E8_ANDROID_TEST_RECORD.md`.
The stable server contract, compatibility invariants, and coordinated physical cutover checklist for
the active Android adoption branch are summarized in `docs/ANDROID_ACCOUNT_HANDOFF.md`.
The default-off E9 permanent Cloud-account deletion state machine, Web/Desktop confirmation,
cross-account sharing cleanup, and remaining privacy/physical/deployment gates are recorded in
`docs/ACCOUNT_MODE_E9_TEST_RECORD.md`.
The product/privacy/support sign-off surface is `docs/ACCOUNT_DELETION_REVIEW.md`; it must be complete
before any account-deletion rollout flag is enabled.
The behavior-preserving Cloud Gateway modularization and its staged release gates are tracked in
`docs/CLOUD_GATEWAY_REFACTOR_PLAN.md`.
The staging-only R3 Cloud Ops command contract and its completed ephemeral deployment-test gates are documented in
`docs/CLOUD_GATEWAY_R3_OPS.md` and `docs/CLOUD_GATEWAY_R3_TEST_RECORD.md`.
The staging-only R4 safe-upgrade design and completed isolated staging/fault-injection evidence are documented in
`docs/CLOUD_GATEWAY_R4_PLAN.md` and `docs/CLOUD_GATEWAY_R4_TEST_RECORD.md`.
The production-promotion work is deliberately separate from those staging commands. Its completed managed-Gateway
adoption, read-only audit contract, legacy recovery boundary, and still-pending PostgreSQL/account actions are
tracked in
`docs/CLOUD_GATEWAY_R5_PLAN.md`; the R5-C4 disk/backup status and local-alert contract is in
`docs/CLOUD_GATEWAY_R5_MONITORING.md`, the R5-D production managed-baseline adoption contract is in
`docs/CLOUD_GATEWAY_R5_MANAGED_BASELINE.md`, and the R5-E encrypted PostgreSQL/off-host restore contract is in
`docs/CLOUD_GATEWAY_R5_DATABASE_RECOVERY.md`.
R5-E1 through R5-E7 have completed the least-privilege PostgreSQL 18/schema 7 setup, encrypted production
capture, Mac off-host restore rehearsal, evidence-bound status activation, production freshness monitoring,
and deployment of the daily capture/hourly off-host recovery loop. R5-E7A repaired the minimal-PATH Mac
LaunchAgent issue found by the first scheduled cycle; that generation's restore, activation, acknowledgement,
and following production monitor passed. Account enablement remains disabled pending the separate R5-F go/no-go.
The default-off R5-F4 source operator can now advance an already committed single-Mac account runtime to the
multi-device route/flag contract with exact rollback before any second binding is created. Its merge does not
authorize production execution or bind another Mac.

Android now uses email-code account sign-in exclusively. HG-237 retires Relay URL/App Token,
password, ticket and QR setup plus credential fallback. Upgrade removes retired secrets without
removing the encrypted account session. Device requests use the Hermes GO bearer and the selected
Mac route; signing out returns to account sign-in. The Mac Hermes credential stays on the Mac.
Each conversation retains its originating Mac, so changing the default device never moves history.
Ambiguous prompt delivery is shown as “Delivery unknown” with a status query, remains durable, and
no longer blocks history synchronization. See `docs/HG_237_SEND_RECOVERY.md` for evidence and limits.

## Security baseline

- The Mac connector creates an outbound connection; no Mac port is exposed.
- App and connector credentials are separate.
- Production traffic must use TLS (`wss://`).
- Secrets are supplied through environment variables and are excluded from Git.
- Pull requests run gitleaks plus Semgrep Community Edition in a digest-pinned, read-only CI job;
  Semgrep telemetry is disabled and the job receives no repository secrets.
- The deployed legacy MVP remains single-user and single-Mac; capability-gated multi-device and
  sharing work is local-only until its separate rollout gates pass.
- Attachment uploads are capped and stored transiently on the Mac; output files stream with
  acknowledged backpressure instead of crossing the control channel as one oversized message.

HG-240 adds optional instance-owned model favorites and visibility for compatible Hermes runtimes. Old Hermes remains explicit independent mode. Previous account/local favorites require confirmation to import and remain intact; saved reasoning remains account-owned. See `docs/INSTANCE_MODEL_PREFERENCES.md` for the paired upstream dependency, owner-only writes, conflict and rollout boundaries. Source implementation is not publication.

HG-244 adds opt-in control/business connection isolation, congestion-aware heartbeats, a shared bulk-transfer budget and process-owned local Hermes health observations. Both Gateway and Connector must enable `CONNECTOR_TRANSPORT_ISOLATION=1`; the default remains compatible single-connection behavior. See [the implementation and rollout plan](docs/HG_244_CONGESTION.md) for thresholds, client behavior, validation and remaining field acceptance.
