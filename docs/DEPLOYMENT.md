# MVP deployment

## HG-290 device API response buffering (pending deployment)

Only the generic device API location disables proxy response spill to disk. Memory buffers and JSON
gzip remain enabled. A slow reader can now keep upstream requests open longer. In a local HTTP/1.1
test with an unwritable proxy temp directory, all four concurrent slow downloads (plain and gzip)
failed before the change and matched the original bytes after decoding with the new directive.

Under separate production authorization, hold the deployment lock and back up the live include.
Render the device routes with `renderMultiDeviceNginxRoutes()` from the approved integrated commit.
Compare against the live include and stop on drift beyond the directive and comment. Replace only
that include, preserving permissions, run `nginx -t` and reload after success. Do not replay initial
rollout. Routine Gateway updates do not apply this file. Until it matches, exact-content preflights
for identity, sharing, Web and push operations can block. Never bypass those checks.

Verify include equality, slow concurrent plain/gzip history lengths and decoded hashes against a
stable fixture, WebSocket and file streams, temp errors, latency and upstream occupancy. On failure
restore the backup under lock, retest configuration and reload if the changed config was activated.
Repeat health and route checks and record the restored drift.

## HG-283 publication

On 2026-12-22 [PR #797](https://github.com/guoshengliang-coder/hermes-remote/pull/797)
shipped conditional reads for session lists and recent chat previews. Both version PRs
(#798 and #799) passed their PR and main gates.

| Artifact | Source | Production verification |
| --- | --- | --- |
| Gateway 0.4.44 | `6535fbfd64e9` | R5-F1 committed to green, public capabilities matched and relay health returned 200. Rollback version 0.4.43. |
| Android 0.1.214 (215) | `b42ff10f0708` | [Package gate](https://github.com/guoshengliang-coder/hermes-remote/actions/runs/50962970330) passed. Full public download matched size, hash, package, version and certificate. |
| Connector 0.1.23 | `6535fbfd64e9` | [CI candidate](https://github.com/guoshengliang-coder/hermes-remote/actions/runs/50960418106) and Node 22.23.2 published together on component channel 0.4.20. |

The [M4 signing procedure](DESKTOP_RELEASE_CHANNEL.md#connector-component-signing) used
the existing key under a one-publication exception. The components-only publisher tagged
`desktop-components-v0.4.20` on `b42ff10f0708`. Public readback verified the signature,
both archives and Connector BUILD-IDENTITY. Manifest SHA-256 was
`d770c790733e354d6e36ad01930071867d6b207951529b430240d5940f41feae`.
Component 0.4.19 was retained for rollback. The legacy index stayed at 0.4.12.
No Desktop app was published or installed. The running Connector on the M4 was unchanged.
HG-283 entered pending verification. Device behavior and latency remained unverified.

## HG-270 Gateway 0.4.43 release preparation

Gateway 0.4.43 records whether the local WebSocket send callback completed for a session creation
reply. It logs the tunnel and RPC identifiers and a success flag. Pair these events with Android
0.1.208 diagnostics to locate a reply that the phone did not confirm. The callback alone does
not prove delivery to the phone.

Use the exact successful main OCI Gateway and operator bundles with the R5-F1 production
candidate, smoke, switch and observation gates. Preserve schema 20, protocol versions, minimum
clients, production flags and the previous slot. Android uses its independent release gate.
Connector, Desktop and Web require no release for this change.

## HG-257 release preparation — 2026-11-16 (authorized)

The owner requested merge/publication of the full HG-257 delivery. Allocate Gateway 0.4.42 and
Connector 0.1.21, component channel 0.4.17 (Node 22.23.2 + Connector only). Android is prepared
independently as 0.1.200 by the official release train; Web keeps its source-qualified release ID.
Publish the archive browser allowlist Gateway before Web. Connector is required for rename/delete;
client-only publication cannot deliver the Mac-side adapter. No upstream Hermes core/patches,
schema, protocol versions, minimum clients or production flags change.

Use exact green main OCI Gateway/operator bundles and the normal R5-F1 slot switch/public smoke
and observation gates. Component manifests require the existing trusted key and public byte/hash
verification. Protected GitHub signing credentials are missing at preparation time; historical local
signing exceptions do not authorize this release. No private key is copied or generated. This is
version preparation, not publication. Physical phone/browser and Basic Auth Console acceptance
remain outstanding; active-delete/title restrictions and legacy non-CAS races remain.

## Gateway 0.4.41 release preparation — 2026-11-14 (authorized)

The owner requested merge/publication of HG-254 and explicitly confirmed Gateway 0.4.41.
Full release-candidate coverage also includes HG-250 (#721): publish its browser session
mutation-fence allowlist before the updated Web bundle. This routine release includes the
already-merged avatar size wording correction and voice-proxy test restructuring; it adds no
new feature implementation. Keep schema 20, protocol versions, minimum clients and production
flags unchanged. Use paired Gateway/operator bundles from one successful main Gateway OCI
run, verify archives before/after transfer, then run the existing R5-F1 candidate/switch/public
smoke/observation gate with the prior slot retained. Web and Android publication use their
independent gates. Preparation is not production success; physical-device and real-account
acceptance remain outstanding.

The first production-shaped relay was installed and verified on 2026-08-29. The production
hostname was migrated to `mrlgs.net` on 2026-08-30.

## Installed services

- HK Gateway: `/opt/hermes-remote`, managed by `hermes-remote-gateway.service`
- Gateway configuration: `/etc/hermes-remote`, with separate service-readable token files
- Public endpoint: `https://mrlgs.net` (HTTPS/WSS 443)
- Edge router: Nginx on 443; Gateway upstream `127.0.0.1:8444`, release upstream `127.0.0.1:9443`
- Mac Connector: `~/Library/Application Support/Hermes Remote`
- Connector service: `~/Library/LaunchAgents/com.hermesremote.connector.plist`
- Connector control-channel heartbeat: bidirectional. The Connector's 15-second ping detects a
  broken network path; the Gateway's 5-second ping with a 15-second timeout also evicts a connected
  Connector whose event loop has stalled, allowing its normal reconnect loop to recover the route.
- Hermes credentials remain only in the existing `~/.hermes/.env`

The deployment did not alter Xray, DERP, Hermes configuration, UFW, or the host firewall.

The Gateway certificate contains both `mrlgs.net` and the previous sslip.io hostname so existing
Android installations remain connected during migration. Certbot renewal uses standalone HTTP-01;
its certificate-specific hooks briefly stop and restart DERP around the challenge, and the deploy
hook copies the renewed certificate into `/etc/hermes-remote/tls` before restarting the Gateway.

## Verification completed

1. A wrong app token returned HTTP 401.
2. Authenticated `/api/status` traversed Gateway → Connector → Hermes and returned Hermes `0.20.6` with overall status `ok`.
3. `/api/ws` returned `gateway.ready`.
4. JSON-RPC `session.create` completed with a real Hermes session ID.
5. Both systemd and launchd were confirmed running after installation.

## Operations

Gateway health (the JSON includes `connectors` — the attached-connector count — and `devices`,
a `[{deviceId, online}]` list added for the app's remote-device tile):

```bash
curl https://mrlgs.net/relay-health
```

Gateway status and logs. Since the R5-D adoption the Gateway is a container run by the active
slot's systemd unit (the slot names are private configuration; `readlink /opt/hermes-go/current`
and the committed deployment journal say which slot is live). The container's stdout is the
unit's journal, so `journalctl -u <active-slot-unit>` is the log; the retired
`hermes-remote-gateway` unit is stopped and only holds pre-adoption history:

```bash
sudo systemctl status <active-slot-unit>
sudo journalctl -u <active-slot-unit> -n 100 --no-pager
```

From Gateway 0.4.1 on, the Gateway writes one JSON object per line (`{"ts","level","kind",...}`);
`GATEWAY_LOG_LEVEL` selects `off` / `error` / `info` (default) / `debug`, and the managed slot
environment does not set it. The lines an incident needs, all at `info`: `app.tunnel.open` /
`app.tunnel.close` (frame and byte counts both ways, whether the Connector was still online),
`app.tunnel.revalidation_failed` / `app.tunnel.revalidation_exhausted` (why an account tunnel's
5-second authorization recheck failed and how it was classified — since HG-140; transient
failures such as a Connector blink or a database hiccup are tolerated for about 15 seconds and
audited rather than presented to the phone as `4403 "account authorization changed"`),
`connector.online` / `connector.offline`, `lifecycle.received` (with `lagMs` behind the Mac's
stamp), `lifecycle.served` / `lifecycle.acked`, and `http.tunnel` (method, path, outcome, status,
decoded body `bytes`, streamed `chunks`, `ttfbMs` to the Connector's first response message, and
duration — the last four since HG-104). Credential-shaped fields are never written; relayed frames are counted, not quoted.
The 0.4.0 image adopted by R5-D predates these lines; they appear once 0.4.1 is released through
the R5-F1 path below.

```bash
# everything about one conversation, in order
sudo journalctl -u <active-slot-unit> --since "2026-09-05 10:20" -o cat | grep 20260905_102612_6d5fd4
# app sockets opening and closing, with what they carried
sudo journalctl -u <active-slot-unit> -o cat | grep -E '"kind":"app.tunnel.(open|close)"'
```

The Connector writes the same shape (`CONNECTOR_LOG_LEVEL`): `tunnel.open` / `tunnel.close` per app
tunnel, `tunnel.frame` for every terminal Hermes event (`message.complete`, `error`, `session.info`,
`approval.request`, `clarify.request`) naming the tunnel it went to, and `lifecycle.sent` /
`lifecycle.acked` for the observer. See `docs/DIAGNOSTICS.md` for how to line them up.

Connector status and logs on the Mac:

```bash
launchctl print gui/$(id -u)/com.hermesremote.connector
tail -n 100 "$HOME/Library/Application Support/Hermes Remote/connector.log"
tail -n 100 "$HOME/Library/Application Support/Hermes Remote/connector.error.log"
```

The Android app needs only the public Gateway URL and the app token. It must never receive the Connector token or local Hermes password.

Connector deployment record: 2026-09-05, Connector **0.1.2** (structured logging, `main` `7e8e6f2`) went live on
the Mac mini by replacing `connector/dist` with the build from that commit and `launchctl kickstart -k`; the
previous dist is kept as `connector/dist.bak-20260905-structured-logs`. Reconnected within a second; `relay-health`
reported the connector online. The Gateway on the HK host still runs **0.4.0** (`releases/0.4.0-833859aa9afe`):
the 0.4.1 bundle is built by the `Gateway OCI` gate for `7e8e6f2`, but `hermesctl deploy` remains staging-only and the
R5-D entrypoint is a one-time takeover, so promoting 0.4.1 needs a production deploy path (an ops round) before the
Gateway's structured log lines appear in production.

The separately managed HTTPS Android release repository is documented in `APP_UPDATE.md`. Installing
or restarting it is an explicit deployment operation and must not be inferred from an app/source change.
Its environment file must be installed from `deploy/hermes-release-server.environment.template` at
`/etc/hermes-release-server/environment` with mode `0600`; the service account must have read access to
the configured certificate and key (for example through a narrowly scoped certificate group or ACL).
Install `deploy/hermes-release-server.service.template` as `hermes-release-server.service`, run
`systemctl daemon-reload`, and enable/start it only during an explicitly authorized deployment.
Replace the old combined Hermes hook with `deploy/certbot-hermes-services-hook.sh.template` under
Certbot's `renewal-hooks/deploy/` directory mode `0755`; retain the derper hook. It copies the renewed
`mrlgs.net` certificate to both dedicated service TLS directories before checking both restarts. The
services do not read `/etc/letsencrypt/live` directly.

For the first deployment, the existing `apk-server.service` on 443 is the explicitly authorized
replacement target and Xray is already stopped. With deployment authorization, run
`CONFIRM_PRODUCTION_DEPLOY=mrlgs.net scripts/deploy-release-server.sh`; it stops the old service,
starts and verifies the new one, and restarts the old service on failure. Capabilities do not solve a
port collision.

For the unified standard-port deployment, run `scripts/deploy-edge-router.sh` as root with
`CONFIRM_PRODUCTION_DEPLOY=mrlgs.net`. The script installs Nginx, preserves the current release
configuration for rollback, keeps `/health` and `/releases/*` on the release service, and routes
`/api/*` plus `/v1/connect` to the Gateway without redirects.

The edge and staging templates expose exactly `/v2/webhooks/resend` for the provider-authenticated
transactional-email callback, with a 64 KiB edge body limit and short upstream timeouts. They do not
make the remaining account API public. Keep `ACCOUNT_RESEND_WEBHOOK_ENABLED=0` until the schema-15
migration and protected `ACCOUNT_RESEND_WEBHOOK_SECRET_FILE` are present; the disabled Gateway route
returns the ordinary account not-found response. Enabling this route or any account flag in a live
environment remains a separately authorized deployment operation.

### Email-provider staging acceptance

Before deploying the mail-enabled candidate, copy `ops/email-domain.example.json` to a protected
operator directory. Copy the exact SPF TXT, Return-Path MX, and DKIM TXT values shown by Resend;
do not assume the example's AWS region or default Return-Path. Configure DMARC at
`_dmarc.<sending-domain>` with `p=none` plus an aggregate-report mailbox for the initial monitored
rollout. The following gate performs public DNS reads only. It has no credential field, makes no
Resend API call, and never changes DNS:

```bash
npm run ops:email-domain -- \
  --config /secure-input/hermes-go/email-domain.json
```

All four checks—`spf_txt`, `spf_mx`, `dkim_txt`, and `dmarc_txt`—must pass. The checker joins
standards-compliant split TXT chunks, rejects multiple SPF records or multiple Return-Path MX
targets, enforces the configured minimum DMARC policy, and does not echo record contents or the
DMARC reporting mailbox. An incomplete audit returns `HR-OPS-018`. A pass proves the reviewed
records are publicly visible; additionally wait for Resend's dashboard to show the domain verified
and use message headers during physical acceptance to confirm `spf=pass`, `dkim=pass`, and
`dmarc=pass`.

After deploying schema 15 and enabling email OTP plus the signed webhook on an isolated staging
Gateway, copy `ops/email-staging.example.json` to a protected operator directory and point both URLs
at the Gateway's loopback listener when running on the staging host. The internal-status URL is
intentionally restricted to loopback, and its token source must be a regular `0600` file. Start with
the read-only gate; it sends no email:

```bash
npm run ops:email-staging -- preflight \
  --config /secure-input/hermes-go/email-staging.json
```

The mutation gate accepts only Resend's official `delivered@resend.dev` and `bounced@resend.dev`
test classes, generates no account, and never prints a mailbox, challenge ID, or status token. It
requires an exact confirmation bound to `accountApiUrl`'s hostname. Run one case at a time in an
otherwise idle staging environment so the one-hour aggregate delta belongs only to this probe:

```bash
npm run ops:email-staging -- exercise \
  --config /secure-input/hermes-go/email-staging.json \
  --case delivered \
  --confirm staging:127.0.0.1

npm run ops:email-staging -- exercise \
  --config /secure-input/hermes-go/email-staging.json \
  --case bounced \
  --confirm staging:127.0.0.1
```

The delivered case requires exactly one new request, provider acceptance, and verified final
delivery. The bounced case requires exactly one new request, provider acceptance, and verified hard
failure. The latter also exercises unused-OTP invalidation. Any timeout, concurrent metric delta, or
configuration/provider/Webhook failure returns `HR-OPS-017`. These commands do not deploy, reload,
restart, or modify production.

## R3 staging-only Cloud Ops

The R3 internal tool installs a verified Gateway OCI bundle only on a new controlled staging host.
It is not the production deployment path and rejects `production` configurations. Prepare private
Token and TLS input files outside the managed roots, copy the versioned archive and manifest produced
by `scripts/package-gateway-bundle.sh`, then use:

```bash
node scripts/hermesctl.mjs preflight --config /secure-input/hermes-go/staging.json
sudo node scripts/hermesctl.mjs bootstrap --config /secure-input/hermes-go/staging.json --confirm staging
node scripts/hermesctl.mjs status --config /secure-input/hermes-go/staging.json
node scripts/hermesctl.mjs doctor --config /secure-input/hermes-go/staging.json --output /secure-output/hermes-go-doctor.json
```

Run `preflight` before granting deployment approval. `bootstrap` installs the exact content-addressed
image, managed configuration, systemd unit and Nginx staging server, then performs loopback and public
route smoke checks. Re-running the identical input is idempotent; a different current release or
deployment digest stops with a structured `HR-OPS-*` error and must use the later R4 deploy/rollback
path. The doctor output deliberately excludes journals, request bodies, environment files, Secret
contents and source paths. See `CLOUD_GATEWAY_R3_OPS.md` for the full contract.

When no separate staging server exists, manually run the `Gateway Ephemeral Staging` GitHub Actions
workflow instead of reusing the HK production host. The workflow uses a disposable Ubuntu x86_64 VM,
one-time generated test material, a private local CA, and a 15-minute timeout. It receives no repository
secrets and has no production hostname or SSH path. Passing this workflow proves the R3 bootstrap path
on an isolated host; it does not authorize or perform a production deployment.

## Production-promotion audit (read-only)

R5 adds a separate `production-audit` command. It does not relax the staging-only R3/R4 configuration,
does not expose a production `deploy` or `rollback` command, and does not install packages, write managed
files, stop/restart services, or alter routing. Prepare a private config from
`ops/production.audit.example.json`; never commit the filled config or evidence files. The exact confirmation
binds the read-only probe to the configured public hostname:

```bash
node scripts/hermesctl.mjs production-audit \
  --config /secure-input/hermes-go/production-audit.json \
  --confirm production:<configured-public-hostname>
```

Every successful `Gateway OCI` push run on `main` retains its exact artifact as
`gateway-bundle-<full-main-commit>` for seven days. It contains the Gateway archive/manifest and the separately
hashed R5-D operator archive/manifest. Pull-request runs still build and verify both bundles but do not retain
them. Download the artifact from the matching successful `main` run, preserve every archive with its manifest,
and use the Gateway manifest as `targetArtifactManifest`; never substitute a hand-written manifest or combine
bundles from different commits. Verify the operator archive with
`scripts/verify-production-baseline-bundle.mjs` before and after transfer.

Gateway bundle manifest schema 3 records both the classic Docker config image ID and the OCI manifest
descriptor ID. The packager proves that both IDs are linked inside the same SHA-256-bound archive. Docker 29's
default containerd image store may report the OCI descriptor ID while classic storage reports the config ID;
Cloud Ops accepts only those two manifest-bound values and pins the value actually loaded on the target host.

The command aggregates every gate instead of stopping at the first missing prerequisite. It checks the exact
Linux/amd64 host identity, minimum free disk and available memory, immutable target bundle, exact hashes of the
currently running legacy Gateway, Nginx/public health, loopback-only legacy and PostgreSQL listeners, Docker,
PostgreSQL 18 client/service availability, and fresh separate-host recovery evidence. A blocked result returns
`HR-OPS-010`; this is an expected no-go report and leaves the live service unchanged.

The two evidence files use strict schema version 1. `hermes-go-legacy-recovery-v1` must record verified checks
`archive_hash`, `files_restored`, and `service_start`. `hermes-go-postgresql-restore-v1` must record
`encrypted_backup_hash`, `database_restore`, `schema_exact`, and `account_smoke`. Both record source and restore
hostnames, UTC creation/restore times, and artifact SHA-256; legacy evidence is bound to the configured runtime
identity digest, while database evidence is bound to the exact schema and PostgreSQL major version. The hosts
must differ and restore verification must be no older than 30 days. R5-A defines and consumes this evidence but does not yet create it: only the isolated
R5-B capture/restore tooling and its produced output may satisfy the production gate. A hand-written manifest is
not deployment evidence.

This generic PostgreSQL restore evidence is deliberately **not** sufficient to enable permanent
account deletion. It does not prove that a deletion committed after the backup timestamp is replayed
before restored data becomes reachable. Keep `ACCOUNT_DELETION_ENABLED=0` after any restore and in
every staging/production promotion until the separately approved recovery design and the older-backup
drill in `ACCOUNT_DELETION_REVIEW.md` both exist. A normal `account_smoke` pass must never be used as a
substitute for that deletion-obligation evidence.

See `CLOUD_GATEWAY_R5_PLAN.md`. Running the audit on the HK host still requires explicit read-only production
authorization. Resolving any blocker is a separate mutating operation and needs another approval.

## Legacy Gateway recovery baseline (R5-B; production authorization required)

The `legacy-capture` and `legacy-restore` commands create the evidence consumed by the R5-A
`legacy_recovery` gate. Capture streams an allowlisted file inventory directly through authenticated CMS
AES-256-GCM encryption, verifies that the old service stayed active and the source files did not change, and
never writes a plaintext archive on the source host. Restore is required to run on a differently named host;
it verifies and extracts into a disposable private root, binds the recovered process to loopback, runs the
legacy health and Token-routing contract, stops it, removes plaintext, and only then writes evidence.

Use the strict examples `ops/legacy.capture.example.json` and `ops/legacy.restore.example.json`. Filled configs,
the private key, encrypted archive, private archive manifest, restored plaintext, and generated evidence are
operational secrets and must not be committed. Source capture is a production action because it reads live
configuration and state and creates a new encrypted output. It requires a separate explicit approval even
after CI passes; do not infer that approval from a merge or from an R5-A audit. The full key-handling,
invocation, rollback, and verification procedure is in `CLOUD_GATEWAY_R5_RECOVERY.md`.

## PostgreSQL production gate (R5-E7A complete; R5-F pending)

The existing HK host has enough nominal CPU and memory for the initial low-volume Gateway database,
so a second server is not a prerequisite. PostgreSQL must remain a separate system service, listen only
on loopback, and never expose port 5432 through Nginx or the host firewall. Gateway and migration access
use one dedicated least-privilege database role whose URL is stored in a root-owned `0600` Secret file;
the URL must not appear in shell history, unit files, Git, logs, diagnostics, or chat.

Before installing or changing anything, an explicitly authorized read-only preflight must record free
disk, memory pressure, existing PostgreSQL/packages/listeners, filesystem ownership, current Gateway
health, and the exact current release identity. Installation, database creation, migration, service
restart, and account-feature enablement each require production authorization and a recorded rollback
point. R4-F prepares schema while both account flags remain `0`; it does not authorize Google login or
make PostgreSQL authoritative for existing Token clients.

The R5-E1 read-only check passed on 2026-09-05. Role/database creation must use the strict
`scripts/postgresql-provision.mjs` entrypoint and `ops/postgresql.provision.example.json`; do not paste SQL or a
password into an interactive shell. The entrypoint accepts only an entirely absent role/database/URL state,
requires PostgreSQL 18 on loopback with statement/audit logging unable to capture the credential, verifies the
least-privilege result, and removes objects created by a failed attempt. It does not migrate schema or alter the
Gateway. Source availability still does not authorize running it in production.

A same-host database is also a same-host failure domain. Before production migration, create an
encrypted logical backup, copy it off the HK host, restore it into a separate disposable database, and
run schema plus account smoke checks against the restored copy. Daily backup retention, failure alerts,
periodic restore rehearsal, disk thresholds, and credential rotation must be in place before account
mode is enabled. Keeping the only backup on the HK disk does not satisfy this gate.

The R5-E implementation and three separately authorized phases are documented in
`CLOUD_GATEWAY_R5_DATABASE_RECOVERY.md`. Its dedicated entrypoint performs encrypted capture,
off-host restore verification with the immutable Gateway image, and evidence-bound atomic status
activation. No production database, migration, capture, transfer, restore, status activation, or
timer enablement is implied by the source implementation.

As of 2026-09-06, the dedicated least-privilege role/database, schema 7 migration, first encrypted
production capture, Mac off-host PostgreSQL 18 restore, immutable-image account smoke, and atomic status
activation are complete with both account flags still disabled. The private recovery key never left the
Mac. The production monitor is enabled and passed both a real green check and an isolated failure drill.

R5-E7 was installed on 2026-09-06 from the protected `main 6e92ce018a6b` operator/Gateway artifacts. It runs a
03:15 Asia/Hong_Kong production capture timer and an hourly idempotent Mac LaunchAgent poll, with immutable
generations, strict SSH export, disposable PostgreSQL 18 restore on every new generation, evidence-bound status
activation, and acknowledged retention. The automation SSH identity uses a dedicated password-locked account;
its sudo permission names only the fixed root-owned wrapper and does not grant Node, the underlying script, or an
arbitrary config. The initial manual full cycle, idempotent replay, and following production-monitor check passed
without restarting Gateway, PostgreSQL, or Nginx; both account flags remain disabled. The first scheduler-triggered
capture succeeded on 2026-09-07, but the Mac restore failed closed because its LaunchAgent PATH did not contain the
`node` resolved by the disposable PostgreSQL wrapper's `/usr/bin/env` shebang. The encrypted generation remains
available and unacknowledged, temporary restore state was cleaned, and the prior valid production status remains
active. R5-E7A binds that wrapper to the protected operator runtime's absolute Node executable and adds a minimal-PATH
regression. PR #75 and its disposable PostgreSQL 18 rehearsal passed; the protected `main 4d2cc6561826` operator
bundle was then installed as a new immutable Mac directory and the LaunchAgent plist was atomically switched. The
same scheduled generation completed restore, schema 7 verification, immutable-image account smoke, production status
activation, and acknowledgement at 13:56 CST; the naturally scheduled 14:00 production monitor passed. No temporary
container or plaintext remained. Gateway, PostgreSQL, and Nginx retained their original start times and zero restarts;
account and binding capabilities remain disabled while legacy tokens remain accepted. The R5-E scheduler observation
gate is complete, so R5-F may proceed to its separate production go/no-go review.

## Production disk and backup monitoring (R5-C4; deployed)

R5-C4 adds a separate `production-monitor` command. It reads only the root filesystem capacity and one
strict PostgreSQL encrypted-backup status file; it does not run `pg_dump`, connect to PostgreSQL, remove
files, restart a service, or change routing. Create the private config from
`ops/production.monitor.example.json` and bind the invocation to the configured production hostname:

```bash
node scripts/production-monitor.mjs \
  --config /etc/hermes-remote/production-monitor.json \
  --confirm production:<configured-hostname>
```

The command exits nonzero with `HR-OPS-012` when free disk is below either configured threshold or the
off-host backup status is missing, invalid, stale, in the future, undersized, or bound to the wrong host,
PostgreSQL major, or database schema. Warning-level disk results also exit nonzero so the timer cannot
silently ignore them. Output excludes the status path, artifact hash, and off-host storage identifier.

The status file follows `ops/postgresql-backup-status.schema.json`. It may be atomically replaced only by
the later R5-E backup job after encryption, off-host copy, full remote byte/hash verification, and final
metadata binding all succeed. It is an operational freshness signal, not a substitute for the separate-host
restore evidence required by `production-audit`.

The three `deploy/hermes-go-production-monitor*.template` units schedule the read-only check every 15
minutes and convert a failed run into a local `daemon.alert` journal event. They deliberately contain no
network notification credential or auto-remediation. Installation and timer enablement require explicit
production authorization; this source change does not deploy them. See `CLOUD_GATEWAY_R5_MONITORING.md`
for the dependency-free code snapshot, status-writer contract, validation sequence, and external-notification
boundary. The immutable production-baseline operator bundle carries that entrypoint, all three unit templates,
and the strict monitor configuration/status contracts so production installation never has to mix a protected
artifact with workspace files. The dedicated entrypoint must be used by systemd; `scripts/hermesctl.mjs` remains
available for interactive compatibility but loads unrelated deployment modules and is not the production timer
entrypoint.

## Production managed baseline (R5-D; adoption completed)

R5-D keeps the ordinary `hermesctl deploy/rollback` commands staging-only. Its dedicated
`scripts/production-baseline.mjs` entrypoint accepts only a strict production configuration, an exact
`production:<hostname>` confirmation, the immutable target bundle, unchanged legacy identity files, and fresh
R5-B off-host recovery evidence. It requires full candidate, public, and legacy compatibility smoke callbacks
and fixes database/account features off for this transition.

Use only an R5-D operator manifest with schema version 2 for a new production adoption. The entrypoint starts
its own one-time Hermes smoke service on an operating-system-assigned `127.0.0.1` port, passes only an allowlisted
environment with generated credentials to the bundled Connector, and removes its listener, child processes,
and private temporary directory on success or failure. Never copy Mac Hermes credentials to the HK host and
never replace the bundled smoke runtime with an ad-hoc script. Schema version 1 remains readable solely to audit
artifacts produced before this boundary was closed.

The operator packager must also start the staged candidate verifier before creating the archive, proving that
its local module closure is present. The disposable R5-D workflow must package, verify, extract, and execute that
exact operator archive instead of calling the checkout entrypoint. After Connector attachment, the verifier gives
transient connection and 5xx forwarding responses a bounded 20-attempt readiness window; authentication,
response-contract, identity, and capability failures remain immediate. Deployment captures only the verifier's
allowlisted `HR-RELEASE-003`
`smoke_check` value. Unstructured stderr is never copied into the production diagnostic. Private candidate smoke
uses the exact disposable mock-Hermes response contract, while post-switch public smoke accepts a nonempty JSON
status and error-free `session.create` object from the real Mac Hermes path instead of requiring mock-only fields.

Do not generate the production Nginx file from the staging template. Start from the actual production site
file, preserve every unrelated route, replace only the Gateway upstream, review the complete diff, and pin its
SHA-256 in the private configuration. The switch installs that exact file and restores the original bytes if
validation, reload, state handoff, observation, or smoke fails. See `CLOUD_GATEWAY_R5_MANAGED_BASELINE.md` for
the config, topology, disposable test, maintenance-window checklist, and recovery boundary. Source review or a
successful disposable workflow does not authorize running this command on the HK host.

When the active slot already serves the email-OTP gray rollout, routine-release smoke must validate the
preserved Schema/PostgreSQL readiness contract (`database=ok`, `migrations=ok`, `postgresql=supported`) and the
single `email_otp` provider. When Desktop binding is also active, the same smoke must additionally require the
singular binding surface and the `hermes-serve-v1` Desktop bootstrap contract; it must reject multi-device or
sharing capability drift. It must not reuse the account-disabled OCI expectations. Gateway 0.4.11 carries
this correction after 0.4.10 was rejected before traffic switching by the stale disabled-runtime readiness
assertion. If that failure left an audited `candidate_started` journal, use the same-commit operator and Gateway
bundle for the next release, run `production-release.mjs --operation recover`, and then run the normal `deploy`.
Recovery requires the original active slot and release links, byte-identical Nginx site/upstream checkpoint, an
inactive candidate with its port free, the recorded failed audit, and exactly one archived committed journal for
the live release. It archives the failed journal and restores that exact committed journal under the deployment
lock; any ambiguity or drift remains fail-closed. Gateway 0.4.12 introduces this recovery operation. Its first
production retry also proved that a disabled binding route is intentionally different across the two smoke
surfaces: the private Gateway returns `503` because its control dependency is disabled, while public Nginx hides
the route with `404`. Gateway 0.4.13 verifies both exact values instead of applying the public expectation to the
private candidate. The authorized 2026-09-09 production run `348f8a3f-fa25-4bc3-be45-ae210458be5f` committed
0.4.13 to blue with 0.4.9 as `previous`; the site-file hash stayed unchanged, the container was healthy with zero
restarts, the email-only public contract passed, and the production monitor remained green.

The first two authorized production attempts did not complete adoption. The first stopped before candidate start
on Docker 29/containerd image-ID representation. The second loaded the corrected image and started blue, then
stopped before route switch when the packaged smoke verifier could not load an omitted local dependency. Both
attempts left the legacy Gateway and public routes healthy. A `candidate_started` journal may resume only the exact
same plan and artifact after the R5-D6 gates pass; a different plan remains fail-closed.

The third attempt passed the private blue-slot image, readiness, Connector, REST, and WebSocket checks. After the
route switch, its public smoke incorrectly requested the loopback-only `/healthz` endpoint and received HTTP 404.
Automatic recovery restored the legacy service, exact Nginx bytes, release links, lifecycle state, and public
REST/WebSocket paths before returning `HR-OPS-014` at `switch_recovered`. R5-D7 makes the route scope explicit:
private smoke retains `/healthz`, `/readyz`, capabilities, and protected release identity checks; public smoke uses
only `/relay-health`, authentication rejection, authenticated `/api/status`, and `/api/ws`, matching the production
Nginx contract. Production retry remains blocked until the R5-D7 gates and exact-artifact exercise pass.

Those gates subsequently passed for `main` commit `833859aa9afe55f09d2fe8663ab0fd1528447ba4`. The authorized
R5-D7 retry committed run `5403064b-c220-42ab-91e0-d3b605e8c674`: blue now serves Gateway 0.4.0 from the exact
manifest-bound containerd image, Nginx targets `127.0.0.1:18787`, and the old Node service is stopped/disabled.
`current` points to `releases/0.4.0-833859aa9afe`; `previous` retains `releases/0.2.0-54f7aed61172`. Private identity
and readiness plus public Connector, REST, WebSocket, wrong-token, release-health and route-isolation checks passed
after the switch. PostgreSQL remains loopback-only, database/account flags remain disabled, and the production
monitor timer remains off. R5-D is complete; this does not authorize R5-E or R5-F.

## Routine production release (R5-F1; first production run 2026-09-07, Gateway 0.4.1)

R5-D can only run once (`activeSlot: null` → blue) and `hermesctl deploy/rollback` stay staging-only, so until
R5-F1 there was no legitimate way to put a later Gateway version (0.4.1 with the structured logs, and everything
after it) into production. R5-F1 adds `scripts/production-release.mjs`, introduced by operator-bundle manifest
schema 3 and retained by schema 4 (`releaseEntrypoint`). It takes a private configuration of the same shape as R5-D's (in production
`/secure-input/hermes-go/production-release.json`, see the run record below); only `targetArtifactManifest`
changes per release:

```bash
node scripts/production-release.mjs \
  --config /secure-input/hermes-go/production-release.json \
  --confirm production:<configured-hostname> \
  --operation deploy   # or: rollback; recover only for the audited pre-switch case below
```

What it does and refuses, in order: exact `production:<hostname>` confirmation, root, Linux/amd64 and the real
hostname; account and database flags still disabled; the target manifest is schema 2/3 with maintenance and
rollback declared; `current` must be a managed release (schema ≥ 2, never the legacy descriptor) with a
`committed` journal naming the live slot; the live slot unit is active, the retired `hermes-remote-gateway`
unit is inactive, the upstream include names the live slot, and the Nginx site file still satisfies the
production contract (one upstream include, exact `server_name`, `hermes_go_gateway_production`, no 8444 proxy).
The same edge check runs again immediately before the live slot is stopped. Then the R4 machine moves the
release to the other slot: lock, journal, checkpoint, immutable image load, private `/healthz`/`/readyz`/
identity/Connector/REST/WebSocket smoke on the loopback smoke runtime, lifecycle handoff, atomic upstream
rewrite plus `nginx -t`/reload, public smoke, observation window, public smoke again, `current`/`previous`
links, `committed`. **The Nginx site file is never rewritten by a release** — only the upstream include moves —
and a failure after the live slot stopped restores that slot, the upstream, the release links and the
lifecycle state, then re-verifies the public route (`HR-OPS-016`).

Candidate admission first requires successful loopback liveness, readiness and version probes, then waits up
to 75 seconds for Docker's independent health state. The wider bound covers the image's 10-second start period
and two 30-second scheduler intervals on a loaded host; `unhealthy` still fails immediately, and `starting` at
the deadline remains a hard failure before any traffic switch. The managed systemd unit overrides the image's
health command with the same `/readyz` probe derived from the slot's runtime `PORT`. This is required when
adopting or rolling forward an immutable older image whose embedded healthcheck used fixed port `8787`; the
operator does not alter the image and does not weaken the Docker health gate.

The public smoke accepts the two legitimate Legacy states. When a Legacy Connector is already online it is used
unchanged. When an account-mode Desktop has intentionally retired that Connector and `/relay-health` reports zero,
the operator starts a short-lived Connector with the existing production smoke token, verifies the full public
route, and stops it again. A failed post-switch smoke may leave the old slot fully restored while its journal still
records `route_switched` or `draining`; `--operation recover` may restore the archived committed journal only after
the old slot, candidate shutdown, release links, Nginx checkpoint and reverse lifecycle-handoff marker all match.

`--operation rollback` is the same machine pointed at the release behind `previous`; the configuration's
`targetArtifactManifest` must name that exact bundle (keep the previous bundle on the host) and a `previous`
that is still the legacy descriptor is refused — that case is an R5-B recovery, not a slot rollback.

Before an authorized production run: download the Gateway and operator bundles from the same successful
`Gateway OCI` run on `main` (they expire after seven days; a docs-only push does not re-run the workflow, so
match the latest run, not the latest commit), verify both with `scripts/verify-production-baseline-bundle.mjs`
before and after transfer, extract the operator bundle to a fresh directory and run the entrypoint from there,
pick a quiet window (every App and Connector socket on the old slot reconnects once at the switch; no downtime
otherwise), and record the run here. The manual `Gateway R5-D Managed Baseline` workflow rehearses exactly this
sequence on a disposable host: adoption, current-commit release into green, rollback to blue, site file
byte-identical throughout. Source merge, a green rehearsal and this section do not authorize the production run.

### Production run record — Gateway 0.4.1, 2026-09-07 (authorized)

Artifacts: `gateway-bundle-80225d817b4284c69b4142f6312087747c8d9537` from the `Gateway OCI` run on `main`
80225d8 (the R5-F1 merge itself), i.e. Gateway `0.4.1-80225d817b42` (archive SHA-256 `a8d3946f…`, containerd
image `sha256:9da652c723af…`) and operator bundle `Hermes-R5D-Ops-80225d817b42` (schema 3, SHA-256 `706da963…`).
Both verified locally, re-hashed on the HK host after transfer, and the operator bundle verified again from its
extracted copy at `/opt/hermes-go-ops/80225d817b42`. The disposable rehearsal (run 34104753984) had passed on the
same commit earlier that day.

The R5-D private configuration and its inputs were no longer present under `/secure-input/hermes-go`, so a release
configuration `/secure-input/hermes-go/production-release.json` was rebuilt from the live system: hostname `test`,
slots blue 18787 / green 18788, `DEFAULT_DEVICE_ID=mac-mini`, account and database flags off, site file
`/etc/nginx/conf.d/hermes-edge.conf`, token and TLS sources as root-only `0600` copies of the managed files
(byte-identical, so the immutable-file checks pass). The read-only admission preflight then reported
`activeSlot: blue`, source `0.4.0-833859aa9afe`, target `0.4.1-80225d817b42`.

Attempt 1 (09:58:55Z) failed closed at `preflight_tls` before any change: the key had been sourced from
`/etc/hermes-remote/tls/privkey.pem`, which is `0640 root:hermes-remote`, and the input inspector requires no
group/other bits. Recorded in the audit as `HR-OPS-001`; blue kept serving.

Attempt 2 (10:00:03Z → 10:00:52Z, 49 s) committed run `590d6014-87a9-403a-a2b3-101d3bf4b701`:
`production-deploy`, `activeSlot: green`, `previousSlot: blue`, `preparedStage: candidate_verified`,
`rollbackPoint: releases/0.4.0-833859aa9afe`. After the switch: `current` → `releases/0.4.1-80225d817b42`,
`previous` → `releases/0.4.0-833859aa9afe`; green unit active, blue exited 0, legacy unit inactive; upstream
`127.0.0.1:18788`; site file SHA-256 `422182b2…` identical before and after; `/relay-health` reports
`connectors: 1` with `mac-mini` online; green container image `sha256:9da652c723af…` (the manifest's containerd
ID), zero restarts, no warning-or-worse lines. The structured log is live: the first minute already carries
`connector.online`, `app.tunnel.open` and `app.tunnel.close` lines, so the DIAGNOSTICS.md runbook now applies to
production. Account and database flags remain disabled; PostgreSQL, the monitor timer and the R5-E automation were
not touched. Rollback point for the next operation: `--operation rollback` with the 0.4.0 bundle
(`Hermes-Gateway-0.4.0-833859aa9afe-linux-amd64`) as `targetArtifactManifest`.

## Production email-login gray rollout (R5-F2; default off until an authorized run)

Gateway 0.4.2 added the separately confirmed `scripts/production-account-rollout.mjs` entrypoint in operator
bundle schema 4. It is intentionally narrower than the account platform: only email OTP authentication and the
signed Resend callback are enabled. Google, binding, multi-device, sharing, identity management, Web sessions,
account deletion, and Desktop managed installation remain off. Legacy App and Connector tokens stay accepted.
The live site gains exact routes only for capability discovery, email challenge/exchange, refresh, sign-out,
`/v2/account`, and the signed Resend callback; existing exact callback or capability locations are not duplicated. Device, installation, Google and
Web-account routes remain absent. Gateway 0.4.9 is the corrected rollout candidate: it adds capability discovery
and the Resend callback to the narrow include when the already-managed live site does not expose those routes,
uses the legacy token header for both healthy and rejected legacy smoke, accepts the deployed Hermes status contract,
and verifies rollback against the site's original capability and exact email-route shape (including the legacy site's
405 fallback when no email location existed).

The managed blue/green units use Docker host networking because PostgreSQL remains intentionally bound only to
the host loopback interface. Each Gateway process itself binds its slot-specific `127.0.0.1` port, so neither the
Gateway nor PostgreSQL becomes reachable on a public interface and Nginx remains the only public ingress. Do not
restore bridge-mode `--publish` for an account-enabled release: container loopback would no longer reach the
host's `127.0.0.1:5432`, and readiness must fail closed with the database unavailable.
After restarting an account-enabled slot, the rollout first waits for a successful legacy Hermes status before
capturing relay health. This permits the Connector's normal reconnect interval without accepting a disconnected
final state; both the tunneled status and the following `connectors >= 1` check must still pass.
The readiness smoke consumes the Gateway's bounded public contract directly: a current migration is reported as
`checks.migrations=ok`. Do not translate it to the operator-only word `current`; doing so rejects a healthy
PostgreSQL 18/schema-15 runtime and triggers the fail-closed rollback.

Prepare a root-only `0600` configuration from `ops/production.account-rollout.example.json` and validate it
against `ops/hermes-go-production-account-rollout-config.schema.json`. All six source files must be distinct,
absolute, outside the managed install/config/state roots and have no group/other permission bits. The Resend key
must be sending-only, the webhook secret must be the currently active endpoint secret, the sender must end in the
configured verified subdomain, and the PostgreSQL URL must target loopback port 5432. Then run from the verified,
immutable schema-4 operator bundle:

```bash
node scripts/production-account-rollout.mjs \
  --config /secure-input/hermes-go/production-account-rollout.json \
  --confirm production:<configured-hostname>
```

The command proves the active release is exactly the configured rollout artifact with database schema contract 15
and PostgreSQL 18 support; proves the live slot and exact disabled environment; records a private checkpoint;
runs migrations from the immutable loaded image under the advisory lock; installs protected service secrets;
adds the narrow Nginx include; runs `nginx -t` and reload; restarts only the active Gateway; and verifies readiness,
schema currency, exact email-only capabilities, Connector continuity, legacy authentication, wrong-token rejection,
invalid-webhook rejection, a single isolated Resend `delivered@resend.dev` submission with its signed final-delivery
event observed in protected aggregate metrics, public email-route reachability and release identity twice across the observation window.
If any live step fails, it restores the exact prior environment and Nginx site, removes the route include, reloads
Nginx, restarts the Gateway with account mode disabled and verifies that state. `HR-OPS-020` names all failures;
inspect `/var/lib/hermes-go/ops/account-rollout.json` before any retry. Migration is intentionally forward-only,
so a disabled rollback may retain schema 15 while serving no account endpoint.

Do not run this command until a fresh encrypted schema-7 backup has passed off-host restore using the same release
contract. After migration, update both scheduled recovery configurations to schema 15 and the active immutable
artifact, then require a fresh encrypted capture, off-host restore, activation and monitor pass before closing the
maintenance window. Record the actual run, artifact identities, database generation and gray result below this
section after production execution.

### 2026-09-09 authorized production result

PR #111 merged as `main 787bdc9171901316cbe89cfd6d35de9bc371da0c` after the Node/PostgreSQL/network,
encrypted off-host recovery, OCI, Semgrep and Gitleaks gates passed; the post-merge CI/SAST/OCI runs and manual R5-D
run `34265477115` also passed. The immutable Gateway 0.4.9 archive SHA-256 was
`16329f00c0d9f44d651d00fa0bc9c0309ec55f242e2f3d2a1ad0cdc98f760d5d`, with containerd image ID
`sha256:3f85f33beaece61953dc6ebccd745e54df176d4ad04f7c6e5bc7b19d3e0fde9a`; the matching operator archive SHA-256
was `692f1e6647185553ca6a6d3a60c7992d005cd4b5fca389689af40d4a281149b5`.

Authorized production release run `438fdbcc-72c0-420d-923d-eac42f57bd29` committed 0.4.9 to green, retaining
0.4.8 `ebc31545e599` on blue as the rollback point. Authorized account rollout run
`0065f70a-a3f9-4348-918a-d22eaad135b5` then committed PostgreSQL 18/schema 15 and email OTP. Its isolated Resend
acceptance reached the signed final-delivered metric. Final public capabilities expose only `email_otp` for Android
and macOS; Google, binding/replacement, identity management, Web account center and Desktop bootstrap remain off.
Readiness reports config/database/migrations/PostgreSQL healthy, the legacy authenticated status and one online
Connector remain healthy, malformed challenge/webhook probes fail closed, and the green service has zero restarts.

The required post-migration recovery cycle produced generation
`20260908T191154059Z-cecbfc922361` (87,632 encrypted bytes), restored it on the Mac into disposable PostgreSQL 18,
verified schema 15 with the exact 0.4.9 image, returned evidence/status, and activated the production ack. The first
capture safely rejected a `0440` runtime URL copy; the capture configuration was instead pointed at the existing
root-only `0600` protected source. The first Mac attempt safely rejected the absent target image; loading the exact
manifest-bound image allowed the same generation to complete without weakening identity checks. Scheduled configs
now require schema 15 and the 0.4.9 manifest. A stale extra LaunchAgent positional argument found during the
transition was removed; the reloaded hourly job completed idempotently with exit code 0 and left no recovery
container. The production monitor's expected schema was advanced from 7 to 15 and its immediate rerun passed host,
disk and fresh encrypted off-host backup checks. Both HK timers remain enabled and active.

A read-only post-rollout binding preflight on 2026-09-09 found that the 0.4.9 image healthcheck probes fixed port
`8787` while the managed green slot listens on runtime `PORT=18788`. Public traffic, `/readyz`, email login, the
legacy Connector, and PostgreSQL remained available, but Docker correctly reported the failing probe as
`unhealthy`. Source now derives the probe port from `PORT`, and the OCI candidate gate runs the image on a
non-default internal port and waits for Docker `healthy`. Binding rollout remains blocked until that correction is
released through the normal versioned blue/green path and the replacement container reports `healthy`; do not
weaken or bypass the health gate.

The routine production release path now accepts only three exact active-slot environments: the original account-off
managed baseline, the committed email-OTP-only rollout, or the later committed single-Mac binding rollout. In either
account mode it copies the allowlisted environment to the candidate while changing only the slot `PORT`, requires
the source and target manifests to declare the same
database schema, re-hashes the active environment before the source is stopped, and checks both candidate and
public capabilities. Email must remain the sole provider; binding and Desktop managed install must preserve their
exact prior state, while multi-device, sharing, identity management, Web sessions, account deletion and Google must
remain absent or disabled. Any extra field, permission drift, changed value, schema change or wider advertised
surface aborts before traffic movement. A
schema-changing account release still requires the dedicated migration/restore workflow; the routine release must
not be used to bypass it. That workflow is R5-F8 below; R5-F1 now names the refusal
(`production_release_database_schema_change_requires_schema_release`) in every account mode, and refuses a rollback
to a release whose schema is below the database's (`production_release_rollback_below_database_schema`).

## Production single-Mac binding gray rollout (R5-F3; code gate only)

Gateway 0.4.14 adds a second, separately confirmed transition after R5-F2. It does not migrate the database or add
another identity provider. It requires the original committed email-rollout journal, the current schema-15 active
release, and the exact live email-only environment that routine releases preserve; the checkpoint is intentionally
not rewritten to impersonate each later Gateway release. It then enables only Connector binding and Desktop
managed-install capability. The account continues to own at most one active Mac;
multi-device selection, sharing, identity management, Web sessions, deletion, and Google remain disabled. Legacy App
and Connector tokens stay accepted throughout the test window.

Prepare a root-only `0600` configuration from `ops/production.binding-rollout.example.json`, validate it against
`ops/hermes-go-production-binding-rollout-config.schema.json`, and run only from a matching immutable schema-5-or-newer
operator bundle:

```bash
node scripts/production-binding-rollout.mjs \
  --config /secure-input/hermes-go/production-binding-rollout.json \
  --confirm production:<configured-hostname>
```

The operator proves the email-only runtime and committed R5-F2 checkpoint before mutation. It adds an independent
Nginx include for `/v2/connector-binding`, its child routes, and the exact `/v2/connect` WebSocket; runs `nginx -t`;
restarts only the active Gateway; and verifies twice that readiness is schema 15/PostgreSQL 18, email remains the
only provider, binding is singular, Desktop advertises `hermes-serve-v1`, unauthenticated binding is 401, the public
WebSocket upgrades with 101, the legacy Hermes route remains healthy, and release identity is unchanged. Any live
failure restores the previous environment and Nginx file byte-for-byte, removes the binding include, restarts the
Gateway in email-only mode, and verifies public/private binding are again 404/503 and WebSocket is absent.
Each post-restart verification waits first for bounded loopback readiness and then retries the preserved public and
private account surface for bounded Nginx/Gateway convergence; a transient startup 502/503 is not treated as a
binding failure while a persistent mismatch still fails closed.
`HR-OPS-021` names all failures; inspect `/var/lib/hermes-go/ops/binding-rollout.json` before retrying.

Do not execute this transition until the 0.4.14 PR and post-merge CI/OCI/manual gates pass, the signed Desktop
component manifest is hosted at its exact HTTPS paths, and the target Mac has a configured Desktop build. After the
operator commits, perform one explicit target-Mac migration while the legacy Connector rollback point is healthy.
Record artifact identities, the binding run ID, target-Mac journal, account binding generation, and rollback evidence
in this section. Source merge or artifact upload alone does not authorize capability enablement.

## Production multi-device gray rollout (R5-F4; enabled 2026-09-13, physical canary pending)

R5-F4 starts only from the exact committed R5-F3 single-Mac state. It does not migrate the database, create or
remove a binding, enable identity management, or enable sharing. It replaces the existing binding route include
with the reviewed plural-device routes, changes only `ACCOUNT_MULTI_DEVICE_ENABLED=1`, restarts the active Gateway,
and verifies the result twice while preserving email-only authentication, Desktop bootstrap, Legacy traffic and
the exact release identity.

Prepare a root-only `0600` configuration from `ops/production.multi-device-rollout.example.json`, validate it
against `ops/hermes-go-production-multi-device-rollout-config.schema.json`, and run only from the matching immutable
schema-6 operator bundle:

```bash
node scripts/production-multi-device-rollout.mjs \
  --config /secure-input/hermes-go/production-multi-device-rollout.json \
  --confirm production:<configured-hostname>
```

Admission requires the committed binding journal, schema 15/PostgreSQL 18 release identity, exact single-device
environment, exact original binding routes, one matching Nginx include, active service, healthy public/loopback
email and binding surfaces, the captured preflight Legacy state, and the production deployment lock. The Legacy
state is either an authenticated healthy response or the exact `503 {"error":"device_offline"}` response left
after a successful Desktop managed takeover intentionally retires the Legacy Connector. The installed route set exposes the existing
binding endpoints plus `GET /v2/devices`, device detail/default/unbind, explicit device REST, and explicit device
WebSocket traffic. Sharing, installation management and Web routes stay absent at Nginx. Smoke requires
`maxActiveConnectorsPerAccount=3`, `supportsDeviceSelection=true`, no sharing fields, unauthenticated device REST
and WebSocket guards, the existing Connector WebSocket, the unchanged preflight Legacy state, and unchanged release identity.

Any failure during this transition restores the environment and binding route file byte-for-byte, reloads Nginx,
restarts the active Gateway, and re-verifies single-device mode. This automatic rollback is valid only before a
second binding is created. Once an owner completes a second binding, do not disable multi-device mode: forward-fix,
or first remove the canary through the normal owner-authorized unbind flow. `HR-OPS-022` names all operator failures;
inspect `/var/lib/hermes-go/ops/multi-device-rollout.json` before retrying. Source merge and bundle generation do not
authorize production execution.

The first authorized production attempt on 2026-09-13 used schema-8 operator bundle
`Hermes-R5D-Ops-e50c7d070695` and stopped before mutation with `HR-OPS-022`: the active account-mode Desktop had
correctly retired its Legacy Connector, so authenticated `/api/status` returned the exact `device_offline` state,
while the original operator admitted only a healthy Legacy Connector. No multi-device journal was created, the
active blue service stayed running, and the environment and Nginx routes remained unchanged. The corrected gate
captures either legitimate preflight state and requires that exact state after restart and after the observation
window; authentication failures, other 5xx responses and malformed bodies still fail closed.

The authorized retry used the merged `main` operator bundle `Hermes-R5D-Ops-568d4896668d` (schema 8,
archive SHA-256 `f6739f1429d79a31f84f274fb0574cc98eb2d52656a45d972b4a86557064159f`). The bundle was generated
from clean commit `568d4896668de311da3fb4944881ab18e6a4c38f`, verified locally, re-hashed after transfer, verified
again from `/opt/hermes-go-ops/568d4896668d`, and executed only after the merge commit's CI, Gateway OCI and
SAST workflows passed. Run `3b863a6f-b1f2-4901-9eae-a1ff88ec51ae` committed on the blue slot at
2026-09-13T10:50:16Z. The active Gateway identity remained `0.4.15-6b7d60fa6bbf`, its container stayed healthy
with zero restarts after the operator restart, and schema 15/PostgreSQL 18 readiness remained green.

The final environment changed only `ACCOUNT_MULTI_DEVICE_ENABLED=1`; email OTP, binding and Desktop managed
installation remained enabled, while sharing, identity management, Web account center/session, deletion and Google
remained disabled. The plural binding route file matched SHA-256
`56d7ea3c24eee59176b279a939dd77ce0e908771a8171596a8812fae00158494`, `nginx -t` passed, unauthenticated
`/v2/devices` and device WebSocket returned 401, and the account shell and sharing routes remained 404. The exact
preflight Legacy response remained `503 {"error":"device_offline"}`. PostgreSQL contained one active, online
binding and six historical revoked bindings; the operator created no binding. The second-Mac binding, selection,
session-affinity, capacity and recovery exercise therefore remains a physical canary gate for E11 when that Mac is
available. No F5-A identity/Web or F5-B sharing capability was enabled by this run.

## Production identity and Web account-center gray rollout (R5-F5-A; production complete)

F5-A starts only from the exact committed R5-F4 multi-device state and matching release identity. It does not
change database schema, create an identity, send an email, enable Google, delete an account, or enable sharing.
It installs a separate exact-path Nginx allowlist and changes only
`ACCOUNT_IDENTITY_MANAGEMENT_ENABLED=1`, `ACCOUNT_WEB_ACCOUNT_CENTER_ENABLED=1`, and
`ACCOUNT_WEB_SESSION_ENABLED=1` before restarting the active Gateway.

Prepare a root-only `0600` configuration from `ops/production.identity-web-rollout.example.json`, validate it
against `ops/hermes-go-production-identity-web-rollout-config.schema.json`, and run only from the matching
immutable schema-7 operator bundle:

```bash
node scripts/production-identity-web-rollout.mjs \
  --config /secure-input/hermes-go/production-identity-web-rollout.json \
  --confirm production:<configured-hostname>
```

Admission requires the committed multi-device journal, independently pins the active server version and source
commit, requires the exact R5-F4 environment and binding routes, proves the new identity-Web route file and include are absent, checks
schema 15/PostgreSQL 18, the captured preflight Legacy state, both device WebSocket guards, and takes the shared deployment lock. The
allowlist exposes only the account shell/assets, Web session and email flows, identity management, installation
management, audit events and default-device selection. It deliberately omits Google, account deletion and every
sharing route.

Post-restart smoke checks the account shell's CSP/no-store boundary, secure SameSite cookies, CSRF/Origin rejection,
unauthenticated identity and installation guards, edge-rejected Google/deletion/sharing routes, preserved multi-device and
Desktop capabilities, the unchanged preflight Legacy state and exact release identity. Any failure restores the previous environment and
site file byte-for-byte, removes the new include file, reloads Nginx, restarts the active Gateway and re-verifies
R5-F4. `HR-OPS-023` names all failures; inspect
`/var/lib/hermes-go/ops/identity-web-rollout.json` before retrying. Source merge and bundle generation do not
authorize production execution.

The first authorized F5-A attempt on 2026-09-13 stopped before mutation with `HR-OPS-023`. The production edge
returned its established 405 method rejection for unconfigured Google exchange, account deletion and sharing
acceptance mutations, while the original operator admitted only a 404 response. No identity-Web journal or route
file was created, all three identity/Web flags remained disabled, and the blue service stayed active. The corrected
gate accepts only 404 absence or 405 method rejection for these forbidden probes; authentication guards, successful
responses, redirects and server failures remain disallowed.

The second authorized attempt admitted the corrected edge contract and entered the live transition, but the enabled
Gateway rejected its generated environment because `ACCOUNT_WEB_ORIGIN` was absent. The operator observed invalid
readiness, restored the exact F4 environment and site, removed the identity-Web route file, restarted blue, and
recorded run `9d9493b7-3544-401b-992f-8a001f83714b` as `rolled_back`. Blue returned healthy on schema 15/PostgreSQL
18 and the account Connector reconnected. The corrected canonical environment carries both
`ACCOUNT_WEB_ORIGIN` and the later-sharing `ACCOUNT_SHARING_ACCOUNT_CENTER_ORIGIN`, each pinned to the configured
production HTTPS origin. It still accepts the exact older pre-F5 environment only while identity-Web and sharing
remain disabled, then writes both origins before either feature can start.

The authorized retry used schema-8 operator bundle `Hermes-R5D-Ops-8a4f17a1fb80` from merged `main`
`8a4f17a1fb806ef0ee71ae6ed9e4d904dc1d682b` (archive SHA-256
`f14a1f54d07e74717a4e6f50e4b9566ef14331f0c5c3601d6ac6c4a0eb74f0a0`). Its CI, Gateway OCI and SAST workflows
were green; the bundle verified before and after transfer and again from root-only
`/opt/hermes-go-ops/8a4f17a1fb80`. After confirming the earlier journal was `rolled_back`, it was preserved as
`identity-web-rollout.rolled-back-9d9493b7-3544-401b-992f-8a001f83714b.json`. Run
`925f7085-5f48-4d42-b895-fe1e2f1610de` then committed on blue.

The active release remained Gateway `0.4.15-6b7d60fa6bbf`, schema 15/PostgreSQL 18 readiness stayed green, and the
healthy container reported zero restarts after its operator restart. Identity management, Web account center and
Web session are enabled; email OTP, binding, multi-device and Desktop managed installation remain enabled; sharing,
Google and deletion remain disabled. Both Web origins are pinned to `https://mrlgs.net`. The exact identity-Web route
file matched SHA-256 `b7ad31a21b8a7933ef82f196be72989af627a5aac48ebaabbed36b37a5ae6229`, both route includes appeared once,
and `nginx -t` passed. Public verification returned the secured account shell/assets and anonymous session bootstrap,
401 for unauthenticated identity/installation/device access, and 404/405 for every disabled Google/deletion/sharing
probe; Connector WebSocket upgrade remained available and the unauthenticated device WebSocket remained 401. The
operator also preserved the exact preflight Legacy `device_offline` state. PostgreSQL still contained one account,
one external identity, two installations, one active/online binding and six revoked bindings; every newest business
record predated this rollout, so F5-A created no account, identity, installation or binding.

## Production whole-device sharing gray rollout (R5-F5-B; production switch complete, canary pending)

F5-B starts only from the exact committed F5-A identity-Web state, the committed R5-F4 multi-device
journal, and the same active release identity. It changes only
`ACCOUNT_DEVICE_SHARING_ENABLED=1` and adds a separate sharing-route include. It does not create an
invitation or grant, send mail, enable Google, enable account deletion, change the three-owned-device
limit, or touch a Mac.

Prepare a root-only `0600` configuration from `ops/production.sharing-rollout.example.json`, validate
it against `ops/hermes-go-production-sharing-rollout-config.schema.json`, and run only from the
matching immutable schema-8 operator bundle:

```bash
node scripts/production-sharing-rollout.mjs \
  --config /secure-input/hermes-go/production-sharing-rollout.json \
  --confirm production:<configured-hostname>
```

Admission requires both committed prerequisite journals, exact identity-Web environment and route
bytes, one matching identity-Web include, active schema-15/PostgreSQL-18 service, the captured preflight Legacy state and device
guards, matching release identity, and the shared deployment lock. The new allowlist contains only
native and Web list/invite/accept/cancel/revoke/leave sharing paths. Post-restart smoke requires the
fixed capability limits of five grantees per terminal and ten accepted shared terminals per account,
unauthenticated native/Web guards, Web CSRF rejection, the existing identity-Web security boundary,
multi-device routing, the unchanged preflight Legacy state, and unchanged release identity.

An immediate rollout failure restores the identity-Web environment and site file byte-for-byte,
removes the sharing include, restarts the active Gateway, and re-verifies F5-A. This operator must run
before canary invitations are created. After it commits, canary cleanup follows the normal API: cancel
a pending invitation before disabling sharing, or revoke an accepted grant and prove its active socket
closes within five seconds before disabling the flag. Never hide an active grant behind the disabled
capability. `HR-OPS-024` names operator failures; inspect
`/var/lib/hermes-go/ops/sharing-rollout.json` before retrying. Source merge and bundle generation do
not authorize production execution.

The separately authorized production execution reused the verified schema-8
`Hermes-R5D-Ops-8a4f17a1fb80` bundle. The F5-B configuration was validated locally, transferred with exact
SHA-256 `5b9ea7ba41528700a57ca598dd52893422a4c0ad1c75e96c26ee6a8f6f824102`, installed `0600 root:root`, and
revalidated against the exact committed F4/F5-A state before mutation. Run
`eed13c62-ab0d-44ea-b1da-adcb8f117afa` committed on blue with the active Gateway still
`0.4.15-6b7d60fa6bbf` and schema 15/PostgreSQL 18.

The sharing route file matched the locally rendered 4,289 bytes and SHA-256
`12a4a6be42265fdcabd3e41ea75d1eed6781f6780f9474f468b7745eecf8ec07`; binding, identity-Web and sharing
includes each appeared exactly once and `nginx -t` passed. The blue container stayed healthy with zero restarts.
Public checks preserved the secured account shell/session, returned 401 for unauthenticated native and Web sharing
lists, rejected a Web write without CSRF with 403, kept identity/installation/device guards at 401, kept Google and
deletion at 405/404, preserved Connector upgrade and device-WebSocket rejection, and preserved the exact Legacy
preflight state. The environment changed only `ACCOUNT_DEVICE_SHARING_ENABLED=1`; all earlier account flags and both
Web origins stayed exact. PostgreSQL still held one account, one identity, two installations, one active/online
binding and six revoked bindings, with zero share invitations and zero access grants. The remaining F5-B work is
the explicitly user-driven B-to-A invitation/use/revoke/leave canary; do not call that matrix complete from the flag
rollout alone.

## Production Desktop component gray rollout (R5-F6; production complete)

R5-F6 starts only from the exact production sharing state on a Gateway release that includes the schema-v2
capability. It changes only `ACCOUNT_DESKTOP_COMPONENT_INSTALL_ENABLED=1`; it does not edit Nginx, the database,
bindings, identities, sharing state, or Desktop services on any Mac.

Publish the immutable signed component manifest and every declared archive first. Prepare a root-only `0600`
configuration from `ops/production.component-rollout.example.json`, pinning the exact manifest URL, SHA-256,
key ID and Ed25519 public key. Validate it against
`ops/hermes-go-production-component-rollout-config.schema.json`, then run from the matching schema-9 operator
bundle:

```bash
node scripts/production-component-rollout.mjs \
  --config /secure-input/hermes-go/production-component-rollout.json \
  --confirm production:<configured-hostname>
```

Admission verifies the active release identity, schema 15/PostgreSQL 18 readiness, sharing environment, public
manifest headers and hash, manifest signature, and every component's public bytes. The operator takes the shared
deployment lock, snapshots the exact environment, enables only the component flag, restarts the active Gateway,
and verifies the full account/sharing/Legacy/WebSocket surface plus
`desktopBootstrap.componentManifestSchemaVersion: 2` twice across the observation window. Any failure restores
the previous environment and verifies that the component capability disappeared again. `HR-OPS-025` names all
failures; inspect `/var/lib/hermes-go/ops/component-rollout.json` before retrying. Source merge and bundle
generation do not authorize production execution.

The authorized Gateway 0.4.16 deployment on 2026-09-14 first used merge `29abbc9294bd` and schema-9 operator
bundle `Hermes-R5D-Ops-29abbc9294bd` (archive SHA-256 `2234ab054e88c1987cfdd2a5b39a1009787a0eb1a4836f568d38e94a13bea136`).
Run `597ad2fe-ba76-448f-b314-40fc120cb612` reached `route_switched`, then failed with `HR-OPS-016`: account-mode
Desktop had intentionally retired the Legacy Connector, while the routine public smoke still waited for
`connectors: 1`. The same obsolete assumption made the recovery smoke report failure after it had already restored
the blue service, Nginx upstream, release links and lifecycle state. Independent checks found blue 0.4.15 active,
green inactive, upstream `127.0.0.1:18787`, zero restarts and a healthy public route; no failed state was declared
committed.

PR #299 corrected the smoke and recovery boundaries. Its merge `0adccd7b834f1ab3366caf6091c2a3426b5b28f1`
passed the PR and resulting `main` CI, Gateway OCI, off-host recovery and SAST workflows. The paired production
artifacts were Gateway archive SHA-256 `73c3b7de382937ee4745cc19f011cbb517c8e45013ac79647b984dd7dcda9555`
(containerd image `sha256:ccd744d56b6aed32645683a378429eaa13634d3ae3d2e1507cb71405db47b879`)
and schema-9 operator archive SHA-256 `dac61f6e0d5f43b62f07f2f7716461778513d770998422915df78f2f223958e4`.
Both matched locally and after transfer, and the extracted operator verified itself on the production host.
The corrected `production-recover` accepted the failed `route_switched` journal only after every restored-state
gate passed, then restored the archived 0.4.15 committed journal. Retry run
`a1ee338f-3651-4e81-bbc9-25a75d6a7406` committed Gateway `0.4.16-0adccd7b834f` on green with blue inactive,
upstream `127.0.0.1:18788`, a healthy container, zero restarts and rollback point
`releases/0.4.15-6b7d60fa6bbf`.

The separately authorized component run `a310a75c-ada9-4e0a-b64a-010a3fdf0434` then committed release 0.4.0.
It pinned schema 2 manifest SHA-256 `31e85f64d3347cb0302450f400b1357acd440c7dff041e8a896d67ee13dfa47f`,
verified its Ed25519 signature and every declared public archive, changed only
`ACCOUNT_DESKTOP_COMPONENT_INSTALL_ENABLED=1`, restarted green and repeated the complete account/sharing/Legacy/
WebSocket and component-capability checks across the 30-second observation window. Independent verification found
the same healthy image with zero restarts, all preceding account flags still enabled, `/relay-health` healthy with
the expected retired-Legacy `connectors: 0`, and public capabilities advertising
`desktopBootstrap.runtimeContract: hermes-serve-v1` plus `componentManifestSchemaVersion: 2`. Physical Desktop
download, confirmation, installation and managed-service acceptance remain a user-driven Mac gate.

## Production Web app gray rollout (R5-F7; production complete 2026-09-22, iPhone device checks pending)

R5-F7 turns on the browser Web app at `/app/` (docs/ACCOUNT_MODE_API.md §8, docs/ACCOUNT_MODE_SECURITY.md §4).
It starts only from the exact R5-F6 state (`email_sharing_components`) on a Gateway release of at least
**0.4.17**, the first to contain the Web code. It edits only one new Nginx include and two environment flags;
the database, bindings, identities, sharing state and Desktop are untouched. Source merge, bundle generation and
a Web publish do not authorize production execution. The three steps below run in this order, each separately
authorized.

**1. Gateway 0.4.17 through R5-F1.** The release carries two things the rollout needs: the Gateway unit mounts
`<installRoot>/web` read-only at the same path (deploy creates the directory; Docker would otherwise refuse to
start the container), and the canonical environment gains `ACCOUNT_WEB_DEVICE_ACCESS_ENABLED`,
`WEB_APP_ENABLED` and `WEB_APP_DIR=<installRoot>/web/current`. R5-F1 reads the pre-F7 42-line environment and
writes the 45-line form with both flags `0`, so this release changes nothing a user can see. Units are written
only for the candidate slot, so the Web mount exists only on slots redeployed by 0.4.17 or later; R5-F7 checks
the active unit for it. The operator bundle for this release is schema 10 (`webAppRolloutEntrypoint`).

**2. Publish the Web app (dark).** From a clean tree at `origin/main`:

```bash
scripts/publish-web-app.sh            # web: npm ci, typecheck, test, build → package → install → switch current
scripts/publish-web-app.sh --rollback # point current back at the release it replaced
```

The script packages `web/dist` with `scripts/package-web-app.mjs` (a reproducible ustar of regular files plus a
manifest of per-file SHA-256), copies it and the reviewed `deploy/publish-web-app.mjs` from this commit into a
private temporary directory on the host, and runs the installer as root under
`flock <root>/.publish.lock`. The installer verifies the archive hash, refuses any entry that is not a plain
relative regular file or not in the manifest before writing, installs into `releases/<version>-<commit12>/`
through a staging directory, and switches the relative `current` link with one `rename(2)`, recording
`.previous`. Releases are never deleted automatically (a cached `index.html` still fetches its hashed assets).
The Gateway reads files per request, so publishing and rollback never restart it. Before step 3 the edge does not
route `/app/` to the Gateway, so this publish is invisible; afterwards `WEB_PUBLISH_VERIFY_PUBLIC=1` also
compares the public `/app/` with the local build; turn it on for every publish once R5-F7 is live, since a
broken publish otherwise goes unnoticed until a user reports it. The installer runs as root from the private
temporary directory, so the release SSH user needs unrestricted passwordless sudo (`sudo -n`): a sudoers rule
narrowed to one command cannot match the per-run path. Confirm this before the first run. Do not publish or roll
back the Web app while R5-F7 is running; the rollout re-checks the published release after taking its lock and
stops if it changed.

**3. R5-F7.** Prepare a root-only `0600` configuration from `ops/production.web-app-rollout.example.json`,
validate it against `ops/hermes-go-production-web-app-rollout-config.schema.json`, and run from the matching
schema-10 operator bundle:

```bash
node scripts/production-web-app-rollout.mjs \
  --config /secure-input/hermes-go/production-web-app-rollout.json \
  --confirm production:<configured-hostname>
```

Admission requires: the running release equal to the bundle target, schema 15/PostgreSQL 18 and at least
0.4.17; the active unit carrying the Web mount; `web/current` a relative link into `web/releases/` with an
`index.html`; the environment exactly `email_sharing_components`; the binding, identity-Web and sharing includes
each once with byte-exact route files; no Web app include yet; Legacy, the Connector WebSocket, the device
WebSocket guard and `/internal/version` healthy; and `/app/` not already served as the shell. Under the shared
deployment lock it writes `<configRoot>/account/web-app-routes.conf` (only `location = /app` and
`location ^~ /app/`: every API the Web app calls was already forwarded by R5-F2/F4/F5), includes it after the
sharing include, runs `nginx -t` and reloads, writes the environment with both flags `1`, and restarts the active
Gateway. It then verifies, twice across the observation window, the full component surface plus
`accountAuth.webDeviceAccess`, `/app` → 308 `/app/`, `/app/` 200 HTML with `no-store` and a CSP without
`unsafe-inline`/`unsafe-eval` that allows the service worker, `/app/sw.js` scoped to `/app/`, the cookie-less
device API answering 401, the Connector WebSocket 101 and the device WebSocket 401. Any failure restores the
environment and site bytes, removes the route file, reloads, restarts and re-verifies the component state.
`HR-OPS-026` names all failures; inspect `/var/lib/hermes-go/ops/web-app-rollout.json` before retrying.

Later Web releases repeat step 2 only. Later Gateway releases preserve `email_sharing_components_web` (R5-F1
recognizes it, its candidate smoke requires the capability, and its account smoke requires the `/app/` shell).

**Rollback limits and turning the Web app off.**

- After Gateway 0.4.17 the active environment has 45 lines, which a schema-9 (0.4.16) operator bundle refuses to
  parse, so `--operation rollback` and `recover` must run from the schema-10 bundle. Keep that bundle next to the
  previous one.
- After R5-F7, the Gateway cannot be rolled back below 0.4.17: the candidate smoke requires
  `accountAuth.webDeviceAccess`, fails on the older release, and restores the current one.
- R5-F7 has no reverse command. To turn the Web app off by hand, under the deployment lock:
  1. rewrite the active `gateway.env` with `ACCOUNT_WEB_DEVICE_ACCESS_ENABLED=0` and `WEB_APP_ENABLED=0`, keeping
     all 45 lines;
  2. remove the `include …/web-app-routes.conf;` line from the site file and delete the route file;
  3. run `nginx -t`, reload nginx, and restart the active Gateway;
  4. move `web-app-rollout.json` aside.

  This returns to `email_sharing_components`. The published releases can stay: nothing routes to them. The iPhone checks in docs/SMOKE_TEST.md
("Web app on iPhone") need a real device after step 3.

### 2026-09-22 authorized production result

Owner-authorized merge and deployment. Artifacts from `Gateway OCI` run 35689066912 on `main 86fc250b78a5`
(PR #371, the 0.4.17 bump on top of #363/#368/#369): Gateway `0.4.17-86fc250b78a5` (archive SHA-256
`a8601e6db47d489992454bfea79540f2794df1f1047ab5a0b9109501a8bafe6d`, containerd image
`sha256:5467d23be13c89ee3e79d86fc56dc5ced55443820e95daf69c907e6a3364bdf3`) and schema-10 operator bundle
`Hermes-R5D-Ops-86fc250b78a5` (archive SHA-256 `6f605ce338ed204950dc6d749029095fcee98b9480597c0c9cc18fe996554cb3`),
verified locally and again on the host, extracted at `/opt/hermes-go-ops/86fc250b78a5`.

1. **Gateway 0.4.17 (R5-F1), operator `codex-r5f2`.** Run `90b91434-eb8e-4c39-a358-4e7316946cb9` committed at
   about 05:23Z: blue active, green inactive as the rollback point, `current` → `releases/0.4.17-86fc250b78a5`,
   `previous` → `releases/0.4.16-0adccd7b834f`. The blue environment was written in the 45-line form with both Web
   flags `0` and `WEB_APP_DIR=/opt/hermes-go/web/current`; the blue unit carries
   `--mount type=bind,src=/opt/hermes-go/web,dst=/opt/hermes-go/web,readonly`; deploy created
   `/opt/hermes-go/web/releases`. Public `/v2/capabilities` reported 0.4.17 without `webDeviceAccess`.
2. **Web publish.** `scripts/publish-web-app.sh` from a clean `main c2ab2f79aacf` (Web gate: 338 tests, build)
   installed `releases/0.1.0-c2ab2f79aacf` (8 files, directories 0755, files 0644, root) and pointed `current`
   at it; public `/app/` still answered 404 from the edge.
3. **R5-F7.** From the extracted bundle, with `/secure-input/hermes-go/production-web-app-rollout.json` (root
   `0600`, same shape as the sharing configuration: origin `https://mrlgs.net`, host `test`, observation 30 s),
   run `42997f02-ae40-42d9-8531-6d3e7e4b21f4` committed on blue between 08:22:43Z and 08:23:19Z. Independent
   checks afterwards: capabilities `webDeviceAccess: true`; `/app` 308 → `/app/`; `/app/` 200 HTML, `no-store`,
   CSP `default-src 'none'; script-src 'self'; … connect-src 'self' wss://mrlgs.net; … worker-src 'self'; …
   frame-ancestors 'none'`, `X-Frame-Options: DENY`, bytes identical to the published `index.html`; hashed asset
   200 with `immutable`; `sw.js` `no-cache` + `Service-Worker-Allowed: /app/`; manifest
   `application/manifest+json`; cookie-less device API 401; `/account` 200; legacy `/api/status` without a
   token 401. Blue container healthy, zero restarts, no warning-or-worse log lines in the first two minutes; the
   site file gained only `include /etc/hermes-go/account/web-app-routes.conf;`; DERP, Nginx and the release server
   stayed active.

Unrelated to this rollout and already failing before it: `hermes-go-production-monitor.service` reports
`HR-OPS-012` (`disk_capacity:warning` at about 15 GiB free, `database_backup:critical` because the off-host status
is about 11 days stale). The Mac-side `com.hermesgo.postgresql-offhost` LaunchAgent has failed hourly since about
2026-09-10 with `postgresql_automation_restore_container_start_failed`: Docker Desktop is not running on the Mac
mini, so the disposable restore container cannot start. HK captures continue daily. The iPhone checks in
docs/SMOKE_TEST.md ("Web app on iPhone") remain to be done on a device.

## Production schema-changing release (R5-F8; production complete 2026-09-22)

R5-F8 is the dedicated path for a Gateway release whose `releaseContract.databaseSchemaVersion` is higher than the
running one. It exists because R5-F1 must not change the schema and the older image's readiness requires an exact
schema: after a migration the older image answers `/readyz` with `migrations: "mismatch"` (it keeps serving; nothing
routes on readiness, see the 0.4.9 precedent above), so the migration is forward-only and every failure after it is
fixed forward with a newer release. Source merge and bundle generation do not authorize production execution.

1. **Fresh backup, verified off-host.** Run a capture on the host (the scheduled capture service, or
   `scripts/postgresql-automation.mjs capture` from the operator bundle) and let the Mac off-host cycle export,
   restore-smoke and activate it. The monitor's active status file then names that generation.
2. **Configuration.** Prepare a root-only `0600` file from `ops/production.schema-release.example.json`, validated
   against `ops/hermes-go-production-schema-release-config.schema.json`: the R5-F1 configuration (whose
   `targetArtifactManifest` names the schema-changing bundle), the database URL source (root `0600`) with the
   production `ssl` and `migrationLockId` values used by R5-F2, and the backup gate (`activeStatusFile`,
   `maximumAgeMinutes` 5–720).
3. **Run** from the schema-11 operator bundle built from the same commit as the Gateway bundle:

   ```bash
   node scripts/production-schema-release.mjs \
     --config /secure-input/hermes-go/production-schema-release.json \
     --confirm production:<configured-hostname>
   ```

Admission is R5-F1's admission (with the schema check deferred to R5-F8), an account runtime, a target exactly one
schema step ahead, and an active backup status for this host and the current schema whose off-host hash matches and
whose `backupCompletedAt` is within the bound. Execution is the unchanged R5-F1 machine with the database handed only
to the deployment step: under the deployment lock, after the checkpoint, the target image's migrator runs
(`DATABASE_MIGRATION_OK`, advisory lock, 120 s bound), then the candidate starts and must report schema-matched
readiness, and the switch, observation window and commit proceed as for R5-F1. `assessReleaseTransition` admits the
step only for this entrypoint (`allowDatabaseSchemaAdvance`, deploy, exactly +1); every rollback still needs an
identical schema. `HR-OPS-027` names all failures and its technical cause says what happened:
`schema_release_failed_before_migration` (nothing changed; retry), `schema_release_migrated_degraded` (the database
is ahead and the older release is serving without readiness; fix forward), or `schema_release_migration_state_unknown`
(look before doing anything).

After a successful run, before closing the window: move the three backup pins to the new schema and artifact (the
HK capture-schedule configuration, the Mac off-host configuration including its `targetArtifactManifest`, and the
production monitor's `backup.expectedDatabaseSchemaVersion`), then run a fresh capture → off-host restore → activate
cycle and a monitor pass. Until then the next capture fails `postgresql_database_subject_mismatch` by design.

Not rehearsed: the disposable-host R5-D workflow has no account-mode database path, so R5-F8 is covered by unit tests
(admission, backup gate, delegation, failure classification, the transition allowance) and by the step-by-step
verification of the production run only.

### Explicit two-step migration plan (HG-222, owner-approved 2026-10-21)

The default R5-F8 admission remains exactly +1. For a reviewed +2 transition only, the private
schema-release configuration may include `schemaAdvancePlan`: `fromSchemaVersion`,
`toSchemaVersion`, `sourceCommit`, `targetSourceCommit`, `targetImageId`, `targetArchiveSha256`, the ordered `migrations` array
(`fileName` and SHA-256 for each of the two SQL files), and an absolute `rehearsalEvidenceFile`.
Both schemas and commits must match the actual source/target manifests. No routine deploy or
rollback accepts a schema change, and no three-step plan is accepted.

Run from the verified target operator bundle on the **off-host recovery Mac**, against a new,
empty disposable PostgreSQL instance and a protected restore config for the current schema:

```bash
node scripts/rehearse-schema-advance.mjs \
  --offhost-config /secure-recovery/postgresql-offhost.json \
  --generation <the-fresh-verified-backup-generation> \
  --target-manifest /secure-recovery/target.manifest.json \
  --evidence /secure-recovery/schema-rehearsal.json \
  --confirm isolated:<actual-recovery-hostname>
```

This restores the encrypted backup and runs the old image's exact-schema/account checks first,
then runs the target image's official migrator and requires both contiguous migration numbers,
exact target schema and target account smoke before writing an exclusive mode-0600 receipt.
This mode uses the existing off-host container lifecycle and removes the disposable database,
random URL/password files and source-restore scratch files on success or failure. A manual
`--restore-config <private-file>` mode without `--generation` also exists for a separately
managed empty isolated database; its caller must own cleanup on success and failure.
The private recovery key and plaintext database never leave the recovery host. The operator
bundle includes the migration SQL, so their hashes are checked again at production admission.

Transfer only the receipt, not the recovery private key. Its production hostname, different
recovery hostname, source/target commits, SQL hashes and encrypted-backup hash must match the
private plan and the fresh off-host backup status. The receipt has the same maximum age bound
as the backup and cannot predate it. Missing, stale, symlinked, non-private or mismatched proof
blocks the release. Only the resulting verified plan is passed through prepare and switch;
the existing deployment lock, immutable-image checks, migration advisory lock, readiness,
public smoke, observation and forward-only failure handling are unchanged.

HG-222's approved path is schema **18→20** through SQL **019 then 020**, using the existing
Gateway 0.4.33 backup and the new 0.4.34 image. This does not enable the separate profile/model
sync feature flags. After migration, update the capture, off-host and monitor pins to schema20
and the verified image, then complete the new backup/restore/activation/monitor cycle above.
Publication and physical-device acceptance still require their own evidence.

### 2026-09-22 authorized production result (Gateway 0.4.18, schema 15 → 16)

Owner-authorized (HG-94: version gate 0.4.18, no rollback below 0.4.18, the compatibility-check allowance).
Operator `claude-hg94`. Final artifacts from `Gateway OCI` run 35720662485 on `main 1d6322f51558`: Gateway
`0.4.18-1d6322f51558` (archive SHA-256 `e73cc053938ebfdfa72f378c73577ae9718b8f91b4559f48d01664f36084b122`) and
schema-11 operator bundle `Hermes-R5D-Ops-1d6322f51558` (SHA-256
`8d2946676bba1a91b575abe8359f185e072af7a1334573c41121157f5051f2f5`), verified locally and on the host, gateway
bundle at `/secure-input/hermes-go/gateway-0.4.18-1d6322f`, operator bundle extracted at
`/opt/hermes-go-ops/1d6322f51558`; `production-release.json` retargeted (previous copy
`production-release-86fc250b78a5.json`).

1. **Backup.** The Mac off-host cycle had failed hourly since 2026-09-10 (Docker Desktop not running); with Docker
   started it activated generation `20260921T192839006Z`, then a fresh HK capture `20260922T102335821Z` (schema 15)
   was exported, restore-smoked and activated at 10:24:46Z.
2. **Run 1 (bundle 5bf63b2b8d4a), 11:02Z** — stopped at admission, `schema_release_admission_failed:
   production_release_runner_required`; nothing changed. R5-F8 called the R5-F1 admission without the default
   command runner (fixed in #380).
3. **Run 2 (bundle 194115c43b60), 11:12Z** — migrated the database to 16 and verified the 0.4.18 candidate on green,
   then the switch's pre-routing migration re-check failed (`database_migration_container_failed`): it ran the
   manifest's Docker image ID, which names no image on this containerd store. The candidate stopped before the
   source; 0.4.17 kept serving with `migrations: mismatch` readiness (degraded, no user-facing outage) from 11:12Z
   to 11:25Z. HR-OPS-027 classified it `schema_release_migrated_degraded`. Fixed in #381 (re-check with the loaded
   image; `recover` accepts `candidate_verified`).
4. **Recover + run 3 (bundle 1d6322f51558), 11:24Z** — R5-F1 `--operation recover` restored the committed 0.4.17
   journal (recovered run `488eaa10`, stage `candidate_verified`); R5-F8 run `27c7e115-20bb-43fb-a137-090d546ea24b`
   (migrator a no-op at 16) committed: green active, `current` → `releases/0.4.18-1d6322f51558`, `previous` →
   `releases/0.4.17-86fc250b78a5`. Green readiness `ready` (migrations ok), Docker healthy, no warn-or-worse lines;
   public capabilities 0.4.18 without `push`, `/app/` 200. The stopped blue unit shows `failed` (0.4.17 exited 1
   on SIGTERM); it is disabled and only the rollback point, which schema 16 now forbids anyway.
5. **Backup pins moved to 16.** HK `postgresql-capture-schedule.json` and `production-monitor.json`
   (`.pre-schema16` copies kept); Mac `postgresql-offhost.json` to schema 16 with the 0.4.18 gateway manifest from
   `~/.hermes-go/recovery/r5e7/operator-1d6322f51558`, and the LaunchAgent to that operator's
   `postgresql-automation.mjs` (`.pre-schema16` copies kept). The restore smoke needs the target image loaded in
   the Mac's Docker (`docker load` of the 0.4.18 archive; its ID is the manifest's containerd ID). Capture
   `20260922T112754252Z` (schema 16) was restore-smoked and activated at 11:40:44Z; the production monitor then
   passed every check, clearing the long-standing `database_backup:critical`.

## Production FCM push rollout (R5-F9; production complete 2026-09-22, device delivery pending)

R5-F9 turns on FCM wake hints (docs/ARCHITECTURE.md, "Push wake hints"). It requires Gateway ≥ 0.4.18 (schema 16,
so R5-F8 first) running in `email_sharing_components_web`. From 0.4.18 on, R5-F1 writes the 47-line environment:
the 45-line form plus `ACCOUNT_PUSH_ENABLED=0` and `ACCOUNT_FCM_SERVICE_ACCOUNT_FILE=/run/hermes-go/secrets/fcm-service-account`;
the Gateway reads the key only while the flag is `1`.

Place the Firebase service-account JSON for project `hermesgo-94bbc` at a root-owned `0600` path outside `/opt`,
`/etc` and `/var/lib/hermes-go` (e.g. `/secure-input/hermes-go/fcm-service-account.json`, ≤ 16 KiB). Prepare a
root-only `0600` config from `ops/production.push-rollout.example.json`, validate it against
`ops/hermes-go-production-push-rollout-config.schema.json`, and run from the schema-11 operator bundle:

```bash
node scripts/production-push-rollout.mjs \
  --config /secure-input/hermes-go/production-push-rollout.json \
  --confirm production:<configured-hostname>
```

Admission refuses any other mode, an older or schema-15 release, drifted binding/identity-Web/sharing/web-app
routes, an existing `account/push-routes.conf` or `secrets/fcm-service-account`, and a key that is not a
service-account JSON of the configured project. It verifies the Web state (no `capabilities.push`; the public
push-registration route is not forwarded; the Gateway answers 404 on loopback). Under the deployment lock it installs
the key as `secrets/fcm-service-account` (`0440 root:1000`), adds `location = /v2/installations/current/push-registration`
(8k body) right after the web-app include, runs `nginx -t`, reloads, writes the 47-line environment with
`ACCOUNT_PUSH_ENABLED=1`, and restarts the active slot. It then verifies twice across `observationSeconds`:
`capabilities.push` is exactly `{providers:["fcm"]}` publicly and on loopback, unauthenticated PUT/DELETE on the
route return 401, and `/app/`, Legacy status, version identity and both WebSockets are unchanged. Any failure
restores the environment and site bytes, removes the route file and the key, reloads, restarts and re-verifies the
Web state. `HR-OPS-028` names all failures; inspect `/var/lib/hermes-go/ops/push-rollout.json` (it holds no key
material) before retrying. After R5-F9 routine releases preserve `email_sharing_components_web_push` (R5-F1 and the
candidate smoke require the capability).

To turn push off by hand: under the deployment lock set `ACCOUNT_PUSH_ENABLED=0` (keep 47 lines), remove the push
include line and route file, run `nginx -t`, reload, restart, then delete the key file and move `push-rollout.json`
aside. That returns to `email_sharing_components_web`; phones fall back to their periodic inbox check.

### 2026-09-22 authorized production result

Owner-authorized. The service-account key (project `hermesgo-94bbc`) was copied by the owner to the host and
installed as `/secure-input/hermes-go/fcm-service-account.json` (root `0600`); configuration
`/secure-input/hermes-go/production-push-rollout.json` (origin `https://mrlgs.net`, host `test`, observation 30 s).
From `/opt/hermes-go-ops/1d6322f51558`, run `1956d7a7-4a94-4d47-9536-1a4509d551b1` committed on green between
11:49:56Z and 11:50:30Z. Independent checks afterwards: public capabilities `push: {"providers":["fcm"]}` on 0.4.18
with `webDeviceAccess` still true; unauthenticated PUT and DELETE on `/v2/installations/current/push-registration`
401; `/app/` 200; green readiness ready, Docker healthy, no warn-or-worse lines; the 47-line environment with
`ACCOUNT_PUSH_ENABLED=1`; the key installed `0440` for the container group. Known: this key was exposed in a
screenshot during setup and the owner chose to keep it for now; rotate it (new key → re-run the key install by
hand under the lock, restart) before relying on push long-term. Delivery to a real phone is not yet verified: it
needs an APK built with the Firebase client values and a phone with Google Play services (docs/SMOKE_TEST.md,
"HG-94").

## Routine release: Gateway 0.4.19 with Web batch 4 (R5-F1; production complete 2026-09-22)

Owner-authorized (merge and deployment, 2026-09-22). Operator `claude-webapp`. The release carries Web batch 4
(#385): the browser allowlist admits session rename / archive / delete, workspace move, the session-scoped
`/model … --session` switch, the session's reasoning effort, `process.list` and `session.access`, each in one
parameter shape, and `/v2/capabilities` adds `accountAuth.webDeviceFeatures`. Database schema 16 unchanged, no
migration, mode `email_sharing_components_web_push` preserved, so this is a routine R5-F1 release; rollback to
0.4.18 stays possible (same schema). The HG-94 session was told before the run and held its own production work.

Artifacts from `Gateway OCI` run 35729541374 on `main 81d7d5de9524` (the version bump, #386): Gateway
`0.4.19-81d7d5de9524` (archive SHA-256 `a2bb97e30f4df2ac86e9374d3a40a4a84b8952b8af79b224cdbe6d4f37c42e4d`, containerd
image `sha256:57c8464a8b10…`) and operator bundle `Hermes-R5D-Ops-81d7d5de9524` (SHA-256
`d7ed9efcc1cf188a04446b06067c80919936eb4e34c1e8e4c8a9ab3db5e2427e`), both verified locally, re-hashed on the host,
and the operator bundle verified again from its extracted copy at `/opt/hermes-go-ops/81d7d5de9524`. Bundles and
the operator archive live in `/secure-input/hermes-go/gateway-0.4.19-81d7d5d/` (root `0600`).
`production-release.json` was retargeted and its operator set to `claude-webapp` (previous copy
`production-release-1d6322f51558.json`).

Run `7a44374f-3af6-438e-a9ef-83db5ed75414` (`production-deploy`) committed: `activeSlot: blue`, `previousSlot: green`,
`preparedStage: candidate_verified`, `current` → `releases/0.4.19-81d7d5de9524`, `previous` →
`releases/0.4.18-1d6322f51558`. Independent checks afterwards: public capabilities `server.version` 0.4.19,
`push: {"providers":["fcm"]}` unchanged, `webDeviceAccess: true` and `webDeviceFeatures` listing
`session-manage`, `session-delete`, `workspace-move`, `model-select`, `process-list`, `session-access`; `/app/` and
`/account` 200; a cookie-less device API call 401; blue readiness `ready` (migrations ok), Docker healthy, zero
restarts, no warn-or-worse lines; green inactive (rollback slot); nginx and DERP active. `xray.service` has been
inactive since 2026-08-30 and was not touched. Backup pins (schema 16) and the Mac off-host configuration are
unchanged — the restore smoke's 0.4.18 image still matches the schema.

Web package `0.1.0-81d7d5de9524` was published right after the switch (`scripts/publish-web-app.sh`, previous
`0.1.0-5bf315338d4b`); the public shell's assets are byte-identical to the local build. Real-iPhone checks for
batches 2–4 remain open (`docs/SMOKE_TEST.md` items 11–13). Rollback: `--operation rollback` with the 0.4.18
bundle (`/secure-input/hermes-go/gateway-0.4.18-1d6322f/`) as `targetArtifactManifest`; the Web package hides the
batch-4 features by itself once `webDeviceFeatures` is gone, and `scripts/publish-web-app.sh --rollback` returns
the previous Web package.

## Routine release: Gateway 0.4.20 with Web batches 5–6 and the HG-104 edge work (R5-F1; production complete 2026-09-23)

Owner-authorized (merge, version gate and deployment, 2026-09-23). Operator `claude-hg104`. The release carries
HG-104 (permessage-deflate on the Connector control sockets, `status`/`bytes`/`chunks`/`ttfbMs` on `http.tunnel`
logs, and the client-side session-list debounce plus chat-history paging), the HG-101/102/103 push fixes (#388)
and Web batches 5 (#389) and 6 (#395). Database schema 16 unchanged, no migration, mode
`email_sharing_components_web_push` preserved — a routine R5-F1 release; rollback to 0.4.19 stays possible
(same schema).

Artifacts from `Gateway OCI` run 35804527315 on `main 2b8cbc5c6f2f` (the version bump, #398): Gateway
`0.4.20-2b8cbc5c6f2f` (archive SHA-256 `8dc617a909d91524d050d36fc8ea05cb07aaf29897f02bb7d1d245d58660f873`,
image `hermes-remote-gateway:0.4.20-2b8cbc5c6f2f`) and operator bundle `Hermes-R5D-Ops-2b8cbc5c6f2f` (SHA-256
`1a6bc1787c43f4c222c27943cd80070fae6fa20902f566bdf21a00b2a5ecedde`), both verified locally, re-hashed on the host,
and the operator bundle verified again from its extracted copy at
`/opt/hermes-go-ops/2b8cbc5c6f2f7f1240062d5ca1b890a7e75efe24`. Bundles live in
`/secure-input/hermes-go/gateway-0.4.20-2b8cbc5c/` (root `0600`). `production-release.json` was retargeted and its
operator set to `claude-hg104` (previous copy `production-release-81d7d5de9524.json`).

Run `d0bd0a29-55f9-4087-931d-6205bb55a048` (`production-deploy`) committed: `activeSlot: green`,
`previousSlot: blue`, `preparedStage: candidate_verified`, `current` → `releases/0.4.20-2b8cbc5c6f2f`, `previous` →
`releases/0.4.19-81d7d5de9524`. Independent checks afterwards: public capabilities `server.version` 0.4.20;
loopback `/internal/version` `serverVersion` 0.4.20 with `sourceCommit` `2b8cbc5c…` and `sourceDirty: false`;
`/internal/account-connectors` showed both account Connectors reconnected (generations 7 and 8) within a minute of
the switch, which is also the permessage-deflate check — the ws client negotiates the extension by default;
`/relay-health` ok; an unauthenticated device WebSocket upgrade still 401; blue inactive as the rollback slot.
`xray.service` has been inactive since 2026-08-30 and was not touched. Backup pins (schema 16) are unchanged.

Web package `0.1.0-de9be41d71e0` was published right after the switch (`scripts/publish-web-app.sh` with
`WEB_PUBLISH_VERIFY_PUBLIC=1`, previous `0.1.0-22d05ddfc1e2`). Android 0.1.141 (code 142) was published through
`scripts/android-release-train.mjs` in the same window. Rollback: `--operation rollback` with the 0.4.19 bundle
(`/secure-input/hermes-go/gateway-0.4.19-81d7d5d/`) as `targetArtifactManifest`, and
`scripts/publish-web-app.sh --rollback` for the Web package.

## Routine release: Gateway 0.4.21, session window 180 days (R5-F1; production complete 2026-09-23)

Owner-authorized (merge and deployment, 2026-09-23). Operator `claude-webapp`. The release carries one
behaviour change: the refresh window goes from 30 to 180 days, still rolling — every rotation restarts it
(#402). It followed two Web-only publishes the same morning: the cold-start session resume (#400, the actual
reason the owner kept being asked for an email code) and the no-page-zoom fix (#397). Database schema 16
unchanged, no migration, mode `email_sharing_components_web_push` preserved, so this is a routine R5-F1
release; rollback to 0.4.20 stays possible (same schema). All peer sessions were idle at the time, so no
other production work was in flight.

Artifacts from `Gateway OCI` run 35811630564 on `main 09499b505ce7` (the version bump, #403): Gateway
`0.4.21-09499b505ce7` (archive SHA-256 `b56c941da431d3e997f055a6f16e26c17c4ac33b68a4cc8905992faa427ea89d`) and
operator bundle `Hermes-R5D-Ops-09499b505ce7` (SHA-256
`81f983a7b3a4386c877fac33f1853be5a5b0b22a143a525fb6c90f6ab7595a8a`), both verified locally, re-hashed on the
host after transfer, and the operator bundle verified again from its extracted copy at
`/opt/hermes-go-ops/09499b505ce7ed2bb18793d4ba262ed4621dac6d`. Bundles live in
`/secure-input/hermes-go/gateway-0.4.21-09499b50/` (root `0600`). `production-release.json` was retargeted and
its operator set to `claude-webapp` (previous copy `production-release-2b8cbc5c6f2f.json`).

Run `e61a3f37-7e1b-4e61-8cb8-3f3e8151784e` (`production-deploy`) committed: `activeSlot: blue`,
`previousSlot: green`, `preparedStage: candidate_verified`, `current` → `releases/0.4.21-09499b505ce7`,
`previous` → `releases/0.4.20-2b8cbc5c6f2f`. Independent checks afterwards: public capabilities
`server.version` 0.4.21 with `push: {"providers":["fcm"]}` and `webDeviceFeatures` unchanged; `/app/` and
`/account` 200; an unauthenticated `GET /v2/devices/<id>/ws` upgrade still 401; loopback `/readyz` 200
(migrations ok); Docker healthy with zero restarts and no warn-or-worse lines; both account Connectors
reconnected within a second of the switch (02:54:52Z and 02:54:53Z); green inactive as the rollback slot;
the retired `hermes-remote-gateway` unit inactive; nginx and DERP active. The short-lived `mac-mini` legacy
Connector in the log is the release's own public smoke, the same pattern the previous slot shows.
`xray.service` has been inactive since 2026-08-30 and was not touched. Backup pins (schema 16) are unchanged.

Web package `0.1.0-14e3405d5aaa` was published before the Gateway switch (`scripts/publish-web-app.sh` with
`WEB_PUBLISH_VERIFY_PUBLIC=1`, previous `0.1.0-de9be41d71e0`); it is independent of the Gateway version.
Rollback: `--operation rollback` with the 0.4.20 bundle
(`/secure-input/hermes-go/gateway-0.4.20-2b8cbc5c/`) as `targetArtifactManifest`, and
`scripts/publish-web-app.sh --rollback` for the Web package. Sessions issued before the switch keep their
30-day expiry until their next rotation.

## Routine release: Gateway 0.4.23, HG-120–122 diagnostics (R5-F1; production complete 2026-09-24)

Owner-authorized merge and release. The change adds cross-end request correlation and timing diagnostics;
the database remains at schema 16, the release contract and minimum clients are unchanged, and no Web
package was published. PR #419 merged the behavior, and red-light version PR #420 allocated Gateway
0.4.23 alongside Connector 0.1.9 and Desktop 0.2.27. This Gateway deployment does not itself publish a
signed Desktop or Android artifact.

The matching successful `Gateway OCI` run 35980031711 on `main 6420120b6712` supplied Gateway
`0.4.23-6420120b6712` (archive SHA-256
`cee92ef5e5f5575871e63cbe50f5982bc22de5fcb5c24aeba490b6f731d770c1`) and operator bundle
`Hermes-R5D-Ops-6420120b6712` (SHA-256
`35372a7a265fbbbbd4784f6b02660199b91aba095dd2b26afd666a3a713a4605`). Both manifests and
archives were verified locally, re-hashed on the host, and the operator bundle was verified again from
the extracted copy at `/opt/hermes-go-ops/6420120b67125651baa8bd644141be7d33e89e10`. The new
private bundle is at `/secure-input/hermes-go/gateway-0.4.23-6420120b/`; a separate release config
pins it without overwriting the prior config.

R5-F1 run `9c4977ab-7375-4535-b454-d84e82d384bf` committed with `activeSlot: blue`,
`previousSlot: green`, `preparedStage: candidate_verified`, `current` →
`releases/0.4.23-6420120b6712`, and `previous` → `releases/0.4.22-566538d87e38`. Independent
checks found public capabilities `server.version` 0.4.23 and unchanged client minima, `/account` and
`/app/` 200, `/relay-health` healthy, loopback `/readyz` 200, the blue container healthy with zero
restarts, no warning-or-worse blue unit journal lines in the five-minute window, green inactive,
and `nginx -t` successful. The previous 0.4.22 bundle and slot remain available for the R5-F1
rollback operation; no rollback was needed.

## Routine release: Gateway 0.4.24, HG-140 tunnel-revalidation fix (R5-F1; production complete 2026-09-26)

Owner-authorized merge and release. The change stops the 5-second account-tunnel revalidation from
presenting transient failures (a Postgres hiccup, a Mac connector blink) to the phone as
`4403 "account authorization changed"`: authorization and binding end-states still close 4403
immediately, configuration errors close 1013, transient failures are tolerated for three
consecutive ticks (~15 s) and audited as `app.tunnel.revalidation_failed` /
`app.tunnel.revalidation_exhausted` (failureKind, accountErrorCode, underlying error — the old code
swallowed the error), then closed as `1013 "account service unavailable"`. The access-revocation
bus path is unchanged. No release-contract, minimum-clients, or database change; no Web package
was published.

PR #445 (merge `8ba80163`) carried the behavior; red-light version PR #447 allocated Gateway
0.4.24 (merge `0fb01cc9`) so the public `server.version` distinguishes the fix from
0.4.23-6420120b. The matching successful `Gateway OCI` run 36237632257 on `main 0fb01cc9` supplied
Gateway `0.4.24-0fb01cc91f20` (archive SHA-256
`9c3f54c0ff038b17a3973bde4a1e698a8ac514351040b527b9037ae1fb0f28f3`) and operator bundle
`Hermes-R5D-Ops-0fb01cc91f20` (SHA-256
`b5fd2b2c434f5d28c9c4c396449651eef7894cd785884be48e221f72f8ede797`). Both manifests and archives
were verified locally, re-hashed on the host after transfer, and the operator bundle verified
again from the extracted copy at
`/opt/hermes-go-ops/0fb01cc91f201ed20fdc6b6ba1f388242af527d0`. The private Gateway bundle is at
`/secure-input/hermes-go/gateway-0.4.24-0fb01cc9/`; the release config is
`production-release-hg140.json` (copied from the hg120-122 config, operator `claude-hg140`).

R5-F1 run `00a9c81a-bc47-4d1d-a9cf-a9c2231330ca` committed with `activeSlot: green`,
`previousSlot: blue`, `preparedStage: candidate_verified`, `current` →
`releases/0.4.24-0fb01cc91f20`, `previous` → `releases/0.4.23-6420120b6712`. Independent checks
found public capabilities `server.version` 0.4.24 with unchanged client minima, `/account` and
`/app/` 200, `/relay-health` healthy with the expected retired-Legacy `connectors: 0`, loopback
`/readyz` 200, the green container healthy with zero restarts, no warning-or-worse green unit
journal lines, blue inactive (exit 0), and `nginx -t` successful. The 0.4.23 bundle and blue slot
remain available for the R5-F1 rollback operation; no rollback was needed.

## Edge JSON compression (2026-09-07, authorized)

Nothing on the path compressed anything. Hermes returns no `Content-Encoding` even when asked for gzip, the
Gateway's `selectResponseHeaders` forwards only four headers (`content-encoding` is not one of them), and the edge
had `gzip on` from `nginx.conf` with `gzip_types` and `gzip_proxied` still commented out — so the default
`gzip_types text/html` and `gzip_proxied off` meant `application/json` was never compressed. The cross-profile
session list (`?limit=500`, 195 sessions) had grown from 204 KB on 08-30 to 302 KB and is re-fetched on the
sessions screen's 250 ms / 1.25 s / 3 s refresh ladder; on 09-06 it alone accounted for 40.6 MB across 139
requests, 71% of the app's non-APK traffic.

Five directives were added at the top of `location ^~ /api/` in `/etc/nginx/conf.d/hermes-edge.conf`:

```nginx
gzip_types application/json;
gzip_proxied any;
gzip_vary on;
gzip_min_length 1024;
gzip_comp_level 6;
```

**Only `application/json`, and never a streaming type.** gzip makes Nginx buffer a chunked response until it ends:
a 5-chunk `application/json` stream that arrived at 202/403/603/804/1005 ms uncompressed arrived as a single
block at 1006 ms once compressed. `text/event-stream` is unaffected *because it is not listed* — it kept arriving
incrementally under the same config. The Gateway has no SSE or chunked-JSON endpoint today (`/api/mobile/events`
returns immediately; chat streams over WebSocket), so nothing regressed, but adding a streaming content-type here
later would silently destroy incremental delivery.

`/releases` is deliberately left out so the APK verification chain is untouched: `UpdateRepository` checks the
downloaded file's size and SHA-256 against the signed manifest, and `scripts/publish-android-apk.sh` fetches
`index.json` with curl. The cost is that `index.json` (117,961 B) is now the largest uncompressed item in a cold
start. Compressing it needs its own evaluation against `APP_UPDATE.md`, not a widened `gzip_types`.

Verified before the change on an isolated Nginx 1.28.3 on the same host (loopback ports, own prefix and pid, a
Node origin serving the real payloads; production never touched): JSON compressed and byte-identical after
decoding, binary artifacts and sub-1 KB bodies untouched, a client that sends no `Accept-Encoding` served
identical bytes, the `/api/ws` upgrade still `101` with a valid `Sec-WebSocket-Accept` and its frame intact, and
200 × 305 KB costing 0.84 s of worker CPU (4.2 ms/request). A control server proved the directives do not escape
the location: it inherits `gzip on` but, without `gzip_types`, still served uncompressed with `Content-Length`
intact — which is why `missiongo.mrlgs.net` and the release site are unaffected.

Applied at 22:23 with `nginx -t` then `systemctl reload nginx` (never `restart`): `worker_shutdown_timeout` is
unset, so old workers keep existing connections until they close and the Connector's `/v1/connect` tunnel and the
app's `/api/ws` both survived — `/relay-health` still reported `connectors: 1` with `mac-mini` online, and the
green container stayed up with zero restarts. DERP (`derper`, ports 8443 and 80) and `missiongo.conf` are on
different ports and a different server block and were not involved.

The site file's SHA-256 is now `4c67d49d…`, superseding the `422182b2…` recorded in the R5-F1 run above; the
pre-change bytes are kept at `/root/hermes-edge.conf.bak-20260907-2213`. This is expected: R5-F1 never rewrites
the site file — it only moves the upstream include — and its gate is the semantic
`satisfiesProductionNginxContract`, re-checked after the edit (one upstream include, exact `server_name`,
`proxy_pass http://hermes_go_gateway_production`, no 8444 proxy). The per-run hash in
`journal.checkpoint.nginxConfigSha256` is captured from the live file at the start of each run
(`ops/lib/deploy.mjs`), so it guards against the file changing *during* a release, not across releases. Do not
edit this file while a release is in flight; check `deploy-state.json` reports `committed` first. Rollback:

```bash
sudo cp -a /root/hermes-edge.conf.bak-20260907-2213 /etc/nginx/conf.d/hermes-edge.conf \
  && sudo nginx -t && sudo systemctl reload nginx
```

Production measurements, same endpoints, before and after (Nginx `body_bytes_sent`):

| Endpoint | Before | After | |
|---|---:|---:|---|
| `/api/profiles/sessions` | 314,219 | 26,969 | 11.7× |
| `/api/messaging/platforms` | 49,170 | 8,727 | 5.6× |
| `/api/cron/jobs` | 39,346 | 13,392 | 2.9× |
| `/api/config` | 28,368 | 10,325 | 2.7× |
| `/api/analytics/usage` | 27,088 | 5,542 | 4.9× |
| `/api/model/options` | 8,688 | 1,516 | 5.7× |
| `/api/sessions/<id>/messages` | 503,620 | 146,297 | 3.4× |
| `/api/status` | 1,464 | 671 | 2.2× |
| `/releases/index.json` | 117,961 | 117,961 | excluded by design |

A cold start that moved ~862 KB now moves ~200 KB, 118 KB of which is the untouched `index.json`. `/api/ws` and
`/api/mobile/events` are not compressed — a WebSocket is a `101` upgrade and an empty poll body is 77 B, below
`gzip_min_length`; their access-log numbers move for unrelated reasons and must not be read as a compression
ratio. The owner confirmed the app renders normally after a cold start and a session open.

After account mode starts, query `GET /internal/account-retention` only through the protected
loopback operations path. The first attempt may remain null for 60 seconds. Thereafter, alert on
`lastFailureAt` newer than `lastSuccessAt` (`HR-OPS-019`) or on a missing success across more than two
six-hour intervals. Deleted totals are process-local and may reset after a restart; they are evidence
of activity, not durable accounting. Do not publish this endpoint through Nginx or treat a cleanup
failure as authorization to restart/deploy—the scheduler preserves login availability and retries.

During an account-Connector migration, query `GET /internal/account-connectors` through the same
protected loopback path and internal Bearer token. Before stopping legacy, record
`legacyOnline >= 1`; after the Desktop reports `account_active`, require the intended binding UUID,
device ID, and generation in `connectors`, with `accountOnline >= 1`. `connectedAt` identifies the
current process-local WebSocket registration and resets after reconnect or Gateway restart. Pair it
with the signed-in account's `/v2/devices` `lastSeenAt` and end-to-end health; neither the public
`/relay-health` legacy count nor this live snapshot alone proves Android REST/WebSocket traffic.
The endpoint is read-only and does not authorize a restart, migration, or production deployment.

## HG-104 payload compression and edge timing (applied to production 2026-09-23)

**Status: applied to production on 2026-09-23, owner-authorized, alongside the Gateway 0.4.20 release.**
The timing `log_format` went in first (`/etc/nginx/conf.d/hermes-edge.conf`, backup
`/root/hermes-edge.conf.bak-20260923-0922`, new site-file SHA-256
`ecc23e5f2e174d96772143bacda068d38e93c2e7f9a062a90eb5570d4ef87c66`, superseding `4c67d49d…`), then the
release, then the device-API gzip (`/etc/hermes-go/account/binding-routes.conf`, backup
`/root/binding-routes.conf.bak-20260923-0927`, live file now hashes
`8fee179adbbb73cead70ccfaa87119645648af3d546afa0db3581129e0ff5b21` — the rollout-preflight mismatch described
below is therefore resolved). The steps below remain the procedure; re-read them before repeating any of it,
and note that a source merge or a new operator bundle still does not authorize a further application.

Pre-change baseline from `/var/log/nginx/hermes-edge.access.log` on 2026-09-23 between 00:36 and 09:27 CST:
`/v2/devices/*/api/profiles/sessions` 112 requests, 50,961,500 bytes, about 455 KiB each;
`/v2/devices/*/api/sessions/*/messages` 15 requests, 7,976,061 bytes, about 532 KiB each. The same window after
the change, taken from `/var/log/nginx/hermes-edge.timing.log`, is the after side of the comparison.

The 2026-09-07 edge compression covers only `location ^~ /api/` in the hand-maintained site file.
Account-mode clients (the Web app, and Android in account mode) read the same Hermes JSON through
`/v2/devices/<id>/api/…`, which lives in the rollout-managed `/etc/hermes-go/account/binding-routes.conf`
and had no gzip — so the session list and every history page crossed the edge uncompressed on that
path. HG-104 changes three things:

1. **Device API gzip (edge).** `renderMultiDeviceNginxRoutes()` now puts the same five directives as
   the `/api/` block (`gzip_types application/json; gzip_proxied any; gzip_vary on;
   gzip_min_length 1024; gzip_comp_level 6;`) inside `location ~ ^/v2/devices/[^/]+/api(?:/|$)` and
   nowhere else. The `/v2/devices/<id>/ws`, `/v2/connect` and binding/selection locations are
   unchanged. The same streaming caveat as above applies: only `application/json` is listed, so a
   streamed download (`application/octet-stream`, the only streamed type the tunnel carries today)
   still arrives incrementally. The rendered file's SHA-256 moves from
   `56d7ea3c24eee59176b279a939dd77ce0e908771a8171596a8812fae00158494` (live since R5-F4) to
   `8fee179adbbb73cead70ccfaa87119645648af3d546afa0db3581129e0ff5b21`; the only difference is the
   seven added lines (a two-line comment and the five directives).
2. **Connector hop deflate (Gateway).** The WebSocketServers behind `/v1/connect` and `/v2/connect`
   now negotiate `permessage-deflate` (threshold 1024 B, level 6, `memLevel` 7, both
   no-context-takeover flags so no per-connection zlib window outlives a message). The app-facing
   `/api/ws` and `/v2/devices/<id>/ws` explicitly do not. Tunnelled REST bodies travel base64-encoded
   inside JSON frames, so this is the hop where the Mac's uplink pays for every history page. The
   Connector's `ws` client offers the extension by default, so no Connector or Desktop release is
   needed; a client that does not offer it keeps working uncompressed. `maxPayload` still bounds the
   *inflated* size. This ships with the next Gateway image through the routine R5-F1 release and is
   rolled back with it; it involves no Nginx change (Nginx passes `Sec-WebSocket-Extensions`
   through).
3. **`http.tunnel` log fields (Gateway).** Each line now carries `status` (for a stream, the status
   of `response.start`, kept even if the stream later fails), `bytes` (decoded body bytes handed to
   the client, before edge compression), `chunks` (0 for a buffered response), `ttfbMs` (forward to
   the Connector's first response message) and `durationMs`; client aborts and out-of-order chunks
   are now logged too (`outcome` `client_aborted` / `error:invalid_response_chunk_sequence`).

### Why no rollout command re-applies the route file

`binding-routes.conf` is written only by R5-F3 (`renderBindingNginxRoutes`) and R5-F4
(`renderMultiDeviceNginxRoutes`), and R5-F4 admits only from the single-device `email_binding` state —
production left it on 2026-09-13, so re-running it fails preflight by design. Every later rollout
(R5-F5-A identity/Web, R5-F5-B sharing, R5-F7 Web app, R5-F9 push) only *checks* that the live file is
byte-identical to `renderMultiDeviceNginxRoutes()` of its own bundle. Two consequences:

- Applying gzip to production is a hand edit under the deployment lock, like the 2026-09-07 site-file
  edit, installing exactly the renderer's output.
- Until that edit is made, any of those rollouts run from an operator bundle built at or after this
  change stops in preflight with its `*_previous_routes_invalid` / `*_binding_routes_invalid` code
  (the live file still hashes `56d7ea3c…`). Routine R5-F1 releases and the R5-F8 schema release do not
  read this file and are unaffected. `satisfiesProductionNginxContract` checks only the site file and
  is unaffected either way.

### Applying the device-API gzip (only after explicit owner authorization)

From the extracted operator bundle of the commit that carries this change (the same
`/opt/hermes-go-ops/<commit>` layout the rollouts run from), with `deploy-state.json` reporting
`committed` and no release in flight, under the deployment lock:

```bash
cd /opt/hermes-go-ops/<commit>
node --input-type=module -e 'import { renderMultiDeviceNginxRoutes } from "./ops/lib/production-multi-device-rollout.mjs"; process.stdout.write(renderMultiDeviceNginxRoutes());' > /root/binding-routes.conf.hg104
sha256sum /etc/hermes-go/account/binding-routes.conf /root/binding-routes.conf.hg104
diff -u /etc/hermes-go/account/binding-routes.conf /root/binding-routes.conf.hg104
```

Proceed only if the live file hashes `56d7ea3c…`, the new one `8fee179a…`, and the diff is exactly
the seven added lines inside the `/api(?:/|$)` location. Then:

```bash
sudo cp -a /etc/hermes-go/account/binding-routes.conf /root/binding-routes.conf.bak-<yyyymmdd-hhmm>
sudo install -m 0644 -o root -g root /root/binding-routes.conf.hg104 /etc/hermes-go/account/binding-routes.conf
sudo nginx -t && sudo systemctl reload nginx
```

Always `reload`, never `restart` (see the 2026-09-07 note on `worker_shutdown_timeout`): existing
Connector tunnels and app sockets survive. Rollback is the same three lines with the backup as the
source. Afterwards verify with the commands below and record the new hash here.

### Recommended edge timing log (hand-maintained site file)

The existing `hermes_edge` format logs `$uri` (no query string) and no timings, so page sizes
(`limit`/`offset`), compression ratio and latency cannot be read back from it. Add a second format
and a second `access_log` next to the existing one in `/etc/nginx/conf.d/hermes-edge.conf` (same
backup / `nginx -t` / `reload` procedure as the 2026-09-07 edit; the existing log is unchanged):

```nginx
# Legacy clients may still put their app token in the /api/ws query string
# (app-websocket-authorizer.ts accepts ?token=); never log such a query.
map $request_uri $hermes_log_uri {
    ~*[?&]token=  $uri;
    default       $request_uri;
}

log_format hermes_edge_timing '$time_iso8601 $status $request_method $hermes_log_uri '
                              '$body_bytes_sent $request_time $upstream_response_time $gzip_ratio';
```

```nginx
    # inside the mrlgs.net server block, beside the existing access_log line
    access_log /var/log/nginx/hermes-edge.timing.log hermes_edge_timing;
```

Fields are space-separated in a fixed order: 1 time, 2 status, 3 method, 4 URI with query,
5 `body_bytes_sent`, 6 `request_time`, 7 `upstream_response_time`, 8 `gzip_ratio` (`-` when the
response was not compressed). The device routes in `binding-routes.conf` (and the other rollout
includes) declare no `access_log` of their own, so they inherit both server-level logs; no route file
needs changing. If a location ever declares its own `access_log`, it stops inheriting and must repeat
this line. The file sits under `/var/log/nginx/`; confirm the host's logrotate rule for
`/var/log/nginx/*.log` covers it before relying on it for long windows.

### Verification after applying

```bash
# JSON over the device API is compressed and varies on Accept-Encoding
curl -sS -o /dev/null -D - -H 'Accept-Encoding: gzip' -H 'Origin: https://mrlgs.net' -H "Cookie: <web session cookie>" \
  "https://mrlgs.net/v2/devices/<device-id>/api/sessions?limit=100" | grep -iE '^(HTTP|content-encoding|vary)'
# expect: 200, Content-Encoding: gzip, Vary: Accept-Encoding

# without Accept-Encoding: no Content-Encoding (identical decoded body)
curl -sS -o /dev/null -D - -H 'Origin: https://mrlgs.net' -H "Cookie: <web session cookie>" \
  "https://mrlgs.net/v2/devices/<device-id>/api/sessions?limit=100" | grep -iE '^(HTTP|content-encoding)'

# the device WebSocket location is untouched: the unauthenticated upgrade still answers 401
curl -sS -o /dev/null -w '%{http_code}\n' -H 'Connection: Upgrade' -H 'Upgrade: websocket' \
  -H 'Sec-WebSocket-Version: 13' -H "Sec-WebSocket-Key: $(openssl rand -base64 16)" \
  "https://mrlgs.net/v2/devices/<device-id>/ws"
```

A cookie-authenticated device read must look same-origin (`Sec-Fetch-Site: same-origin`, or an exact
`Origin`), hence the `Origin` header. Keep the cookie out of shell history (read it from a root-only
file). Then open a conversation in the
Web app and send a prompt: the answer must still stream incrementally (the `/ws` path is not
compressed), and `/relay-health` / `/internal/account-connectors` must still show the Connector online.
For the Gateway half, after the R5-F1 release that carries it, the Connector must reconnect and stay
online; `docs/SMOKE_TEST.md` "HG-104" lists the client-side checks, including history paging.

### Measuring before and after

Apply the timing log first — it changes no response — and collect a baseline window (at least one
normal day) before the gzip edit and before the Gateway release; then collect the same window after.
Compare per endpoint class, not per request:

```bash
LOG=/var/log/nginx/hermes-edge.timing.log
# request count and total bytes for history pages on the device API
sudo awk '$4 ~ /^\/v2\/devices\/[^\/]+\/api\/sessions\/[^\/?]+\/messages/ {n++; b+=$5} END {print n, b}' "$LOG"
# P50 / P95 of request_time for the same class
sudo awk '$4 ~ /^\/v2\/devices\/[^\/]+\/api\/sessions\/[^\/?]+\/messages/ {print $6}' "$LOG" | sort -n \
  | awk '{a[NR]=$1} END {if (NR) print "n=" NR, "p50=" a[int((NR+1)*0.50)], "p95=" a[int((NR-1)*0.95)+1]}'
# median compression ratio actually achieved
sudo awk '$4 ~ /^\/v2\/devices\/.*\/api\// && $8 != "-" {print $8}' "$LOG" | sort -n | awk '{a[NR]=$1} END {print a[int((NR+1)/2)]}'
```

Repeat with `/api/sessions\?`, `/api/profiles/sessions` and the legacy `/api/sessions/<id>/messages`
patterns. Read the numbers together with the client change: the history request count *rises* with
paging (one request per 100 rows scrolled) while bytes per request and P95 fall, so compare bytes and
latency to first render, not request count alone. `request_time` minus `upstream_response_time` is
the edge-to-client transfer; the Gateway's `http.tunnel` `ttfbMs` and `durationMs` split the upstream
part into Mac response time and tunnel transfer. For weak networks, measure in the Web app with the
browser's network throttling (for example Chrome DevTools "Slow 4G" / "3G"): record the Network
panel's transferred vs resource size for the history request and the time from opening a long
conversation to the first rendered message, before and after, on the same conversation.

## HG-145 50 MiB upload release

Release in this order: publish the signed managed Connector component, update the target Mac and
verify its control connection, deploy the matching Gateway bundle, then apply the two exact Nginx
upload locations before publishing an Android APK. The Connector must accept chunk acknowledgements
before a phone sends a file above the former 6 MiB limit. Keep the server-wide `10m` body limit.

The production site file needs `location = /api/files/upload` with `client_max_body_size 50m`,
`proxy_read_timeout 600s`, and `proxy_send_timeout 600s`, pointing at
`hermes_go_gateway_production`. The account binding routes need
`location ~ ^/v2/devices/[^/]+/api/files/upload$` **before** the generic device API regex, with
the same body limit and timeouts. `renderMultiDeviceNginxRoutes()` emits the latter location for
future regenerations. Back up the live site and binding routes before editing; run `nginx -t`,
reload Nginx, then verify both routes and that other API paths retain `10m`.

Use `docs/SMOKE_TEST.md` attachment checks against the updated Mac: verify an upload above 6 MiB,
one near 50 MiB, and rejection above 50 MiB through both Android entries; compare the Mac file's
SHA-256, reopen the conversation, and watch Gateway memory and Connector connection health. A
successful package gate or Cloud candidate smoke alone does not prove those production checks.

### HG-145 production publication — 2026-09-28

The implementation PR #466 merged as `4146db8f`; the Cloud release and exact account upload
route PR #467 merged as `1574c4a1`. Signed managed release **0.4.6** includes Connector
**0.1.11** from `1574c4a1`. Both public signed indexes and all six immutable files were
verified by full download before the indexes switched. The installed Mac mini upgraded to
0.4.6 through the Desktop UI; its managed Connector restarted from the 0.4.6 release directory,
reconnected, and the protected account-Connector check found two online connections. This was
an internal managed component upgrade, not a newly signed or notarized Desktop app.

The Gateway OCI bundle for `1574c4a1` passed its build gate and was deployed as Gateway
**0.4.26**. Production readiness and the protected version endpoint returned the same version
and source commit. The legacy and account upload locations alone received the 50 MiB body limit;
`nginx -t` passed before reload. An unauthenticated 11 MiB request reached Gateway auth and
returned 401 on both upload locations, while an ordinary API path still returned edge 413.
An authenticated 50 MiB upload through the public legacy location and a disposable Connector
returned 201; the received file's SHA-256 matched the source. During this transfer the Gateway
container peaked at about 72 MiB of its 256 MiB limit and later returned to about 59 MiB.
The disposable Connector exited after the probe, leaving the legacy connection count at zero.

Android release PR #468 merged as `b44c2678` after the local package gate and PR/main CI
passed. Tag `android-v0.1.155` published the internal APK through the automatic release
workflow. The public index reports version **0.1.155**, code **156**, source `b44c2678`,
and `Hermes-Remote-0.1.155-debug.apk`. A full public re-download matched the index's
33,077,569 bytes and SHA-256
`fcd4608c32c9f210b058eda81801a6ebdf2db20d97f4f96f6599a73e674e60f1`;
package, version, minimum SDK, and signing-certificate digest also matched. The CI-built
public APK has a different byte hash from the local package-gate APK; the public index and
re-downloaded artifact are the distribution pair.

Still requiring physical-phone and real-Hermes acceptance: both Android entry points with
PDFs above 6 MiB and near 50 MiB, the over-limit message, model reading, conversation
history, cancellation/retry, account-mode 50 MiB transfer, and Connector/phone memory during
those paths. The production probe covered the legacy public upload route and Gateway memory;
it did not perform those user workflows.

### Gateway 0.4.27 production publication — 2026-09-29

Release PR #478 merged as `4aca0885c39779eb7d627b0c1733dea9bb8ea06c` after its checks
passed. Its Gateway OCI run 36454975291 supplied Gateway 0.4.27 and the matching R5-F1 operator
bundle. Both archive hashes matched their manifests locally and on the production host; the
extracted operator bundle passed `verify-production-baseline-bundle`. The read-only production
monitor passed host, disk, and fresh encrypted off-host backup checks before deployment.

The production release entrypoint committed run `444c3d58-3688-4d65-8a45-d6651918a640`,
switching to the blue slot at `releases/0.4.27-4aca0885c397` and retaining
`releases/0.4.26-1574c4a1ca29` as the rollback point. Independent checks found public
capabilities reporting 0.4.27, `/relay-health` healthy, `/account` and `/app/` returning 200,
the blue container healthy, green inactive, `nginx -t` successful, and no warning-or-higher
blue-unit journal entries in the post-switch window. No database schema or Nginx route changed.

The same PR allocates Connector 0.1.12 and Desktop 0.2.30/build 33 for their separate release
gates. The Gateway publication does not switch the signed managed-component indexes or publish a
signed and notarized Desktop app.

### Managed components 0.4.7 — 2026-09-29

From clean `main` at `ded7d2c2`, Node 22.23.2 on arm64 built Connector **0.1.12** and both managed
release layouts. `npm run build` and the full `npm test` suite passed with local loopback access and
OpenSSL 3. The immutable Hermes Server 0.21.0 archive matched its pinned SHA-256. The existing
`desktop-internal-2026-a` public key verified both live 0.4.6 signed indexes before signing; the
same key independently verified the new schema-v1 and schema-v2 0.4.7 manifests and all archives.

Six root-owned 0.4.7 files were staged behind exact GET/HEAD Nginx routes. `nginx -t` passed, and
each public route returned the expected size. The protected paired publisher then downloaded and
compared every complete public file before switching both indexes. Public readback reports **0.4.7**
for `/desktop/releases/index.json` and `/desktop/components/index.json`; their manifest SHA-256
values are `2f220f16a9e160d2155945de680ad9139d92ed7a1166f05ac312bec28d0b3ff4` and
`4b80296c384fbde5ee205484e83c89e25cdd1ec4cd6287af46d269ae87527ed4`. Tag
`desktop-managed-v0.4.7` was pushed after index readback. The Mac mini upgraded through the Desktop
UI: `Managed/current` points to 0.4.7, its Connector identity reports **0.1.12** from `ded7d2c2`,
both user agents are running, and the UI reports the account Connector online with Hermes reachable.

Desktop **0.2.30/build 33** remains an internal candidate, not a public app release. A configured
ad-hoc DMG passed image and strict signature verification; its mounted `Info.plist` retained every
existing connection setting. After a local trial installation, the UI stayed on account startup,
and a process sample found the startup task blocked inside macOS Keychain `SecItemCopyMatching`.
The prior **0.2.29/build 32** app was restored without changing the 0.4.7 managed components; its
UI returned to healthy account and Connector status. The Keychain block needs investigation before
another local trial. Public app distribution still requires the protected `desktop-release`
environment, Developer ID signing, notarization, stapling, and clean-Mac acceptance.

### Desktop 0.2.30 internal Mac mini installation — 2026-09-29

After the blocked first trial above, the owner approved a second installation using the same
configured ad-hoc DMG and personally allowed its macOS Keychain access prompt. The app image and
strict signature verification passed again; the installed app reports **0.2.30/build 33**. The
prior **0.2.29/build 32** app is preserved as a local rollback copy. No managed component was
replaced during this app installation: `Managed/current` still points to **0.4.7**, with Connector
**0.1.12**.

The new app completed account startup, remained signed in after a quit and relaunch, and reported
the account Connector online. Its diagnostic screen passed the background Agent, Gateway, local
Hermes, and end-to-end connection checks with no action required. This is a local internal app
installation only. The public Desktop app index has not switched; Developer ID signing,
notarization, stapling, and clean-Mac acceptance remain required for public app distribution.

### Gateway 0.4.28 and Web HG-165 publication — 2026-09-30

The owner authorized merge and production publication, then explicitly approved Gateway 0.4.28
and its separate version PR #496. Implementation PR #494 and version PR #496 passed their PR and
main gates. The release source is `80e4985446d87d212b98ce21f09121eefb0b0911`; successful main
Gateway OCI run `36717124692` supplied the paired image and operator bundles. The earlier attempt
using 0.4.27 was refused before switching by `deploy_target_must_be_newer`.

Gateway archive SHA-256 `dca306431d2b140a5d487004c0639f4a9574939dbe4bf8e16241a31017b5a97c`
and operator archive SHA-256 `f9f77658c9a384d2a62e4837a0b9e4dd475036f19614a79438de2d6481ea397f`
matched locally and after transfer; archive image identity and the extracted operator were verified.
Host, disk and encrypted off-host backup checks passed. R5-F1 committed run
`5b448692-05b4-45b5-8591-025a54952de9`, switching from blue to healthy green at
`releases/0.4.28-80e4985446d8`, with `releases/0.4.27-4aca0885c397` retained for rollback.
The stopped blue unit recorded exit status 1 during shutdown; it has no running container.
Independent checks confirmed protected source identity, clean source, readiness, public health,
capabilities version 0.4.28 and `voice-input`, `nginx -t`, and no warning-or-higher green journal
entries in the post-switch window. Existing account flags, database schema and private voice-key
configuration were preserved. An unauthenticated same-origin voice upgrade returned 401.

From a clean isolated worktree at that same release source, `WEB_PUBLISH_VERIFY_PUBLIC=1
scripts/publish-web-app.sh` passed typecheck, 589 tests across 53 files, build, installation and public index
comparison. Web `0.1.0-80e4985446d8` replaced `0.1.0-8828b05be950`; independent full public reads
matched the size and SHA-256 of all 13 packaged files, including the AudioWorklet. `/app/` reports
`microphone=(self)`. Release receipt SHA-256 is
`cba2763f9ad23e0d6ff18d952c7796dd1127932cc0bdf5840562b1fd9e9d3593`.

MissionGo release matching inspected the Hermes GO candidate page, merged PR files and ancestry,
and advanced HG-165, HG-158, HG-133, HG-132 and HG-131 to pending verification. HG-158's already
public Android 0.1.159/code 160 was separately downloaded and checked for size, hash, package,
version, minimum SDK and canonical signing certificate; no Android or Desktop artifact was
published by this batch. The other eight candidates had no related artifact published here.
Real microphone/Doubao recognition, iPhone/PWA touch and keyboard behavior, and the other items'
physical-device acceptance remain unverified; follow their `docs/SMOKE_TEST.md` steps.

### Web HG-171, HG-172 and HG-170 publication — 2026-09-30

Owner-authorized Web release. From an isolated clean worktree at `main
4d81ccc790c7f961e7644f76cedfb1c0ca3d723f` (PR #500, whose range also carries PR #499),
`WEB_PUBLISH_VERIFY_PUBLIC=1 scripts/publish-web-app.sh` passed typecheck, **592 tests across 54
files**, and build. The installer reported
`{"ok":true,"releaseId":"0.1.0-4d81ccc790c7","installed":true,"previous":"0.1.0-80e4985446d8"}`:
Web `0.1.0-4d81ccc790c7` replaced `0.1.0-80e4985446d8`, which stays installed for
`scripts/publish-web-app.sh --rollback`. The release manifest's archive SHA-256 is
`adefdc45eb4be5fbd51e7191bd81309dcc442b93de442067ca63a6be7dcfce6e`. Independent full public reads
matched the size and SHA-256 of all **13** packaged files against the manifest, and the public
`/app/` `index.html` matched the local build byte for byte.

This repo has no `scripts/release-notices.mjs`; matching was done by hand against the released
range `80e4985446d8..4d81ccc790c7`, which translates this repo's `WEB_RELEASE_OK` credential into a
release receipt whose SHA-256 is
`8ffbc4031e08cf4c1148adbe4de6d4cd3752f524cd2e0e75333eefbf74c1d229`. MissionGo advanced **HG-171**,
**HG-172** and **HG-170** to pending verification — HG-170's PR #499 merged after the previous Web
publication and is contained in this bundle. No Android, Desktop or SDK artifact was published by
this batch, so the other Hermes GO candidates were left in development complete. Gateway, Connector,
Desktop and Android code were untouched and nothing was restarted. Real-device acceptance (HG-172's
long-press sheet on iOS and Android, HG-170's icon colours and HG-171's drawer/FAB behaviour)
remains per `docs/SMOKE_TEST.md` items 17 and 18; the Web publication does not imply acceptance.

### Web HG-174 publication — 2026-09-30

Owner-authorized Web release (approved in the session that fixed HG-174). From an isolated clean
worktree at `main f0cf5f8921ea029cad51c4da25850108f67f9957` (PR #504; the range since the previous
Web publication also carries PRs #501, #502 and #503), `WEB_PUBLISH_VERIFY_PUBLIC=1
scripts/publish-web-app.sh` passed typecheck, **610 tests across 56 files**, and build. The installer
reported
`{"ok":true,"releaseId":"0.1.0-f0cf5f8921ea","installed":true,"previous":"0.1.0-4d81ccc790c7"}`:
Web `0.1.0-f0cf5f8921ea` replaced `0.1.0-4d81ccc790c7`, which stays installed for
`scripts/publish-web-app.sh --rollback`. The release manifest's archive SHA-256 is
`242b102268cb00d6871e1a0f6cbfac7f86ba2414a7d85d4c91cb53701adeee8a`. The publisher's own staging
directory is removed on exit, so the manifest was repackaged from the same clean tree at the same
commit: independent public reads then matched the size and SHA-256 of all **13** packaged files,
and the public `/app/` `index.html` matched the local build byte for byte.

This repo has no `scripts/release-notices.mjs`; matching was done by hand against the released range
`4d81ccc790c7..f0cf5f8921ea`, which translates this repo's `WEB_RELEASE_OK` credential into a release
receipt whose SHA-256 is
`010ade82ff675333929b1f867ec4ef39e16f443fbd6dbe42942b11d78f5cad42`. MissionGo advanced **HG-174**
to pending verification. No Android, Desktop or SDK artifact was published by this batch, so the
other Hermes GO candidates were left in development complete. Gateway, Connector, Desktop and Android
code were untouched and nothing was restarted. Real-browser and real-device acceptance remains per
`docs/SMOKE_TEST.md` item 19 — the one-step voice entry cannot be proven by the DOM tests alone — and
the Web publication does not imply acceptance.

### Web HG-173 publication — 2026-10-01

Owner-authorized Web release (approved in the session that fixed HG-173). From an isolated clean
worktree at `main 703546092aac740a2b4c5a30b95cb3164c57bc95` (PR #505; the range since the previous
Web publication also carries PR #507, which only allocated Gateway 0.4.29 and Connector 0.1.13 and
touches no Web file), `WEB_PUBLISH_VERIFY_PUBLIC=1 scripts/publish-web-app.sh` passed typecheck,
**614 tests across 57 files**, and build. The installer reported
`{"ok":true,"releaseId":"0.1.0-703546092aac","installed":true,"previous":"0.1.0-f0cf5f8921ea"}`:
Web `0.1.0-703546092aac` replaced `0.1.0-f0cf5f8921ea`, which stays installed for
`scripts/publish-web-app.sh --rollback`. The release manifest's archive SHA-256 is
`c440f93aa20748132a8cfb2e3969727509f4ddad5a463c1696843fbf06a052f6`. The publisher's own staging
directory is removed on exit, so the manifest was repackaged from the same clean tree at the same
commit: independent public reads then matched the size and SHA-256 of all **13** packaged files,
and the public `/app/` `index.html` matched the local build byte for byte. The live stylesheet
carries the change — the root element rule is now `overscroll-behavior: none; height: 100%;
overflow: hidden`, and `.page-scroll` and `.login-scroll` declare `overscroll-behavior: contain`.

This repo has no `scripts/release-notices.mjs`; matching was done by hand against the released range
`f0cf5f8921ea..703546092aac`, which translates this repo's `WEB_RELEASE_OK` credential into a release
receipt whose SHA-256 is
`b61773850449b0960706bd1d8462790759fbb66aaf5c95aebd355fe9e90e1f6c`. MissionGo advanced **HG-173**
to pending verification. No Android, Desktop or SDK artifact was published by this batch, so the
other Hermes GO candidates (HG-163, HG-156, HG-162, HG-161, HG-121, HG-155, HG-148, HG-134) were
left in development complete. Gateway, Connector, Desktop and Android code were untouched and
nothing was restarted. Real-device acceptance remains per `docs/SMOKE_TEST.md` item 20 — the pull
gesture cannot be proven by the DOM tests or by a desktop engine — and the Web publication does not
imply acceptance.


### HG-166 publication — Gateway 0.4.29 and Connector 0.1.13, 2026-10-01

The owner explicitly authorized publishing HG-166 (editable default model and session model
selection). Implementation PR #503 merged as `ce5045110a6436edfc32a8db9e62cef24272d524`;
version PR #507 merged as `703546092aac740a2b4c5a30b95cb3164c57bc95`. Main CI
`36743108050`, Gateway OCI `36743107942`, and SAST `36743108065` all succeeded.
The isolated Mac mini build at that release source passed `npm ci --ignore-scripts`,
`npm run build`, and `npm test`, including the complete script suite (402 passed, one skipped).

Connector 0.1.13 was packaged on arm64 with Node 22.23.2 from clean current main
`d9c9713eb325c405aa58d305f20d0b6b6624f9e6` (the only change after 70354609 was the HG-173
publication record). Both archive build identities name that source. Canonical signing key
`desktop-internal-2026-a` matched the installed Desktop's trusted public key and previous public
manifests. The existing Hermes Server 0.21.0 archive remained byte-identical, SHA-256
`06513b2a2d137d70541d2a7b190ea305365a421f8f90d6e21ebb9e814852dc1e`.
Both signature verifiers passed locally, and the protected publisher compared every public
manifest/archive with its local bytes before switching the two stable indexes and pushing
`desktop-managed-v0.4.8`. Release manifest SHA-256 is
`eeeaa2305092ded29b6482a39a4ec6b62909afb38c9c36d78d2716830615840c`; component manifest SHA-256 is
`5fe7a8fe359539c4e70a84dc6cc93b42a372331f95cc035d446c40e0a8411b82`.
Six exact GET/HEAD Nginx locations were added; prior indexes and immutable artifacts remain available.
The first SFTP index upload failed before switching; the publisher restored the previous indexes.
The successful retry used SCP's legacy transport through the same authenticated SSH account and
unchanged publisher checks. No replacement signing key or hosted-runner secret was provisioned.

The headless upgrade helper could not access the Mac mini login Keychain (`-25308`), including
after the owner reported unlocking it; no credential was exported or service switched by that helper.
The owner then updated through Desktop's signed managed prepare/confirm/commit flow. Independent
reads confirmed `Managed/current -> releases/0.4.8`, `account_active`, bundled layout,
Connector package version 0.1.13, both managed LaunchAgents running, and unchanged binding generation 7.
Only this target Mac's installation is verified; publication does not update every user device.

Gateway and operator bundles came from the same successful OCI run. Archive SHA-256 values were
`ad9342b3cea16fb62b474b23371ded1bc73ff8f269088fae8ecb18216f8f2a7d` and
`bffe84aadaf3b15fd34bc4c3e37c8f9796af3bcf7fb3275ab751a63c23e76b31`, verified before and
after transfer and by the extracted operator at `/opt/hermes-go-ops/hg166-703546092aac`.
Host, disk, and fresh encrypted off-host backup checks passed before and after deployment.
R5-F1 run `139211ba-574f-4f7f-ad82-124837af4488` committed blue as
`releases/0.4.29-703546092aac`, retaining green `0.4.28-80e4985446d8` for rollback.
Authenticated loopback identity independently reported 0.4.29, clean source 70354609, and 342
artifact files; readiness and database/migration checks passed. Public health and capabilities
passed, including `default-model-write` and `session-model-config`. The target Mac's generation-7
account control connection reconnected; the snapshot counted three account-mode connections.
The internal snapshot stayed publicly inaccessible (404), and the actual model-write device route
rejected an unauthenticated POST (401). `nginx -t` passed; the production site file stayed
byte-identical, SHA-256 `8d56d0d406e3b43d87445143fbc108fec9c2fba455bc1deadd718a5c8f3f6e0f`.
No warning-or-higher blue journal entries were observed in the post-switch window.

Web was already published by the HG-173 release as `0.1.0-703546092aac`, which includes #503.
An independent build/package of identical Web source reproduced archive SHA-256
`c440f93aa20748132a8cfb2e3969727509f4ddad5a463c1696843fbf06a052f6`, and complete public reads
matched all 13 files' sizes and SHA-256 values before and after the Gateway switch. Web was not
republished merely to change its source label.

Publication evidence SHA-256: `750104d243c171b575a54da30df15cf892f1f2d5c7252e84781204f19876bd91`. The Hermes GO candidate page was read to its end:
HG-163, HG-156, HG-162, HG-161, HG-121, HG-155, HG-148 require Android App; HG-134 requires
macOS App. Their merged PR file lists were checked. Neither artifact was published in this batch,
so no candidate was advanced. HG-166 itself remains `in_progress`: the MCP's required-artifact
labels cannot represent the separate Gateway runtime and Connector component. Skill 5.16.0
forbids omitting or mislabelling them; the existing MissionGo issue AND-276 tracks that limitation.
The publication evidence is written to HG-166's timeline. Real default-model persistence,
session confirmation/deferred behavior, and mobile/browser visual acceptance remain the HG-166
steps in `docs/SMOKE_TEST.md`; release checks do not establish acceptance.

### Web HG-179, HG-178, HG-180 and HG-177 publication — 2026-10-01

Owner-authorized Web release (approved in the session that fixed HG-179). From an isolated clean
worktree at `main 277ab67525f8be6c8140a3a2084fa021d07c3d5b` (the merge of PR #513; the range since
the previous Web publication `703546092aac` also carries PRs #510, #511, #512 and the doc-only
#508/#509, plus #514, which matched no development-complete candidate), `WEB_PUBLISH_VERIFY_PUBLIC=1
scripts/publish-web-app.sh` passed typecheck, **656 tests across 63 files**, and build. The installer
reported
`{"ok":true,"releaseId":"0.1.0-277ab67525f8","installed":true,"previous":"0.1.0-703546092aac"}`:
Web `0.1.0-277ab67525f8` replaced `0.1.0-703546092aac`, which stays installed for
`scripts/publish-web-app.sh --rollback`. The release manifest's archive SHA-256 is
`21e46f9a90e2f221974aba8221887ffd5b14f35fdbf31ffbf1637850623a689b`. The publisher's own staging
directory is removed on exit, so the manifest was repackaged from the same clean tree at the same
commit: independent public reads then matched the size and SHA-256 of all **13** packaged files, and
the public `/app/` `index.html` matched the local build byte for byte. The live stylesheet carries the
change — `.jump-latest` now declares `bottom:calc(100% + .5rem)`.

This repo has no `scripts/release-notices.mjs`; matching was done by hand against the released range
`703546092aac..277ab67525f8`, which translates this repo's `WEB_RELEASE_OK` credential into a release
receipt whose SHA-256 is
`22f1c393ca158c0f87e42db9e8165e3efde79648c54e656ff40ff5614efa08fa`. MissionGo advanced **HG-179**,
**HG-178**, **HG-180** and **HG-177** to pending verification. No Android, Desktop or SDK artifact was
published by this batch, so the other Hermes GO candidates (HG-163, HG-156, HG-162, HG-161, HG-121,
HG-155, HG-148, HG-134) were left in development complete. Gateway, Connector, Desktop and Android
code were untouched and nothing was restarted. Real-device acceptance remains per
`docs/SMOKE_TEST.md` — HG-179's two-row-composer overlap, HG-178's keyboard-up model chip on Android
Chrome / iOS Safari, HG-180's system-back-with-keyboard on the HONOR device, and HG-177's
drawer-overlay layer — and the Web publication does not imply acceptance.

### Web HG-186, HG-185, HG-183, HG-184, HG-180 and HG-182 publication — 2026-10-01

Owner-authorized Web release (approved in the session that fixed HG-183/HG-184). From an isolated
clean worktree at `main 19b0c4218528be4a312c6118fbbec6ffb82bdbe2` (the merge of PR #522; the range
since the previous Web publication `277ab67525f8` also carries PRs #516, #517, #519, #520 and #521,
plus the doc-only HG-179 record #515), `WEB_PUBLISH_VERIFY_PUBLIC=1 scripts/publish-web-app.sh`
passed typecheck, **677 tests across 68 files**, and build. The installer reported
`{"ok":true,"releaseId":"0.1.0-19b0c4218528","installed":true,"previous":"0.1.0-277ab67525f8"}`:
Web `0.1.0-19b0c4218528` replaced `0.1.0-277ab67525f8`, which stays installed for
`scripts/publish-web-app.sh --rollback`. The release manifest's archive SHA-256 is
`dea06793251017dbc82f5c41273ca7cec39d1bd444a2eebaa203915125f9aa86`. The publisher's own staging
directory is removed on exit, so the manifest was repackaged from the same clean tree at the same
commit: independent public reads then matched the size and SHA-256 of all **13** packaged files, and
the public `/app/` `index.html` matched the local build byte for byte. The live stylesheet carries
HG-185's change — `.composer-wrap` no longer declares a bottom padding.

This repo has no `scripts/release-notices.mjs`; matching was done by hand against the released range
`277ab67525f8..19b0c4218528`, which translates this repo's `WEB_RELEASE_OK` credential into a release
receipt (kind `hermes-go-web-release-receipt-v1`, SHA-256 over its canonical JSON) whose digest is
`d661c0ba1a29000227daa2534c7b0ce30ae36d336bdee70bb0efc306c509af95`. MissionGo advanced **HG-186**,
**HG-185**, **HG-183**, **HG-184**, **HG-180** and **HG-182** to pending verification. **HG-181**
(PR #517) stays in development complete: its registered artifacts are `gateway` and `web`, this batch
published only `web`, and the MissionGo tool accepts no `gateway` artifact, so it must not be omitted
or substituted. The Android/macOS candidates (HG-163, HG-156, HG-162, HG-161, HG-121, HG-155, HG-148,
HG-134) were untouched. Gateway, Connector, Desktop and Android code were not rebuilt or restarted by
this publish. Real-device acceptance remains per `docs/SMOKE_TEST.md` and each item's own thread —
HG-186's toast close, HG-185's iOS composer position, HG-183's account avatar/name in the new-session
state, HG-184's model-only card row, HG-180's two-step back on HONOR, and HG-182's default-project
subtitle — and the Web publication does not imply acceptance.

### HG-181 publication — Gateway 0.4.30 (schema 16 → 17) and Web, 2026-10-01

Owner-authorized schema-changing release (approved in the session that implemented HG-181).
Implementation PR #517 merged as `63096399` (Web account card moved above the remote-node card, a new
`/app/account` page, and the Web-only account-profile routes backed by migration 017); version PR #518
merged as `cfa90d2e4d0a5bb3817e1502d768106c3a05db37`. Main CI `36803555742`, Gateway OCI `36803555764`
and SAST `36803555733` succeeded; the Gateway and schema-11 operator bundles came from OCI run
`36803555764`.

Artifacts: Gateway `Hermes-Gateway-0.4.30-cfa90d2e4d0a-linux-amd64.tar` (SHA-256
`f4facd635f06b83119b6061bffdb92d95effe00600512bda535edb9f33882acb`, containerd image
`sha256:5d8cfe28b1d131da4b2112c0dad364370d16ea754f722075cf3aff204ed92e96`) and operator
`Hermes-R5D-Ops-cfa90d2e4d0a.tar.gz` (SHA-256
`057fae5dab105b23e9332fc8bc6a92210149840885751c9d6d4e179fe02148b1`), verified locally, after transfer
on the HK host, and from the extracted operator at `/opt/hermes-go-ops/cfa90d2e4d0a`.

Backup gate: the active status was stale (2026-09-29), so a fresh HK capture
`20261001T023213538Z-064bda3ec186` (schema 16) was exported, restore-smoked and activated off-host at
02:32Z — the Mac's Docker had been off since 2026-09-29 and was started for this run.

R5-F8 run `acb62ec2-f460-487b-bd3b-fcaec3716854` committed: `activeSlot green`, `previousSlot blue`,
`serverVersion 0.4.30`, source `cfa90d2e4d0a`, database schema 16 → 17, rollback point
`releases/0.4.29-703546092aac`. After the switch `current` → `releases/0.4.30-cfa90d2e4d0a`, `previous`
→ `releases/0.4.29-703546092aac`; the green unit is active and blue inactive; loopback readiness
reports `{"status":"ready",...}` with `migrations: ok`; public `/v2/capabilities` reports 0.4.30 with
`webDeviceAccess` and the unchanged feature list; `/app/` answers 200.

Web was already published as `0.1.0-19b0c4218528` by the HG-183..HG-186 batch (released range
`277ab67525f8..19b0c4218528`, which carries PR #517), so HG-181's Web half was live before this
Gateway switch; it was not republished merely to change its source label. The live stylesheet carries
the HG-181 account card (`drawer-account`, `account-page`).

**Edge forwarding gap and fix.** The two new Web routes are new paths, and
`/etc/hermes-go/account/identity-web-routes.conf` — written by the R5-F5-A identity-web rollout, which
had already committed and never regenerates — only exact-matches `/v2/web/account`. Public
`/v2/web/account/profile` and `/v2/web/account/avatar` therefore fell through to `location /` and
answered 404/405, while the same routes on the Gateway loopback answered 401/403. A prefix location
`location ^~ /v2/web/account/ { … }` (proxy to `hermes_go_gateway_production`, `client_max_body_size
5m`) was appended to that file (backup `.pre-hg181`) under the deployment lock; `nginx -t` passed and
nginx was reloaded. Public checks now answer 401 (bare `GET /v2/web/account/avatar`) and 403
(`PATCH /v2/web/account/profile`, `PUT /v2/web/account/avatar` without CSRF) — the Gateway's shapes,
not 404. **Follow-up:** `ops/lib/production-identity-web-rollout.mjs` must list these routes so a
future fresh rollout keeps them.

Backup pins moved to schema 17: the HK capture-schedule configuration
(`/etc/hermes-go/recovery/postgresql-capture-schedule.json`), the HK production monitor's
`backup.expectedDatabaseSchemaVersion` (`/etc/hermes-remote/production-monitor.json`), and the Mac
off-host configuration (schema 17, `targetArtifactManifest` → the 0.4.30 manifest, its LaunchAgent →
the new operator, and `docker load` of the 0.4.30 image). A fresh capture
`20261001T023821758Z-efd5a527affc` (schema 17) was exported, restore-smoked and activated at 02:38Z,
and the production monitor passed (rc=0, `ExecMainStatus=0`). Each pin kept a `.pre-schema17` copy.

HG-181's registered artifacts are `web` and `gateway`; both are now published. Real-browser
acceptance of the account card, rename and avatar upload remains per `docs/SMOKE_TEST.md`; the
release does not imply acceptance.

## HG-191 · Optional browser Web Push rollout

The implementation alone does not authorize enabling production push. The owner-authorized
publication is recorded below. Keep current R5-F7/F9 route includes byte-identical. For a new
deployment, use the schema-release gate for
17 → 18 (verified fresh backup, disposable restore, one migration step, candidate readiness)
and release the Gateway before Web. Provision stable protected VAPID files and the complete
optional environment suffix described in `docs/ENVIRONMENT.md`; never enable before provisioning.

The new endpoint also needs an edge route: under the production deployment lock, install
`deploy/nginx-web-push.conf.template` as a separate protected account `web-push-routes.conf`
include in the existing production server. It uses the existing managed Gateway upstream and
forwards only `/v2/web/push-subscription`, with an 8k body cap and bounded timeouts. Run `nginx -t`
before an explicitly authorized reload; preserve every existing route, service and port. This
separate include is intentional: adding the route to historical R5-F7/F9 renderers would invalidate
their byte-exact admission checks for already deployed environments.

Before inviting device verification, probe both loopback and public endpoint with the flag on:
unauthenticated GET returns structured 401; cross-Origin/invalid CSRF PUT/DELETE return structured
403; authenticated Web GET returns only public key/channel; Android credentials cannot register.
Verify legitimate subscribe/unsubscribe and queued-old-account cases on a HTTPS installed iPhone
PWA using `docs/SMOKE_TEST.md`. No shell/API cache may contain endpoints, keys or conversation data.
For disabling, turn off `ACCOUNT_WEB_PUSH_ENABLED` via the candidate/switch gate; preserve the
schema-18 database and roll forward. Removing the optional edge include needs `nginx -t` and
explicit reload authorization. Never roll a schema-18 database back by deleting its schema marker.

### HG-188/190/191 publication — Android 0.1.162, Gateway 0.4.31, Web 0.1.1

The owner requested publication in dispatch `b33b8aa9-fea7-4125-b604-f786a7e7daf0` after approving
the implementation and merge. Implementation PR #531 merged as
`1f017f5cbdc530070c339e3e91c2a7f11c4c4ca1`; release PR #532 merged as
`74f4297128de5778c8cf88241a74bc2cca2be97a`. Both passed the repository merge gate, including
the resulting main checks. All three artifacts below use that exact release source.

Android `0.1.162` / code `163` was published through the official release train and
`android-release.yml` run [36868341554](https://github.com/guoshengliang-coder/hermes-remote/actions/runs/36868341554).
Its package gate printed `APK_RELEASE_OK` and the versioned distribution artifact path.
The complete public [Hermes-Remote-0.1.162-debug.apk](https://mrlgs.net/releases/Hermes-Remote-0.1.162-debug.apk)
was downloaded independently: 33,160,716 bytes, SHA-256
`7b5074280a3eb8b3f5dc8772b8f64484b6737baf7768d7316aaef12f2fe491bd`, matching the gate and
public index. `apksigner verify` passed with canonical certificate SHA-256
`06c18dfc4a852330654c2da040a578bccab13b71dde4ac962bb9bc2271dd32c5`; `aapt` confirmed
`com.hermes.remote`, version/code and minSdk 26. The unversioned release URL returned 404.

Gateway and schema-11 operator bundles came from OCI run
[36867480077](https://github.com/guoshengliang-coder/hermes-remote/actions/runs/36867480077).
Gateway archive SHA-256 is
`134d8c1360d7a8553f426c1726a1424731d1ea3d5ceb52d4dc0a4aded563d111`; operator archive SHA-256 is
`a8d08cb0cd6ed5c6fd1f38f71d5745793e0edfcabd1b04f2905be5c37fec0d85`. Both were checked locally
and on HK; the operator was installed at `/opt/hermes-go-ops/74f4297128de` and verified there.
Fresh schema-17 encrypted generation `20261001T125834805Z-f95fe1fb8559` was restored off-host
and activated before admission. R5-F8 run `cc2a4762-83a6-4947-9086-4d2275f45e14` committed
schema **17 → 18**, Gateway **0.4.30 → 0.4.31**, green → blue. `current` points to
`releases/0.4.31-74f4297128de`; blue is active and green inactive. Loopback readiness reports
all checks green; protected `/internal/version` reports the exact source, clean build and schema 18;
public `/v2/capabilities` reports 0.4.31. Schema rollback to 17 is not supported: fix forward.

Stable P-256 VAPID files were provisioned in the protected secrets directory, and the complete
optional suffix was validated before candidate creation. The new separate `web-push-routes.conf`
include matches the repository template; `nginx -t` and reload passed. Existing FCM remains enabled
and independent. Public and loopback GET without a session return 401 `HR-AUTH-003`; cross-Origin
and invalid-CSRF PUT/DELETE return 403 `HR-AUTH-012`. No subscription endpoints or key values are
recorded here. Authenticated subscription and physical-device delivery still require acceptance.

All three backup pins were advanced to schema 18, keeping `.pre-schema18` copies. The Mac
off-host target and LaunchAgent now use the matching 0.4.31 image and operator. Fresh generation
`20261001T133524047Z-228f55f7974d` passed the real disposable restore and activation; the later
scheduled generation `20261001T191517026Z-adfb2053396d` also passed. Its encrypted archive has
2,199,506 bytes and matching on-host/off-host SHA-256
`5c4ac450015cb5acaf0cc28fa25b477ee06cddbb3e7c98e3da270e8317135057`. The production monitor
completed with `Result=success`, `ExecMainStatus=0`. Nginx and DERP remain active; Xray remains inactive.

Web publisher installed `0.1.1-74f4297128de`, replacing `0.1.0-19b0c4218528`, after typecheck,
733 tests and build passed. **Execution deviation:** the Web publisher overlapped the Gateway
switch instead of waiting for it; its first public check returned 502 after installation. After
R5-F8 committed, all **14 packaged files** were downloaded in full and their sizes and SHA-256
matched, then checked again before handoff. The reproducible archive SHA-256 is
`2cb5e75716752162ebd94fc7778a656515b912a966679044f252cfc7cbec4f1b`. Future coupled releases
must wait for Gateway commit before starting the Web publisher. No duplicate switch was used
to hide the failed first check.

Equivalent publication evidence is stored outside the worktree as a canonical
`hermes-go-batch-release-receipt-v1`, digest
`a1ac68e9388e3be8c9e2ab63bf3d13815a85b20cf88c580b22fdcec0e08a7c18`.
The full release-candidate list was checked. HG-189 was already handed to pending verification by
another session; it was not backfilled again. HG-134 has no macOS publication in this batch.
HG-148 remains development-complete: its registration names PR #462 / Android only, while the
independently inspected follow-up PR #465 affects Android and Gateway; manual association correction
is required. Both PRs are ancestors of the verified release source.

HG-188/190/191 have publication comments but remain in progress because Hermes GO's declared
MissionGo artifacts omit `androidApp`. The full PR requires Android, Web and Gateway; none was
omitted or substituted to bypass the registration rule. Product settings must be corrected before
development-complete / pending-verification handover. This does not undo the actual publication.
Physical Android vibration, real-browser interaction and installed-iPhone-PWA background push
remain unverified; see `docs/ANDROID_SMOKE.md` and `docs/SMOKE_TEST.md`. Automated tests, emulator
screenshots and public artifact checks are not device acceptance.

### HG-196 Android publication — 2026-10-08, Web dependency pending

The owner authorized merging and publishing the voice-composer fix in dispatch
`ca6f33d7-cd8b-4fc3-acc3-63dbca6a518f`. Implementation PR #542 merged as
`d05db5bf3b4de058fb222b43d2d6de4dc7d2c281` through the merge gate with green main checks.
Android and Web now send the existing draft, final speech and all staged attachments together.

The first Android allocation, **0.1.166 / code 167** (version PR #543), passed the full package
gate in release run [37750921336](https://github.com/guoshengliang-coder/hermes-remote/actions/runs/37750921336).
Its publisher refused before upload because concurrent Web PR #544 advanced `origin/main` from
the release source `c226d5e1` to `0f94ff66`. The public index remained at 0.1.165; 0.1.166 was
never distributed. Its tag and notes remain as history, and both notes are carried by 0.1.167.
The source guard was preserved and no alternate publishing path was used. The preparation monitor
also encountered a GitHub API TLS timeout; both main workflows for #543 were independently confirmed
successful before its publish attempt.

Version PR #545 allocated **0.1.167 / code 168** from the new green main and merged as
`de6316e90234fc0c963f96d03dfee0dd563cfd1d` (`MERGED_GREEN`). Preparation ran 2,413 Android unit
tests and lint successfully. The official release train and
[android-release run 37753992094](https://github.com/guoshengliang-coder/hermes-remote/actions/runs/37753992094)
passed the complete package gate, including feedback configuration and canonical signing, then
uploaded and verified the public artifact. The exact distribution artifact was
`android/app/build/outputs/apk/distribution/debug/Hermes-Remote-0.1.167-debug.apk`.

The complete public [APK](https://mrlgs.net/releases/Hermes-Remote-0.1.167-debug.apk) was independently
downloaded: **33,290,860 bytes**, SHA-256
`8d14140a12c4fbf97fb84cb7078c87e57e222b52fa285b0c135f7c61c33db59b`, matching CI's package gate and
the public index. `apksigner verify` passed with canonical certificate SHA-256
`06c18dfc4a852330654c2da040a578bccab13b71dde4ac962bb9bc2271dd32c5`; `aapt` confirmed
`com.hermes.remote`, version 0.1.167/code 168 and minSdk 26. Both old `app-debug.apk` URLs returned 404.

**Web was not published.** Its current link remains `releases/0.1.1-74f4297128de`; the public shell
is unchanged. The latest main Web package also contains the previously merged HG-192 chart feature,
which needs the Gateway chart CSP/header change documented in `docs/INTEGRATION.md`. Public capabilities
still report Gateway 0.4.31, and `/app/` still has `default-src 'none'` without `frame-src 'self'`.
The owner was asked to authorize that additional Gateway dependency update or defer Web; no answer
was received during this Android publication. Gateway, Connector and Desktop were not deployed.

Equivalent publication evidence is stored outside the worktree as a canonical
`hermes-go-batch-release-receipt-v1`, digest
`6840bc57b29daade52e2c88c97347f3001f4ef2021a14d51ddd9360b5a935b55`.
The complete release-candidate metadata list had HG-194 (Web not published), HG-134 (macOS App not
published) and HG-148 (the historical #462/Android-only registration omits the independently checked
later #465 Android/Gateway repair). None was automatically transitioned. HG-196 remains in progress:
Hermes GO still declares only `web`, `gateway` and `connector`, so Android cannot be omitted or
substituted at development handover; Web also remains unpublished. Product mapping correction and
the Web dependency release are outstanding. Physical-device/live speech and real-browser acceptance
remain unverified; use the HG-196 steps in `docs/ANDROID_SMOKE.md` and `docs/SMOKE_TEST.md`.

### Gateway 0.4.32 and HG-194 Web publication — 2026-10-08 (authorized)

In dispatch `25f8aada-7d6b-4861-807f-d86af169c631`, the owner explicitly authorized
upgrading Gateway to **0.4.32**, then publishing Web. Version PR
[#547](https://github.com/guoshengliang-coder/hermes-remote/pull/547) merged as
`30538deb25872414b741e0014aae3d4fda40bcfa` through the merge gate with green PR/main checks.
The paired Gateway/operator bundles came from successful main `Gateway OCI` run
[37756437859](https://github.com/guoshengliang-coder/hermes-remote/actions/runs/37756437859).
The downloaded ZIP passed its full size/CRC check; both archives passed local and HK hash
verification, and the extracted operator was verified at `/opt/hermes-go-ops/30538deb2587`.
Gateway archive SHA-256 is
`b53ec46ba8693b71d47cbb28f9e754f7dba428a2e47d49e1119d799938265809`;
operator archive SHA-256 is
`2aa7f89f43f56f0d92a575fa1decc1661b23fa10a4a75a6f57c88a717522dcbb`.

The new root-only configuration cloned `production-release-b33-031.json`, changing only
operator identity and target manifest. Official `production-release.mjs --operation deploy`
committed run **9a77413b-9c81-45c9-8ed5-8fe9658d61ba**, blue → green, with candidate verification,
private/public smoke and observation gates. `current` → `releases/0.4.32-30538deb2587`;
`previous` → `releases/0.4.31-74f4297128de`. No schema migration was needed: schema **18**,
protocols and minimum clients remain unchanged. Independent protected runtime identity checks
matched version/source, `sourceDirty=false`, readiness/database/migrations/PostgreSQL all passed,
and Docker was healthy with zero restarts. Nginx site SHA-256 remained byte-identical:
`1ad309cdd626113a03eb5bbc715bf905801bfa49432832f801ffc9886c72c318`.
The retained 0.4.31 bundle is the same-schema Gateway rollback target.

After confirming public `/app/` now carried `frame-src 'self'`, the standard Web publisher ran
with `WEB_PUBLISH_VERIFY_PUBLIC=1` from a clean isolated worktree at that exact `origin/main`.
Typecheck, **82 files / 805 tests**, and build passed. It installed **0.1.1-30538deb2587**,
replacing `0.1.1-74f4297128de`; Web's package version remains 0.1.1. All **18** manifest files
were fully downloaded from public `/app/` and matched their sizes and SHA-256 values.
The reproducible Web archive SHA-256 is
`f43d13856dd019110cd2004d2e6f737230c71d6ad4d65c196c37d9d5ce00e39b`.
All four chart files returned `no-cache` and CORP `cross-origin`; `chart.html` had
`sandbox allow-scripts`, `frame-ancestors 'self'` and `SAMEORIGIN`. Public capabilities reported
Gateway 0.4.32 with Web device access; `/relay-health` returned `ok=true` (zero legacy Connectors,
as before). Final protected checks confirmed both release pointers and Gateway health after Web
publication. The earlier Web dependency block recorded above is therefore resolved for this
release, including the already-merged chart and voice-attachment Web code.

Equivalent publication evidence outside the worktree uses canonical
`hermes-go-batch-release-receipt-v1`, digest
`cbc5d5331ab29e2e26ac4193e323d8c3e8671cc6897c3e025c65c910d4a40ef3`.
The complete candidate list contained HG-194, HG-148 and HG-134. HG-194's
[#544](https://github.com/guoshengliang-coder/hermes-remote/pull/544) merge is an ancestor of the
verified Web source; its full file set and handover require only Web. After reading the complete
item/timeline/image and writing release comment `b2e69280-fd16-44d7-82d6-b6c969a78db4`, HG-194
was moved to **pending verification**. HG-148/HG-134 require Android/macOS artifacts respectively,
which this release did not publish; their states were unchanged. HG-196's product-mapping issue
from the earlier record remains outside this handover.

Local Gateway build/component tests and the real loopback network test passed. Two existing
legacy recovery CMS decrypt cases failed under macOS LibreSSL; the official Linux CI full gate
passed. Real-browser visual interaction, physical notification permission/background delivery
and actual vibration remain unverified; use the HG-194 steps in `docs/SMOKE_TEST.md`. Publication
and pending-verification handover do not constitute device acceptance. No APK, Connector or
Desktop release was performed in this operation.


### HG-197 Android first iteration — 2026-10-09

The owner requested “合并和发布” for the implemented Android iteration. Implementation
[PR #549](https://github.com/guoshengliang-coder/hermes-remote/pull/549) merged as
`798e0f8731aea4f1d38522f9340603dc598561b3`. Its first lint check caught a non-observed
profile StateFlow read; the corrected head passed the merge gate and green main checks.
Version [PR #550](https://github.com/guoshengliang-coder/hermes-remote/pull/550) allocated
**0.1.168 / code 169**, then merged as `6ab25329880af96b68f44ea61da393228f8cf502`
with green PR/main checks. Credential-free preparation ran Android unit tests and lint.
The standard release train pushed `android-v0.1.168` at that exact source; official
[Android release run 37896606906](https://github.com/guoshengliang-coder/hermes-remote/actions/runs/37896606906)
passed the complete package gate, feedback configuration, signing, publication and public checks.

The full public [Hermes-Remote-0.1.168-debug.apk](https://mrlgs.net/releases/Hermes-Remote-0.1.168-debug.apk)
was independently downloaded: **33,372,835 bytes**, SHA-256
`6efe98e239321baa2865b67925d5e6a99a7b56f954e1cc09178caecffe49e159`, matching CI and
public index latest code 169. `aapt` verified `com.hermes.remote`, version/code and measured
minSdk 26. `apksigner verify` passed with canonical certificate SHA-256
`06c18dfc4a852330654c2da040a578bccab13b71dde4ac962bb9bc2271dd32c5`.
The package-gate artifact was exactly
`android/app/build/outputs/apk/distribution/debug/Hermes-Remote-0.1.168-debug.apk`.
APK HEAD and release health GET/HEAD returned 200; both unversioned APK URLs, an unregistered
filename and an encoded traversal path returned 404. The public entry's source and release notes
matched the tagged source. Independent verification evidence outside the worktree has digest
`7489c9bc1e8fc2e264f235929a07b244020eea9d3a4de8fe3bdbdc3f5040cbb5`.

Pre-release local validation passed 2,437 Android unit tests, lint and debug assembly, plus all
nine workspace interaction/restoration checks in Roborazzi verify mode. Sixteen additional
old global screenshot differences also reproduced on unmodified main; those baselines were
not rewritten. L3 Pixel_API_37 (API 37), using a local development build and mock service,
verified wide/narrow transitions, divider dragging, draft continuity and exact long-history
return coordinates. L2 had no physical device; real fold posture, OEM keyboards, system
split screen and TalkBack remain unverified in `docs/ANDROID_SMOKE.md`.

Only Android was published. Web's target frontend remains unresolved in HG-197; Gateway,
Connector and Desktop were not deployed by this operation. HG-197 remains in progress.
The complete MissionGo release-candidate metadata page contained HG-148 (`androidApp`) and
HG-134 (`macosApp`); their PRs were independently checked as merged. No macOS artifact was
published. Android handover remains blocked because Hermes GO currently declares only
`web`, `gateway` and `connector`; `androidApp` was neither omitted nor substituted to bypass
that mapping. No candidate status was advanced. Publication does not constitute acceptance.

### HG-197 unfolded-phone width correction — 2026-10-09

The user reported HONOR Magic V5 remaining single-column in Android 0.1.168 with Automatic
selected. The implementation had treated the provisional 840dp tablet threshold as mandatory,
even when the existing 240dp list, 360dp chat and 24dp divider would fit. The correction derives
the threshold from those pane minimums (624dp at standard text size), retaining larger-font
and narrow-window protection. Magic V5's actual window dp and hinge reporting were not measured.

Fix [PR #552](https://github.com/guoshengliang-coder/hermes-remote/pull/552) merged as
`a22aa0cc75bd7b4b18ed99d09d21afe1927321d1`; version
[PR #553](https://github.com/guoshengliang-coder/hermes-remote/pull/553) merged as
`baf7307d2de188a0184224e0257a947aa7fd95c1`. Both passed the PR/main merge gates.
The standard release train prepared **0.1.169 / code 170** without release credentials, then
pushed `android-v0.1.169` at that exact source under the existing merge/publication authorization.
Official [Android release run 37903156351](https://github.com/guoshengliang-coder/hermes-remote/actions/runs/37903156351)
passed the complete APK package gate (including feedback configuration), signing, upload and
public verification.

The complete public [Hermes-Remote-0.1.169-debug.apk](https://mrlgs.net/releases/Hermes-Remote-0.1.169-debug.apk)
was independently downloaded: **33,372,835 bytes**, SHA-256
`0cdf413bcc95a06dc9a61268cd2d2f9d808d0988935561569b43e510b5d6c744`, matching the official
gate and public index latest code 170. `aapt` verified `com.hermes.remote`, version/code and
measured minSdk 26; `apksigner verify` passed with canonical certificate SHA-256
`06c18dfc4a852330654c2da040a578bccab13b71dde4ac962bb9bc2271dd32c5`.
The gate artifact is `android/app/build/outputs/apk/distribution/debug/Hermes-Remote-0.1.169-debug.apk`.
Public source and release notes match the tag; APK HEAD and release health GET/HEAD returned 200,
and both unversioned APK URLs, an unregistered filename and encoded traversal returned 404.
The independent verification receipt digest is
`fb449928552c488262c63d77c195b03c5251e3ddaec4a06247568a0d7364d081`.

L1: full Android unit tests/lint/build passed; release preparation passed **2,441 tests**, zero
failures/errors/skips. All 20 workspace tests and five workspace Roborazzi snapshots passed
verify, including new 700dp light and app-dark/system-light images. The old code failed two
budget tests and the new Compose fold-cycle test. L3 Pixel_API_37 (API 37), using a local
development build and mock, displayed list/chat at 700dp, collapsed the list at 400dp and
restored it at 700dp with the unsent draft retained. No test message was sent. Test services
were stopped and the emulator size, density and original local Relay were restored.
L2 unavailable: no physical device attached. Magic V5's real folding, hinge behavior, OEM
keyboard and system split-screen remain to be verified using `docs/ANDROID_SMOKE.md`.

Only Android was published. HG-197 remains in progress; Web is still unresolved/unimplemented.
The complete MissionGo candidate metadata remained one page, HG-148 (`androidApp`) and HG-134
(`macosApp`). Android is still absent from the product's declared `web/gateway/connector`
artifacts and no macOS package was published, so no candidate status was advanced. Publication
does not establish installation on the user's phone or device acceptance.

### HG-197 Hermes GO Web adaptive workspace publication — 2026-10-09

The owner confirmed `https://mrlgs.net/app/` as the Web target in this session, superseding
the item's earlier upstream dashboard/TUI scope. Implementation
[#555](https://github.com/guoshengliang-coder/hermes-remote/pull/555) merged as
`96c3413305793346dbee8c7ca725d4aac0dc23ff`; all PR and resulting-main checks passed through
`merge-when-green.mjs`. This publishes the existing `web/` client, independently of the
already-published Android 0.1.169; no Gateway, Connector, Desktop or upstream restart occurred.

From a fresh, clean isolated worktree at that exact `origin/main`,
`WEB_PUBLISH_VERIFY_PUBLIC=1 scripts/publish-web-app.sh` passed typecheck, **86 files / 823
tests**, and build. The atomic switch installed **0.1.1-96c341330579**, replacing
`0.1.1-30538deb2587`, retained as the rollback target. The package version remains 0.1.1;
the source commit identifies this Web release. The public shell matched the build and its
`no-store`/self-only script/frame CSP; all **18** manifest files were downloaded in full and
matched size and SHA-256 (**785,137 bytes** total). The live `current` link was independently
confirmed. Archive SHA-256:
`5ece2c43d769a5aaec2a2fb641497098fcddc3fbf06a2be24dedb94a1773206b`.
Independent publication receipt SHA-256:
`c4da250eb70429d9bb72803c044d9bf6bb900a93645f6f09e07f8d9ecbff2bd2`.
Protected evidence is outside Git at `/Users/bs/.codex/artifacts/hg197-web/`.

Automatic layout budgets the actual container and font size: normal 16px root text needs
624 CSS px for both panes. The divider supports pointer and keyboard adjustment/reset,
remembered preferred width, temporary list collapse and the always-single setting. Resizing
preserves the mounted chat; session-scoped drafts, in-memory attachments, search and semantic
reading anchors survive switching away/back. Unsent attachments do not survive a full reload.
The change also fixes a delayed overlay-history rewind undoing a clicked session and waits
for Markdown paint before restoring long-history offsets. Relevant smoke steps and design
contract were updated with the implementation.

Real-browser automation passed locally and against the **published static bundle** in Chromium
**156.0.8078.4** and WebKit **27.2**, using intercepted test REST/WebSocket fixtures rather than
production account/model calls. It exercised 1100/700/400px width changes, pointer clamp,
keyboard reset, collapse/show, persisted single mode, larger text, dark/light themes, drafts,
attachments and 260-row history with older-page loading. Reading anchor h-46 retained its
offset after resize and A→B→A; layout changes kept one socket and the same input DOM, with no
submit/interrupt calls or page errors. A simulated visualViewport verified the keyboard chat
stays inside its pane. This is not physical keyboard or foldable acceptance: no device was
attached; Magic V5 real folding/hinge/OEM keyboard, Android tablet and iPhone/iPad Safari/PWA,
TalkBack and VoiceOver remain unverified. Follow `docs/SMOKE_TEST.md` on those devices.

The complete Hermes GO release-candidate metadata contained one page without a next cursor:
HG-148 requires `androidApp`; HG-134 requires `macosApp`. Neither artifact was published in
this Web batch, so neither candidate was advanced. HG-197 also requires its Android artifact,
but the product still declares only `web/gateway/connector`; the missing Android mapping must
not be omitted or substituted to advance the combined item. HG-197 remains in progress with
publication evidence in comments, pending mapping correction and human device validation.
Publication does not establish installation on the user's devices or acceptance.

### HG-201 Web session long-press release-click isolation — 2026-10-11

The owner authorized publication of the iOS WebApp long-press fix. Implementation
[#561](https://github.com/guoshengliang-coder/hermes-remote/pull/561) merged as
`b5731db47f9d63eee05bc47dcd7b06f7c2b6902c`; PR and resulting-main checks passed through
`merge-when-green.mjs`. From a fresh, clean isolated worktree at that exact `origin/main`,
`WEB_PUBLISH_VERIFY_PUBLIC=1 scripts/publish-web-app.sh` passed typecheck, **87 files / 844
tests**, build, installer verification and the public shell gate. It atomically installed
**0.1.1-b5731db47f9d**, replacing `0.1.1-96c341330579`, retained as the rollback target.
The package version remains 0.1.1; the source commit identifies this Web release. Only Web
was published; no Gateway, Connector, Desktop or upstream service restart occurred.

Independent public verification downloaded all **18** manifest files in full and matched
every size and SHA-256 (**785,822 bytes** total). `/app/` returned 200 with the matching
shell, `no-store` and self-only script CSP; the live `current` link and previous release
directory were confirmed. `/relay-health` returned 200 with `ok=true`. Archive SHA-256:
`b70317fe1db77b1a156442628fdde258de36be7d919953f47f391be3d4782489`.
Independent publication receipt SHA-256:
`a18318be17435893db584eebcafd1f6e2e4215a6b1bb390affbc0e709403fec6`.
Evidence is outside Git at `/Users/bs/.codex/artifacts/hg201-web/`.

The long press now consumes its release click even when the click targets the newly opened
menu or scrim, or the source row unmounts. A subsequent independent pointer or keyboard
interaction resumes normal activation. The 21 focused regressions cover these boundaries,
ordinary/bot/archived sessions, prolonged holding, scrolling and native context-menu behavior.
No physical iPhone was attached; Safari/PWA native event sequences and VoiceOver remain
unverified. Use the HG-201 steps in `docs/SMOKE_TEST.md` for device verification.

The complete Hermes GO release-candidate metadata contained one page without a next cursor.
HG-201's required `web` artifact matched this verified publication; a release comment was
written and the item moved to **pending verification**. HG-148 requires `androidApp` and
HG-134 requires `macosApp`; neither artifact was published in this batch, so those candidates
were left unchanged. Publication does not establish device acceptance.

### HG-202 iOS Web Files picker publication — 2026-10-11

After receiving the disclosure that physical iPhone Safari/Home Screen/iCloud and attachment
transport checks were still pending, the owner instructed publication. Implementation
[#563](https://github.com/guoshengliang-coder/hermes-remote/pull/563) merged as
`85605faa8f7d99c7519480d8e87c0345397879c8`, with PR and resulting-main checks green.
From a fresh, clean isolated worktree at that exact `origin/main`,
`WEB_PUBLISH_VERIFY_PUBLIC=1 scripts/publish-web-app.sh` passed typecheck, **87 files / 852
tests**, build, installer verification and public shell comparison. It atomically installed
**0.1.1-85605faa8f7d**, replacing **0.1.1-b5731db47f9d**, retained as the rollback target.
The package version remains 0.1.1; the source commit identifies this Web release. Only Web
was published; no service restart was performed.

Independent complete public reads matched all **18** manifest files by size and SHA-256
(**785,960 bytes** total). `/app/` returned 200 with matching HTML, `no-store` and self-only
script CSP; `/relay-health` returned 200 with `ok=true`. The remote `current` and `.previous`
links were confirmed; the previous release's on-disk index and main JS hashes matched its
manifest. The old hashed JS URL returned 404 under the current public route, so retained
rollback files must not be described as continued public access to old assets. Refresh Safari
or close and reopen the Home Screen app to load the new release.

Archive SHA-256:
`217920e6e6637a4e3f9f51c9ca6e20556f591b73146f5d24aa761705e1bf2c82`.
Independent publication receipt SHA-256:
`1e02c1486e123114782dcb772ffd26d0498ea71e816d8caedf7a3416fa4c126b`.
Evidence is outside Git at `/Users/bs/.codex/artifacts/hg202-web/`.

iOS Files now receives the `application/octet-stream` picker hint, including desktop-mode
iPadOS, with multiple selection and actual file MIME types preserved. Photos and Camera keep
their prior mechanisms. Physical iPhone Safari/Home Screen, iCloud provider downloads, native
picker behavior and real Connector attachment sends remain unverified. Publication does not
satisfy those checks or establish acceptance; follow the HG-202 steps in `docs/SMOKE_TEST.md`.

The complete Hermes GO release-candidate metadata contained one page without a next cursor.
HG-202's required `web` artifact matched this publication; a release comment was written and
the item moved to **pending verification**. HG-148 requires `androidApp`; HG-134 requires
`macosApp`. Neither artifact was published in this batch, so neither candidate was advanced.

### HG-203 Web new-session FAB shape publication — 2026-10-11

The owner authorized publication of the Web FAB shape alignment. Implementation
[#564](https://github.com/guoshengliang-coder/hermes-remote/pull/564) merged as
`2b249067f9902a02e3be3db67b3e608dc606ccf8`, with PR and resulting-main checks green.
From a fresh, clean isolated worktree at `origin/main` commit
`c9ec9e596f36fed3310d3a0753f69463f65d87c8`,
`WEB_PUBLISH_VERIFY_PUBLIC=1 scripts/publish-web-app.sh` passed typecheck, **88 files / 853
tests**, build, installer verification and public shell comparison. It atomically installed
**0.1.1-c9ec9e596f36**, replacing **0.1.1-85605faa8f7d**, retained as the rollback target.
The package version remains 0.1.1; the source commit identifies this Web release. Only Web
was published; no service restart was performed.

Independent complete public reads matched all **18** manifest files by size and SHA-256
(**785,965 bytes** total). `/app/` returned 200 with matching HTML, `no-store` and self-only
script CSP; `/relay-health` returned 200 with `ok=true`. The remote `current` symlink and
`.previous` release-ID file were confirmed; the previous release's on-disk index and main JS
hashes matched its manifest. The published CSS sets `.fab` to a 3.5rem square with a 1.375rem
corner radius, matching Android's 56dp / 22dp shape at the default root font size.

Archive SHA-256:
`59642c9d87ceb115f5cf9bc0ac53a6c86f56f805d9ae0acabfb752308b7a9dfc`.
Independent publication receipt SHA-256:
`5291443a31c8da8a255c2059a083ee53c1613fb2fa67e4f38f515e56ed08fe3a`.
Evidence is outside Git at `/Users/bs/.codex/artifacts/hg203-web-release/`.

Refresh the browser or close and reopen the Home Screen app to load the new release.
Physical Android Chrome and iPhone Safari/PWA appearance remains unverified; follow the
HG-203 checks in `docs/SMOKE_TEST.md` for light/dark, single/split layouts, larger text and
new-session activation. Publication does not establish device acceptance. Android L1/L2/L3
were not run because Android runtime code and APK artifacts were unchanged.

The complete Hermes GO release-candidate metadata contained one page without a next cursor.
HG-203's required `web` artifact matched this publication; a release comment was written and
the item moved to **pending verification**. HG-148 requires `androidApp`; HG-134 requires
`macosApp`. Neither artifact was published in this batch, so neither candidate was advanced.

### HG-204 Web branded cold-start publication — 2026-10-11

The owner authorized publication after implementation
[#567](https://github.com/guoshengliang-coder/hermes-remote/pull/567) merged as
`c511c06aad76dfcf50de84a89109b9dd48b7b809`, with PR and resulting-main checks green.
From a fresh, clean isolated worktree at that exact `origin/main`,
`WEB_PUBLISH_VERIFY_PUBLIC=1 scripts/publish-web-app.sh` passed typecheck, **90 files / 879
tests**, build, installer verification and public shell comparison. It atomically installed
**0.1.1-c511c06aad76**, replacing **0.1.1-c9ec9e596f36**, retained as the rollback target.
The package version remains 0.1.1; the source commit identifies this Web release. Only Web
was published; no service restart was performed.

Independent complete public reads matched all **20** manifest files by size and SHA-256
(**837,697 bytes** total). `/app/` returned 200 with matching HTML, `no-store` and self-only
script CSP; `/relay-health` returned 200 with `ok=true`. The remote `current` symlink and
`.previous` release-ID file were confirmed, and the previous release's on-disk index and main
JS hashes matched its manifest. The independent startup asset is
`assets/startup-198f0d29bf12.js`; initial HTML includes the brand gate and inert app root.

Read-only live checks in full Chromium 156.0.8078.4 and WebKit 27.2 at 390×844 passed:
light/dark appearance, a delayed real capabilities response showing the startup feedback,
entry to the signed-out login screen, and warm visibility/online events without reopening
the gate. There were no application page errors or CSP violations in those runs. No email
code or chat message was sent. Chromium used the full browser because the headless-shell
runner terminated on the existing Service Worker's BadgeService IPC; WebKit screenshots
were omitted because Playwright's screenshot sync injects an inline style rejected by CSP.
Neither observation required changing the application or its CSP.

Archive SHA-256:
`5a7a7cb5629b52092840612613c8f158328d88de618f5b21501907be84f70d8e`.
Independent publication receipt SHA-256:
`dd35a596f33ff80b5c5c0d87f69276e4b1d3b458959d0360ac8fa3becde5d4fa`.
Evidence is outside Git at `/Users/bs/.codex/artifacts/hg204-web-release/`.

Refresh the browser or close and reopen the Home Screen app to load the new release.
Physical iPhone Safari/Home Screen, Android Chrome, and authenticated production-chat
acceptance remain unverified; follow HG-204 in `docs/SMOKE_TEST.md`. Publication does not
establish device acceptance. Android L1/L2/L3 were not run because Android runtime code and
APK artifacts were unchanged.

The complete Hermes GO release-candidate metadata contained one page without a next cursor.
HG-204's required `web` artifact matched this publication. HG-148 requires `androidApp`;
HG-134 requires `macosApp`. Neither artifact was published in this batch, so neither
candidate is eligible for advancement by this publication.

### HG-205 fullscreen charts and HG-206 five-minute voice publication — 2026-10-11 (authorized)

The owner requested publication of HG-205 and then explicitly approved the additional
Gateway 0.4.33 prerequisite and HG-206 notes in Codex chat
`01a129b5-ff1c-7102-8bb7-f76ac5379ed0`. Publication order was Gateway → Web → Android.
HG-205 [#569](https://github.com/guoshengliang-coder/hermes-remote/pull/569) and its touch
follow-up [#570](https://github.com/guoshengliang-coder/hermes-remote/pull/570), plus HG-206
[#572](https://github.com/guoshengliang-coder/hermes-remote/pull/572), are ancestors of the
published source. Android allocation [#573](https://github.com/guoshengliang-coder/hermes-remote/pull/573)
reserved **0.1.171 / code 172**. Version/complete-note
[#574](https://github.com/guoshengliang-coder/hermes-remote/pull/574) merged through the red-light
gate as **5438b4ef8cc498a6cda228efb9fd2273de8d0b72**, with every applicable PR/main check green.
It advances Gateway 0.4.32 → **0.4.33** and adds the five-minute voice Android note; it changes
no protocol, schema, client minimum or Connector/Desktop package version.

Paired Gateway/operator archives came from successful main
[Gateway OCI run 38124705290](https://github.com/guoshengliang-coder/hermes-remote/actions/runs/38124705290).
Both archive hashes and the OCI/config identity passed local checks; the same pair passed HK
hash checks and validation from the freshly extracted operator at
`/opt/hermes-go-ops/5438b4ef8cc4`. Gateway archive SHA-256:
`b29ffad6a7a5f9086e385ac86a597e1c1e48c8d59a91b0de7fb91a442044f201`;
operator archive SHA-256:
`0a3eb27f9cea3429508d940ca9352beb95ce5135a3c11c605937a58c9ec56abd`.
The new root-only release configuration cloned the live 0.4.32 configuration and changed only
operator identity and target manifest. The official production entrypoint committed run
**39a4fe62-f390-4085-9aaf-a2e4f1db31a1**, **green → blue**, including candidate readiness,
private/public smoke and observation gates. `current` → `releases/0.4.33-5438b4ef8cc4`;
`previous` → `releases/0.4.32-30538deb2587`, the same-schema rollback target. Independent
protected runtime identity and public capability/health checks passed: exact clean source,
schema **18**, healthy Docker with zero restarts, unchanged protocols/minimum clients.
Nginx site SHA-256 remained
`1ad309cdd626113a03eb5bbc715bf905801bfa49432832f801ffc9886c72c318`.
The voice proxy deadline is now **330 seconds**, covering 300 seconds of actual recording plus
connection/final-result time. No schema migration or Connector/Desktop release was performed.

Web was first published for HG-205 as `0.1.1-7ee61c4de343`, then republished after Gateway to
**0.1.1-5438b4ef8cc4** so HG-206 is included too. The official publisher ran from the clean
isolated release worktree at exact `origin/main`, with typecheck, **91 files / 897 tests**,
build, atomic installation and public index verification. All **20** public files were fully
downloaded and matched manifest size/SHA-256; archive SHA-256:
`b18cb57a1a62a4dcadbc679a3b98412843ff80cbb9ae6887c576fb62e347c195`.
Chrome public `/app/` returned HTTP 200, displayed the login screen, and had no page errors.
This checks shell startup, not an authenticated chat or microphone session. Public chart headers
also retained `frame-src 'self'`, sandboxed framing, no-cache and cross-origin CORP.

The official Android release train pushed `android-v0.1.171` at the same clean source.
[Android release run 38125315368](https://github.com/guoshengliang-coder/hermes-remote/actions/runs/38125315368)
attempt 2 passed the complete package gate (`APK_RELEASE_OK`), feedback-configuration proof,
canonical signing, upload and public readback. Independent full public download verified
**0.1.171 / code 172**, package `com.hermes.remote`, internal channel, measured minSdk **26**,
33,374,063 bytes, SHA-256
`2263c3c79e9a826929166c72d697215fb4094f5440dc4104dd561886b3f6b8b6`,
and the sole canonical certificate from `docs/SIGNING.md`. The public index's latest code,
source and all three release notes matched, and unversioned/unregistered APK URLs returned 404.
The deliverable is https://mrlgs.net/releases/Hermes-Remote-0.1.171-debug.apk .

The first Android CI attempt stopped before APK upload: the existing
`ConversationWorkspaceTest.restoredTranscriptWaitsForMarkdownParsingBeforeSettlingItsPosition`
asserted a visible Markdown node's position while asynchronous restoration was still active.
Its unchanged isolated test reproduced a 131 px mismatch locally. Waiting for the parse queue
and restoration transaction to finish retained all exact geometry/index/offset assertions and
passed the complete 12-case class plus the 2,463-test full Android baseline and debug build
with canonical signing verification. A single official retry at the original release source ran
every package/publication gate again. The test synchronization fix in
[#575](https://github.com/guoshengliang-coder/hermes-remote/pull/575) is merged with this
publication record only after the public release, and does not change product code or
require a new APK version.

Equivalent evidence outside the worktree uses `hermes-go-batch-release-receipt-v1`,
SHA-256 `77b324f560001090825c333ebb5e8544444ef367fad60e8fe6cf9023f6327190`.
All three published sources independently contain the relevant feature
merges; all public bytes/runtime identities were checked before handover. The complete one-page
candidate snapshot had **five** items: HG-200, HG-206, HG-205, HG-148 and HG-134. Full PR files
were independently mapped to artifacts, including the shared Android chart assets consumed by
Web. HG-205/HG-206 descriptions, all nine pre-release events and unchanged attachments were
fully read (HG-206 image 1 was viewed). Release comments
`582cd635-cc6c-4e1c-b4cc-b9e829dc6b3f` / `9adfaef5-94c3-4078-b3e2-2f77272a3b29` were written
first, then both items moved to **pending verification** with the receipt digest and every
required artifact source/version. HG-148 stays development complete because its formal
handover still identifies #462/Android only while its independently verified #465 repair also
requires Gateway; the item explicitly documents the missing association. No correction or
acceptance was attempted. HG-200 requires a Website artifact and HG-134 a macOS artifact,
which this batch did not publish. Their statuses were unchanged.

Local release preparation build/tests passed: Protocol 16, Connector 125, Gateway 202
(29 database cases skipped), Release Server 37, scripts 405 (one skipped). The scripts gate used
Homebrew OpenSSL 3, and the official Linux release CI ran its complete Node gate too.
Verification limits remain explicit. HG-205 implementation ran Android L1 screenshots and L3
Pixel_API_37 / emulator-5554 / API 37 gallery scenarios; Chrome template interaction and the
real CDP touch regression passed. HG-206 implementation reported 2,462 Android JVM tests,
voice L1 screenshots and its own Web/Gateway regressions; the release gates above validate the
combined source. L2 device `A5DN9X4708H02629` remains USB-unauthorized. Safari/Home Screen,
TalkBack, real-account history/rotation, continuous five-minute recordings against the actual
provider, background/lock-screen and repeated-recording behavior remain for manual validation
in `docs/SMOKE_TEST.md`, `docs/ANDROID_SMOKE.md` and
`docs/TABLE_CHART_FULLSCREEN_VERIFICATION.md`. HG-206 did not run L3; no targetSdk change.
Publication and pending-verification handover do not constitute device installation or acceptance.

### HG-217 — Connector 0.1.14 / managed components 0.4.9, 2026-10-16

The owner authorized publishing the temporary-artifact download fix and explicitly approved
using the existing local operator signing key for **this publication only**, as an exception
to the GitHub-environment signing path in `AGENTS.md`. This does not change the general rule.
The existing `desktop-internal-2026-a` key matched the installed Desktop trust and both live
0.4.8 manifests; no signing key was generated, replaced, or uploaded to GitHub. The GitHub
environment configuration was unchanged. This publication retains the independent signature,
full public readback and paired-index gates of the historical local release path.

Feature PR [#594](https://github.com/guoshengliang-coder/hermes-remote/pull/594) and version PR
[#595](https://github.com/guoshengliang-coder/hermes-remote/pull/595) were merged with their PR
and resulting `main` checks green. The release source is
`c704a5d935df3d5dc40300839dd0a6a52928b9a9`, a clean isolated current-`origin/main` worktree.
Node **22.23.2** built Connector **0.1.14** in both layouts. The existing Hermes Server
**0.21.0** archive was reused byte-for-byte, SHA-256
`06513b2a2d137d70541d2a7b190ea305365a421f8f90d6e21ebb9e814852dc1e`;
no Hermes source or installed runtime was changed.

Both local signature verifiers passed. Six root-owned immutable files were staged behind
exact GET/HEAD Nginx routes; `nginx -t` passed before a reload. New artifact POST requests
return 403. The unchanged `scripts/publish-desktop-release.sh` then downloaded and compared
every public file in full, switched and read back both indexes, preserved the old 0.4.8 pair
for rollback, and pushed `desktop-managed-v0.4.9`. Its SCP compatibility wrapper selects the
same legacy transport used for the successful 0.4.8 publication; no publisher checks were
disabled. It returned `DESKTOP_RELEASE_OK`.

The public release/component indexes both report **0.4.9**. Manifest SHA-256 values are
`fecac9359d6606a1c7da36c30dc5c37bae460965fa2da3dee097698479260f51` and
`bcfd698b6de9a8f1f7f30c5b4fb369c4018928697c9a96bc38d4d7facbe82e7b`.
Connector archive evidence:

| Layout | Public path under `https://mrlgs.net` | Bytes | SHA-256 |
|---|---|---|---|
| v1 | `/desktop/releases/0.4.9/Hermes-Connector-0.1.14-arm64.tar.gz` | 37081691 | `e0477793805ad76e6c52925d6279f72a19e57e9651d9495835eeffc8adea067f` |
| v2 | `/desktop/components/0.4.9/Hermes-Component-connector-0.1.14-arm64.tar.gz` | 82546 | `19fd96c4f3d2a9904431b04582e84db35a5322fa9ba4024f7bf1ef998d27837e` |

An independent second download verified every manifest and archive's complete size/hash,
both signatures, the Node/Connector build identities, the feature PR's ancestry and the remote
release tag. The previous public Connector archive identifies source
`d9c9713eb325c405aa58d305f20d0b6b6624f9e6`, matching the 0.4.8 tag. Equivalent evidence outside
the worktree uses `hermes-go-batch-release-receipt-v1`, SHA-256
`4aad829a4918ea4cc86b39f1571f9eb7db4a55bd9590ffedb7a4280e0d3754dd`.
This repository has no `scripts/release-notices.mjs`; matching used this repository's artifact
rules, the actual PR files and the full one-page candidate snapshot. Only HG-217 required
the published `connector` artifact. Release comment `0781f597-552d-4014-bc5d-4703b34ec10b`
was written first, then HG-217 moved to **pending verification** with Connector 0.1.14 and its
source/digest. HG-215/HG-148 require Android and HG-134 requires a macOS App; none was advanced.

Preparation passed `npm ci --ignore-scripts`, `npm run build` and `npm test` with OpenSSL 3:
835 passed and 31 database-dependent cases skipped. The temporary-file regression failed on
the old Connector with 403 and passed after the fix, including real acknowledged streaming.
Public Gateway health stayed `ok=true`; Gateway and Mac services were not restarted. No APK
or DMG was published. Target-Mac installation and Android L1/L2/L3 were not run. Install managed
components 0.4.9 through Desktop on the originating Mac before checking the original Android
conversation's HTML open/share flow in `SMOKE_TEST.md`; files removed by system cleanup still
need regeneration. Publication and pending verification do not establish device acceptance.

### HG-219 — Connector 0.1.15 / managed 0.4.10 and M4 installation, 2026-10-20

The owner authorized merge/publication, then chose **Connector to the M4 Mac mini only** while
Gateway remains 0.4.33/schema18. The owner separately approved reuse of the existing trusted local
signing key **for this publication only**, retaining signature verification, full public readback and
paired-index gates. No GitHub signing environment or key was provisioned. The existing key stayed
on M4 and its public key matched installed Desktop trust and both live 0.4.9 manifests.

Diagnostic PR [#599](https://github.com/guoshengliang-coder/hermes-remote/pull/599) and version PR
[#600](https://github.com/guoshengliang-coder/hermes-remote/pull/600) passed their PR/main gates.
Release source **`e45917a1324ce146b39ef9b96ce5dc0fa94fc6d8`** was a clean isolated current-main
checkout on M4; the existing M4 development checkout was untouched. Node **22.23.2** produced both
Connector layouts. The immutable Hermes Server **0.21.0** archive was reused with SHA-256
`06513b2a2d137d70541d2a7b190ea305365a421f8f90d6e21ebb9e814852dc1e`.

Both candidate signature verifiers passed. Six root-owned 0644 versioned files were staged behind
exact GET/HEAD routes. The first route candidate failed `nginx -t` and was restored without reload;
the corrected candidate passed and Nginx was reloaded. New artifact POST returns 403. The unchanged
`scripts/publish-desktop-release.sh` completed full public file comparison, switched/read back both
indexes, retained 0.4.9 as the rollback pair, pushed **`desktop-managed-v0.4.10`**, and returned
`DESKTOP_RELEASE_OK`. Its SCP wrapper only selects the legacy transport; all gates remain enabled.
An independent M5 download reverified every file, both signatures, build identities and PR ancestry.

Both public indexes report **0.4.10**. Manifest SHA-256 values are
`bb1cc480d6bfd809e01d7f1a1dfdf941301651242d0ef6148258e9a9719bcca8` (v1) and
`7fe7eb165055eb84bb166d45a608281eb8644abe01d46ae0a42bc3f13f18cf73` (v2).

| Layout | Public path under `https://mrlgs.net` | Bytes | SHA-256 |
|---|---|---|---|
| v1 | `/desktop/releases/0.4.10/Hermes-Connector-0.1.15-arm64.tar.gz` | 37082368 | `8d15ff5cd5af1e5749a1e152253acd3ddb29b3f2164c2c1972a43f0e6ad0e8f8` |
| v2 | `/desktop/components/0.4.10/Hermes-Component-connector-0.1.15-arm64.tar.gz` | 83198 | `4bed87b1cd227be5a39aff3e0221488bb857ddf94070e82c2dc575509a87fe4c` |

M4 installed the signed v1 update through its existing Desktop **0.2.30/build33**:
download/verify, exact 0.4.10 confirmation, standard upgrade and health transaction. The journal
committed `account_active`, `Managed/current` points to `releases/0.4.10`, and PID 54955 executes
that release's Connector. `BUILD-IDENTITY.json` identifies **0.1.15** and the source above; the
installed diagnostic module matches the verified build. At **16:51 CST**, Desktop reported Agent
online, Gateway available, Hermes accessible **0.21.3**, and account end-to-end healthy. The upgrade
briefly restarted the two managed services but retained the local Hermes launch command,
`HERMES_HOME` and `state.db` inode (825066). No second Hermes or new database was activated.

Gateway stayed on `5438b4ef8cc498a6cda228efb9fd2273de8d0b72`, 0.4.33/schema18; its original
container remains running since October 11 with zero restarts and public health `ok`. No migration
was performed. No APK or DMG was published. **This is diagnostic instrumentation, not a root-cause
fix**: no timeout/reconnect policy changed, and no post-upgrade natural recurrence has yet been
captured. Continue sampling on M4; no live fault injection or Android acceptance was performed.

M4 preparation with OpenSSL 3 passed `npm ci --ignore-scripts`, `npm run build`, and `npm test`:
**845 passed, 32 skipped** (31 database prerequisites, one script case), zero failures. Thirteen
release-metadata/protected-publisher tests also passed on M5. The earlier M5 LibreSSL CMS failures
did not recur with OpenSSL 3. No recovery checks were disabled.

Equivalent `hermes-go-batch-release-receipt-v1` evidence, full candidate snapshot and M4 installation
proof are retained under M4 `~/.hermes-go-releases/internal/0.4.10/`; receipt SHA-256
`926e0dbc3a93d9a359bd5b48668cee62b331199c0590b67e3de5002a3ccaf465`.
This repository has no `scripts/release-notices.mjs`. Its actual PR file mapping requires both
Connector and Gateway for HG-219, and the live Gateway does not contain #599, so HG-219 remains
**development complete**. The full one-page release candidate check also skips HG-215/HG-148
(Android) and HG-134 (macOS App), which this publication did not deliver. No verification transition
or acceptance was submitted.

### 2026-10-21 — HG-222 Gateway 0.4.34 and schema 18→20 publication

The owner approved the controlled two-step schema path and publication. PR #606's default
single-step restriction remains; only the explicit plan binding the old/new immutable manifests,
image/archive, SQL 019/020 and fresh off-host rehearsal admitted this transition. No feature
flags were enabled. Release source is `8fbb9ebdd59b5810c26c3266a1e745b96a6124ec`.

Fresh encrypted schema18 generation `20261021T131406111Z-84f11a19a368` was copied, decrypted and
restored off-host on M4. A disposable PostgreSQL18 instance passed the source account smoke,
both target migrations and target account smoke. The bound rehearsal digest was
`92c75a4c4256904a5145ae70ada409cd35dc1c4b31d1f474b5eaffc16ca16d8c`. The production schema entrypoint
committed run `d465d65a-c992-4365-9821-b7fce8566e9c`, switching blue→green (18788); Gateway 0.4.34
reports the exact source, clean build and schema20. Public capabilities, protected internal
identity, readiness, built-in production smoke and observation gates passed. This is forward-only;
the prior schema18 image is not a database rollback route.

Capture/off-host/monitor schema pins now expect20, and off-host recovery pins the exact target
image. A new schema20 encrypted backup (5,178,726 bytes, SHA-256
`ec8befb5b3afbdc9fd14532bbdac6b08d90b000a8b13778460921dbd42d8875a`) completed capture at
13:34:09Z and off-host copy/restore verification at 13:35:13Z. Activation succeeded and the
production monitor returned success. The existing backup LaunchAgent was restored after the
pin update; capture and monitoring timers remain enabled. The existing M4 Docker daemon was
started to run disposable recovery containers; Hermes itself was not restarted there.

The live hand-maintained nginx site includes a dedicated file-channel/download route file before
generic account API routes. Binary paths disable request/response buffering and caching, with an
8 MiB body bound and 75s progress-idle timeouts. A separate exact bare preparation path prevents
nginx's automatic slash redirect. Existing phone-upload limits and unrelated routes were retained;
nginx validation and reload passed. The authenticated 128 MiB+7-byte public smoke verified Range,
full hash, legacy cap and control responsiveness; see ARTIFACT_CHANNEL.md for versions, public
hashes, receipt and the outstanding physical-device gates. Publication does not imply installation
or acceptance. No Desktop App/DMG, upstream Hermes or release-server binary was published.

### 2026-10-22 — Android/Web verification and HG-223 release-server deployment

The owner authorized Android/Web publication, then the remaining required artifacts. Android
**0.1.175 / code 176** and Web **0.1.1-3b53c527b8be** use source
`3b53c527b8be965830b1777ebc4401e11a2dd4f8`. Version PR #613 passed the PR/main merge gate.
Android preparation passed 2,633 unit tests and lint; the official
[release run 39716222141](https://github.com/guoshengliang-coder/hermes-remote/actions/runs/39716222141)
passed the complete package gate, canonical signing, publication and public readback. The APK is
36,867,987 bytes with SHA-256
`ddc7b98afc6a76cf6efe048b06fb70ea808c8b742dd20063b5ef5e7d42d6cbb1`:
https://mrlgs.net/releases/Hermes-Remote-0.1.175-debug.apk . Web passed typecheck, 938 tests and
build; all 20 public files matched the reproducible manifest. Its archive SHA-256 is
`34ac49acb86554dc5b2398f87a0f409a7d4c78112e131a2784c87d09136642cb`.
The owner requested skipping Chrome rendering checks after browser automation timed out;
no publication was repeated. HG-224 and HG-225 received verified-release comments and moved
to pending verification, without claiming installation or acceptance. Batch receipt SHA-256:
`c16828db92a029080f20effa1abd696e96e5d1e23f0a5f5ae1ad9415573c610e`.

HG-223's APK was already published, but the running release server still lacked validators.
The full release-server suite and Node syntax check passed. The inspected deployed-source diff
contained only its ETag/Last-Modified/If-Match/If-Range changes. The existing installation was
upgraded by atomically replacing only `/opt/hermes-release-server/release-server/src/server.mjs`
and restarting only `hermes-release-server.service`, under a deployment lock and the existing
APK publication fence. The first-install bootstrap was not rerun: it installs an environment
template and is inappropriate for preserving the current production configuration during this
code-only upgrade. Environment/unit metadata and the exact APK index hash were unchanged;
the already identical schema module was retained. The old entrypoint and public verification
record are retained in the root-only rollback directory
`/opt/hermes-release-server/backups/hg223-20261022T071521Z-2218283`.

Installed server SHA-256 is
`38274f687b1a01abae4b7657e3c1275b7e5efba3ee48af46572e41cd5adb2b48`.
Service PID changed from 1216990 to 2218337. Public health GET/HEAD passed; ETag equals the
quoted APK SHA-256; Last-Modified equals its manifest publication time. A wrong If-Match now
returns 412, matching conditional ranges return 206, and stale If-Range returns the full entity
with 200. Four concurrent public ranges reassembled the complete APK with the size/hash above.
Unversioned and unregistered APK paths still return 404. No new APK, Web bundle, Gateway,
Connector or Desktop component was published during this server-only transaction. Deployment
receipt SHA-256: `cfa6fa3bf7056aec2073c9375f1f91ed9f9f54b8b9b4dc20cadd8ffe13308b8e`.

Release-candidate handover checked the complete one-page Hermes GO list. HG-223's recorded
requirements still omit release-server, and the product declares no identifier for that service;
this registration must be corrected before automatic verification handover. HG-148 still lacks
its follow-up Gateway association. HG-134's official macOS channel remains unpublished: neither
repository nor `desktop-release` environment has the required Apple signing/notarization inputs
or the release-key continuity variables. No failing candidate was redispatched and no version
was allocated for it. The existing ad-hoc 0.2.32 internal pointer remains unchanged; the official
app index remains 404. Provision the protected inputs documented in
`docs/DESKTOP_RELEASE_CHANNEL.md` before continuing the official candidate/publisher gates.
Physical HONOR background/resume and old-Mac application-update acceptance remain unverified.

### 2026-10-22 — Desktop 0.2.33 temporary-signing internal publication

The owner clarified that the remaining Desktop package continues to use temporary signing.
This supersedes treating the missing Apple credentials above as a blocker for internal distribution.
Version PR #615 passed all PR and main checks (`MERGED_GREEN`); the isolated clean release source is
`d2a900a0142e046a1c8cca74992fe4d147d04d2e`. Desktop **0.2.33 / build 36** includes HG-226's
managed-setup stages, elapsed time and completion behavior. Assets, 569 Swift tests (zero failures),
app/DMG builds, strict ad-hoc signing, arm64 bundle identity/version and image integrity passed.
The app retains the installed client's public account/bootstrap/update settings and signing trust.

The unified internal publisher uploaded the immutable DMG and completed full public readback and
website index synchronization (`DESKTOP_INTERNAL_RELEASE_AND_WEBSITE_SYNC_OK`):
https://mrlgs.net/desktop/apps/0.2.33/Hermes-Go-Desktop-0.2.33-dev.dmg .
The file is **3,696,937 bytes**, SHA-256
`4b4914042163599ce3c0f65d7b005a61bb8a5638ddf6885c9e03eba5a93c32cc`.
The first invocation stopped after artifact installation; the old pointer stayed on 0.2.32.
An independent complete download matched the original package, then an idempotent invocation with
the same bytes, receipt time and notes completed publication. No versioned file was replaced.
`/desktop/apps/internal-index.json` and `https://go.mrlgs.net/api/releases` both report 0.2.33
and the same size/hash. Publication receipt SHA-256:
`1cf9bd34465657d5d0179c7cb4a9e92f277d9054f2766fb2127057df32688fed`.

The package is explicitly ad-hoc and not notarized, with manual-install instructions. The official
`/desktop/apps/index.json` remains 404; this does not complete HG-134's official in-app-update gate.
Signed release/component pointers remain 0.4.11 with unchanged manifest hashes
`dc8e65b717f06391fd348e18311c87ff695dc3ccd4ec51d36585e4421c63c5e9` and
`f41ad5226dbca9a6dbe72435e53f658bbfc7d9ab9862b16e5a588ec8ebbc68bc` respectively.
No Android/Web/Gateway/Connector release was repeated, and no user Mac service was restarted.
Chrome and physical-device installation/upgrade acceptance were not performed.

### HG-232 attachment throughput — Gateway 0.4.35, Connector 0.1.17, Android 0.1.178, 2026-10-23

The owner requested publication and separately approved reuse of the existing trusted M4 signing
key **for this component publication only**. The key stayed on M4; signature verification, complete
public readback and paired-index gates remained enabled. Implementation PR
[#626](https://github.com/guoshengliang-coder/hermes-remote/pull/626) and version/preparation PR
[#627](https://github.com/guoshengliang-coder/hermes-remote/pull/627) passed their PR and main gates.
All three artifacts use clean source **`cea90e66e791de794113b61428b86a99b4308460`**, which contains #626.

Gateway **0.4.35** completed the ordinary production candidate/switch/smoke/observation transaction,
run `5b994c33-fe13-4389-9339-ecbb7b3c82db`, green→blue, committed. `current` points to
`releases/0.4.35-cea90e66e791`; `previous` retains `releases/0.4.34-8fbb9ebdd59b`, a same-schema rollback
point. Schema **20**, protocol versions and minimum clients are unchanged; no migration ran.
The Gateway archive SHA-256 is
`eebdac97cfe04aa22c9829cd3efe987743a72863fe36434d4e2c1d6b69d02522`.
Independent protected identity confirmed the exact source, `sourceDirty=false` and schema20;
readiness reports config/database/migrations `ok`, PostgreSQL `supported`. Public capabilities and
health passed. A public-edge test using an isolated synthetic Connector transferred **16 MiB+7 bytes**
in four concurrent 1 MiB ranges, verified the complete SHA-256, authentication and stale-entity rejection.
Its 4.187 s and maximum 41 ms mock-control latency measure that HK test, not a user Mac uplink or phone.

Connector **0.1.17**, managed pair **0.4.12**, was built/tested in the isolated M4 source checkout with
Node 22.23.2. The v1 server archive reuses the pinned, unchanged Hermes Server 0.21.0 bundle
from 0.4.3. Both layouts passed independent Ed25519 verification. Immutable files were staged as
root-owned 0644 behind exact GET/HEAD routes under the deployment lock; Nginx validation/reload and
POST=403 checks passed. The unchanged publisher completed full public byte comparison, switched and
read back both indexes, retained the 0.4.11 rollback pair, pushed `desktop-managed-v0.4.12`, and returned
`DESKTOP_RELEASE_OK`. An independent M5 download verified all six complete files, both signatures and
both Connector build identities. Public file evidence under `https://mrlgs.net`:

| Layout | File | Bytes | SHA-256 |
|---|---|---|---|
| release | `Hermes-Desktop-0.4.12-arm64.manifest.json` | 1324 | `45ad70aa65199a4853b68b699f916e23e0fe75887ca75515f021bf873ad62996` |
| release | `Hermes-Server-0.21.0-arm64.tar.gz` | 285064472 | `06513b2a2d137d70541d2a7b190ea305365a421f8f90d6e21ebb9e814852dc1e` |
| release | `Hermes-Connector-0.1.17-arm64.tar.gz` | 37087174 | `a8733c13302af73b793563f5c7a9d5898626efc8be4c53986dd94366e21e524a` |
| components | `Hermes-Desktop-Components-0.4.12-arm64.manifest.json` | 2076 | `040f694383295bb34fe1fa7d8a127d5242538953d65c1e81f75d3f7497732540` |
| components | `Hermes-Component-node_runtime-22.23.2-arm64.tar.gz` | 36999072 | `6ba9ff2a3cf04a5ec0fe906afb96b46bf4ed8143355c690bc02f6dbadaddba7c` |
| components | `Hermes-Component-connector-0.1.17-arm64.tar.gz` | 88086 | `95db00fe236a35945a5ee713ed99bbfaeee1fa8a05a5e5be4ba11fbee5863475` |

Android **0.1.178 / code179** passed the official
[release run 39910558524](https://github.com/guoshengliang-coder/hermes-remote/actions/runs/39910558524),
including `APK_RELEASE_OK`, feedback configuration and canonical certificate checks. The independent
full public [APK](https://mrlgs.net/releases/Hermes-Remote-0.1.178-debug.apk) is **36,884,375 bytes**,
SHA-256 `c4706b25a3072ba8cd1ec2507dd34346405b611f895f31dd1f82c56a40419f3b`, matching the gate and index.
Package `com.hermes.remote`, version/code, minSdk26 and the canonical v2 signer were rechecked.
DEX contains the new `ArtifactDownloadBatch` and negotiated-range implementation. APK HEAD/validators
passed; unversioned APK URLs return404. The source's queued-effect helper is test-only and scoped to
two asynchronous rendering classes; the parallel APK test fixture uses thread-safe request/progress
collectors. Existing assertions and thread checks remain enabled. Final PR/main/release CI passed;
local Android full tests passed **2656**, targeted rendering/transfer suites **7+7**; the final M4 Node
suites passed **869**, with **33** prerequisite skips and no failures. Final host/disk/fresh-off-host-
backup monitoring and Gateway health passed.

Equivalent `hermes-go-batch-release-receipt-v1` evidence, complete candidate snapshots and independent
verification are retained outside Git under M4 `~/.hermes-go-releases/hg232-20261023/`; canonical receipt
SHA-256 `e5bd3eae1af93c3d0aa0b21dce9fefb6e6d0592fddb03b7d52fbe955a384293a`.
The final complete candidate snapshot contained HG-232 and HG-223. HG-232's three required artifacts
matched; release comment `9e048156-3d6c-4b01-a573-674d81b55163` was written before moving it to
**pending verification**. HG-223 remains unchanged: its full PR includes release-server, but its
handover registers only Android and the product has no release-server artifact identifier. Its
attachments were not reread and no new comment/transition was made for it.

Install Android 0.1.178 and update the originating Mac's managed components to 0.4.12 before checking
negotiated concurrency. The existing Desktop GUI and upstream Hermes were not published or restarted;
this operation did not install to a user Mac/phone. Follow `ATTACHMENT_PERFORMANCE.md` for cold/hot
attachment download/open, first frame/seek/cache reuse, resume/source changes, account switch,
pause/cancel and background checks. Real HONOR, household/cellular/NAT and OEM acceptance remain
outstanding. Publication and pending verification do not establish acceptance.

### HG-233 conversation artifacts — Android 0.1.179, Gateway 0.4.36 and Web, 2026-10-23

The owner explicitly requested publication after implementation PR
[#629](https://github.com/guoshengliang-coder/hermes-remote/pull/629) merged. Release preparation PR
[#630](https://github.com/guoshengliang-coder/hermes-remote/pull/630) allocated Android **0.1.179 / code180**
and Gateway **0.4.36**, including the pinned version assertions. Its final PR and main checks passed.
All three published artifacts use clean source **`ee6305a2abbd7582ee86a4fa93bc25277c818074`**.
Credential-free Android preparation passed **2667 tests and lint**; no development APK was distributed.

Gateway used the paired Gateway/operator artifacts from successful main
[OCI run 39951923648](https://github.com/guoshengliang-coder/hermes-remote/actions/runs/39951923648).
Both archives were verified before and after transfer. Gateway archive SHA-256 is
`ff031edf8d23752c52dd35f6c1f4f608b9dac8712d9cf684a7ae207e9d77db46`; operator archive SHA-256 is
`1161d2901c9312c52beb581b03acba365833b2c99fe297c31d669cf5a9b7af64`.
Routine production run **`c3353b69-d050-4e0e-be10-3c21986b68b4`** completed candidate verification,
switch, public smoke and observation, **blue → green, committed**. Independent protected identity
confirmed 0.4.36, the exact source and `sourceDirty=false`; readiness passed. Schema **20**, protocols,
minimum clients and existing capabilities remained unchanged; no migration ran. The previous
`releases/0.4.35-cea90e66e791` remains the rollback point. Public shell headers now include the
local-only **`media-src blob:`** policy, verified before publishing Web.

The standard Web publisher passed typecheck, **99 files / 1009 tests**, and build, then atomically
installed **`0.1.1-ee6305a2abbd`**, retaining **`0.1.1-19fb249c92ec`** for rollback. Independent public
readback verified all **20 files**, their complete sizes and SHA-256 values, against the reproducible
manifest, plus the current release link and strict shell CSP. Web remains package version 0.1.1;
its source commit identifies this release. Gateway was published first because video previews depend
on its CSP. This operation did not publish Connector, Desktop or upstream Hermes.

The official [Android release run 39952934835](https://github.com/guoshengliang-coder/hermes-remote/actions/runs/39952934835)
completed `APK_RELEASE_OK`, feedback configuration, signing and publication gates. The complete public
[Hermes-Remote-0.1.179-debug.apk](https://mrlgs.net/releases/Hermes-Remote-0.1.179-debug.apk) was independently
downloaded: **36,917,139 bytes**, SHA-256
`908ca72c1d4fd487a6dc87027451e8ecf964d8cc3bc965fc018b068afb8dd8ac`, matching CI and the public index.
Package `com.hermes.remote`, version/code, minSdk26, canonical v2 certificate and conversation-artifact
DEX code were independently checked. Both unversioned APK URLs returned404. Post-release production
host, disk, fresh encrypted/off-host backup and Gateway readiness checks passed.

Equivalent `hermes-go-batch-release-receipt-v1` evidence, complete candidate snapshots and independent
verification remain outside Git at `~/.hermes-go-releases/hg233-20261023/`; canonical receipt SHA-256 is
`6406df9e3776b761a84fa9031846da2c8e6585d00c19d567eeea35c12ec932e9`.
HG-233 was fully reread (11 timeline events, no attachments); its three required artifacts matched.
Release comment **`f19f7b4b-7f6b-4ef2-b9ae-97de4674a786`** preceded its transition to **pending verification**.
The other candidate, HG-223, remains unchanged: its full PR includes release-server but its handover
registers only Android and the product declares no release-server artifact. No attachment reread,
comment or transition was performed for it.

Verify More → Artifacts on Android 0.1.179 and the updated Web app: complete-conversation results,
upload/process exclusion, duplicate display names, current-file references, preview/download and
source navigation with list-position restoration. No phone was attached; physical Chrome/Safari/PWA,
system opening, gestures, offline behavior and video codecs remain in the HG-233 smoke plan.
Publication and pending verification do not establish acceptance.


### 2026-10-24 — Desktop 0.2.34 internal publication

Owner-approved **0.2.34/build 37** was built from clean current main
`5c83ce9ae446a1fd3bf2c16bc34b716894693646` after version PR #634 merged. All PR/main checks
passed before publication.
It includes HG-234 (#632) onboarding recovery and HG-235 (#633) unified Desktop navigation,
updates, local Hermes status, diagnostics/logs and retirement of the old Desktop connection mode.

The release build retained the installed public bootstrap/component/update settings and trust key;
the key verified both current signed manifests. Assets, 573 Swift tests, app/DMG packaging,
strict ad-hoc signature, mounted bundle identity/version/build/arm64 and image integrity passed.
The unified internal publisher returned both `DESKTOP_INTERNAL_RELEASE_AND_WEBSITE_SYNC_OK`
and `DESKTOP_INTERNAL_APP_UPDATE_SYNC_OK`.

Public package: https://mrlgs.net/desktop/apps/0.2.34/Hermes-Go-Desktop-0.2.34-dev.dmg .
Both that URL and its compatible `.dmg` alias were downloaded in full and verified:
3,611,681 bytes; SHA-256 `ffb29645613c6c235d824317690986fbb18174c6a3bd97ba64aad857fb6be6c9`.
Both app indexes and the website release API report 0.2.34 with the same source/hash/size.
The signed managed-component indexes remain byte-identical at 0.4.12. No user-installed app
or local service was replaced or restarted. This is temporary-signing internal distribution,
not Apple notarization or physical Mac upgrade acceptance. Validate HG-234 and HG-235 on this version.


### 2026-10-24 — Desktop 0.2.35 internal publication

Owner-approved **0.2.35/build 38** was built from clean main
`6de547e1071b343a307fb0d79756b53dafcbcab0` after PR #636 merged. All PR/main checks passed before publication.
It adds independent cloud/Desktop/local-Hermes status sections, a concrete overview conclusion,
the global sidebar account entry and responsive onboarding beside that sidebar.

The build retained the existing public bootstrap/component/update configuration and trust key.
Assets, 586 Swift tests, app/DMG packaging, strict ad-hoc signature, mounted bundle identity,
version/build/arm64 and image integrity passed. Native fixtures covered light/dark, 980 pt windows,
signed-out/expired/repair states, account management and narrow onboarding. The unified publisher
returned both `DESKTOP_INTERNAL_RELEASE_AND_WEBSITE_SYNC_OK` and
`DESKTOP_INTERNAL_APP_UPDATE_SYNC_OK`.

Public package: https://mrlgs.net/desktop/apps/0.2.35/Hermes-Go-Desktop-0.2.35-dev.dmg .
Both this URL and its compatible `.dmg` alias were downloaded in full and match
3,694,300 bytes; SHA-256 `ccb22051b8b333c1e0fff901344fb6dc7b83221aedaf60bd56df0951cab8cf1e`. Website and app-update discovery report
0.2.35 with the same source/hash/size; the app index remains `no-store`. Signed managed-component
indexes are byte-identical at 0.4.12. No installed user app or local service was replaced or
restarted. This is temporary-signing internal distribution; Apple notarization and physical
upgrade/live-login/task-data-preservation acceptance have not been performed.


### Gateway 0.4.38 release preparation — 2026-10-28 (authorized)

The owner requested publication of the WebApp login-device fix after PR #685 merged.
This release allocates Gateway 0.4.38 and includes the additive Desktop browser-installation
revocation endpoint and capability. Existing phone and Web Cookie/CSRF routes are preserved.
Database schema, protocol versions, minimum clients and rollout flags remain unchanged.
Desktop already displays browser records with capability-gated revocation; Android and Web
need no client update. No Connector, Desktop, Web or upstream Hermes publication is part of this run.
Production execution and independent identity/readiness/capability verification are recorded
separately after the standard routine release commits.

### Gateway 0.4.38 browser-installation edge route

The Desktop browser-login revocation endpoint added by #685 also requires the anchored
`^/v2/browser-installations/[0-9a-f-]{36}$` route in the existing identity-Web Nginx include.
Fresh identity-Web installations render it automatically. For an existing production site,
back up the protected include, verify it matches the reviewed prior bytes, and append only
this location with the same proxy directives as the existing installation UUID route.
Preserve all existing locations (including later account-deletion additions) and the main
site file. Atomically replace the include, run `nginx -t`, then reload; restore the exact
backup on validation or reload failure. Do not rerun the one-time identity-Web rollout.

Publish Gateway with the normal R5-F1 candidate/switch gate. Verify public capabilities
report `accountAuth.browserInstallationRevocation: true` and an unauthenticated DELETE to
a synthetic browser-installation UUID returns the Gateway's structured 401 response,
matching the direct loopback response. This smoke test never revokes a real installation.
Account-authenticated phone/Web session revocation remains covered by Gateway integration
tests; interactive Desktop confirmation with a real account is a separate device check.
No client package, account flag, database schema or minimum client version changes here.

### Gateway 0.4.38 production receipt — 2026-10-28

The owner-authorized Gateway-only publication is complete. Version PR #690 and edge-route
PR #691 passed their PR and resulting main checks. The immutable release uses main commit
`df14d103e37711f705d6db0f3e13bf4fb180f218` and GitHub Actions run `40632741472`.
Both archives were verified locally and again on the production host:

- Gateway archive SHA-256: `843680fa73cbdca0a3ef10b86a5a986381e485b98860165b12119d5a9a7b3230`.
- Operator archive SHA-256: `9f9a10c011ab817a4dc1d6fc43eb53504992cb11c4b57f62652a0fdcb8794095`.
- Containerd image identity: `sha256:693b288777100f91d3dc2227b02f1ce52cf26c072532a724600ea9621c93fcb9`.

The existing identity-Web include received only the browser-installation UUID location under
the deployment lock, with an exact prior-hash check and backup. Nginx validation/reload passed;
the main site file remained byte-identical. Routine production release run
`a278731f-fa8a-4dd6-aece-90830ba5c049` committed from blue to green, after candidate verification,
public Connector/REST/WebSocket smoke and the observation window. `current` is
`releases/0.4.38-df14d103e377`; `previous` retains `releases/0.4.37-ba096688b82a` for rollback.

Post-publication checks confirmed exact clean source identity, readiness (config/database/
migrations/PostgreSQL), public `server.version: 0.4.38` and
`accountAuth.browserInstallationRevocation: true`. An unauthenticated DELETE to a synthetic
browser UUID returned HTTP 401 / `HR-AUTH-003` through both public and loopback routes; error
fields matched after excluding per-request correlation IDs. No real installation was revoked.
Schema 20, protocol versions and minimum clients remained unchanged. No Desktop, Connector,
Web or Android package, or upstream Hermes installation, was published or upgraded.

Validation: build passed; 67 focused rollout/release tests passed, with the route regression
failing before the fix. Local protocol, Connector, Gateway and release-server suites passed
(with their usual skipped environment-dependent cases). Script baseline: 442 passed, one
skipped, two previously reproduced macOS legacy-recovery decrypt failures; Linux PR/main CI
and OCI image smoke passed. Interactive Desktop email confirmation and revocation with a real
account remain device acceptance checks, not claimed by this production smoke.

### HG-240 release preparation — 2026-10-28 (authorized)

The owner requested merge and publication of HG-240. Go PR #694 passed its PR gates and
merged as `4cd0ee05fe1a`; the complete main gate must pass before publication. Gateway
0.4.39 adds the `instance-model-preferences` browser capability and exact preference
forwarding with server-side owner enforcement. Schema 20, protocol versions, minimum clients
and existing flags remain unchanged; use the routine production candidate/switch/smoke gate.
Publish Gateway before the Web bundle and Android 0.1.185 through their existing gates.

The companion Hermes PR, NousResearch/hermes-agent#145969, is open for review. The current
account has READ permission on that repository, so its merge/release remains with upstream.
Go publication alone does not activate instance sync on older Hermes; clients keep the
explicit independent mode. Do not mark HG-240 development complete or verified on that basis.

The pre-release monitor found stale off-host recovery evidence. With separate owner
authorization, the existing Mac mini recovery command completed generation
`20261027T192108272Z-3e00f7d07ee4` after starting its stopped Docker daemon. Production
monitoring then passed host, disk and fresh encrypted off-host backup checks at
`2026-10-28T09:45:41.211Z`; temporary recovery containers and runtime directories were absent.
No production database or public service was changed by that recovery. This section records
preparation and backup recovery, not publication success or installed-client acceptance.

### HG-240 Gateway and Web production receipt — 2026-10-28

Feature PR #694 and version PR #695 passed every PR and resulting main check
(`MERGED_GREEN`). Publication uses clean main source
`f5ec5dd203f72387c5a585719571f3636909e3d4`; the official Gateway OCI run is
[`40668932688`](https://github.com/guoshengliang-coder/hermes-remote/actions/runs/40668932688).
Gateway/operator archives were verified both locally and on the production host:

- Gateway archive SHA-256: `e18f4c926fe00b18387b8757c3584a26e73dee2180ee73783b94cf7392644396`.
- Operator archive SHA-256: `6b23c8fcdb52f9f01bc5df93f2b5b3abcb43ae136f6d715de4d6c61704b0d3b0`.
- Containerd identity: `sha256:9ad9061327d1134b48f62df44100e56a9d7191da82d97e265e946be8aea8501a`.

Routine production run `fa640221-91b4-4e78-a55f-1151f95fe339` committed Gateway **0.4.39**
to blue after candidate identity/readiness, Connector/REST/WebSocket smoke, switch and observation
gates. `current` is `releases/0.4.39-f5ec5dd203f7`; `previous` retains
`releases/0.4.38-df14d103e377`. Independent authenticated loopback readback confirmed the exact
source, `sourceDirty: false` and ready config/database/migrations/PostgreSQL. Public capabilities
report 0.4.39 and `instance-model-preferences`. Post-switch host/disk/off-host-backup monitoring passed.
Schema 20, protocol versions, minimum clients and flags remain unchanged.

Web **0.1.1-f5ec5dd203f7** then passed the official publisher's typecheck, **100 files / 1018 tests**,
build, archive/per-file checks, immutable installation and atomic pointer switch. All **20** public
files were independently downloaded in full and compared byte-for-byte with that build. The previous
Web release is `0.1.1-ee6305a2abbd`. No Gateway restart was needed for the static switch.

Android **0.1.185** (code **186**) was prepared by the official release train and tagged at the same
source. The official [release run 40670940380](https://github.com/guoshengliang-coder/hermes-remote/actions/runs/40670940380)
passed the complete package/configuration/signature gate and published
[Hermes-Remote-0.1.185-debug.apk](https://mrlgs.net/releases/Hermes-Remote-0.1.185-debug.apk).
An independent full public download verified **37,048,784 bytes**, SHA-256
`7a74f0a0274f3d3e9d52b54ec28fb7876b1430a7231cfd979931e89ea560b7aa`.
The current index, source commit, three release notes, package `com.hermes.remote`, code/name,
minimum SDK 26 and canonical signing certificate all matched. Android SDK 37 `aapt` and `apksigner`
independently verified the downloaded package and its V2 signature. Both historical unversioned
APK URLs returned 404. No local development APK was distributed or installed on a user device.

The complete local publication evidence is retained in the repository Git common directory as
`hg240-publication-receipt-f5ec5dd203f7.json`, SHA-256
`d0d778ef9a4c347394409df25371279e33f88bd74452b871b271785097205077`.
The Hermes GO release-candidate query returned one complete empty page, so no other item was
advanced by this publication. Hermes upstream PR #145969 remains open with the current account
holding READ permission. HG-240 remains in progress: this Go-side release does not establish
installed three-client sync, and unsupported Hermes retains explicit independent mode. Real
multi-client/device acceptance is outstanding; this host has L1 only, no attached device or emulator.


### HG-244 release preparation — 2026-10-29 (authorized)

Publish Gateway 0.4.40 before Connector 0.1.19 (component channel 0.4.15), Android 0.1.187, Desktop 0.2.50/build 53 and the Web bundle. The source is the clean main containing PR #701 and the release allocation. Schema 20, minimum clients and existing production flags remain unchanged. Run the normal candidate/switch/public-smoke/observation gate; retain the previous slot and Web release for rollback. Android uses the official CI release train; Desktop keeps the established ad-hoc internal channel. Signed components contain Node and Connector only.

Transport isolation remains disabled on both ends during this publication. The existing /v2/connect route was updated under the production deployment lock from send=15s/read=75s to send=75s/read=75s; nginx validation, reload and effective-configuration readback passed, with the exact prior include retained for rollback. Before separately authorized per-Mac enablement, recheck these effective budgets and verify all running versions and permissions. Follow HG_244_CONGESTION.md for rollout, rollback and outstanding physical-network acceptance. Generated release receipts and public artifact hashes establish publication; source tests and version allocation alone do not.

### HG-245 external read roots — Connector 0.1.20, component channel 0.4.16, 2026-10-29 (authorized)

Source is clean main `c2647e85f50bf59b3c02a85c201a93cab205e199` (PR #708 merged with all PR/main checks green; Connector version allocation commit included). The GitHub "Desktop signed component candidate" workflow could not sign: its `desktop-release` environment has the key id/public key variables but no `DESKTOP_RELEASE_SIGNING_PRIVATE_KEY` secret (all three historical runs failed, including two earlier the same day), so signing used the owner-authorized reuse of the existing trusted local key exception on the Mac, same basis as HG-237 — no key material was generated, copied or uploaded.

Build and full tests ran on the Mac mini in `~/.hermes-go-releases/hg245-20261029/` following the HG-232 layout (source worktree, `desktop-pair/`, component archives). The M4→GitHub link was flaky that day, so the source reached the Mac as a `git bundle` from the workstation instead of a clone. Full suite: protocol 27, Connector 176, gateway 235 pass + 32 skips, release-server 41, scripts 444 pass + 1 skip — **0 failures** (the two legacy-recovery failures seen on a MacBook are environment-specific; they pass on the Mac mini with openssl@3).

Publication reused the established component-channel machinery and added one operational fact worth keeping: desktop component files are served through **exact per-file nginx locations** in `/etc/hermes-go/desktop-release-routes.conf` on the edge host — pre-staging files under `/srv/hermes-desktop-components/<version>/` (root-owned 0644) is not enough; each file also needs its `location = /desktop/components/<version>/<file>` block, `nginx -t`, and a reload before the publisher's public readback can pass. POST to the immutable routes stays 403. The publisher ran from a clean `HEAD == origin/main` worktree in protected pre-staged components-only mode (`DESKTOP_RELEASE_COMPONENTS_ONLY=1`, `DESKTOP_RELEASE_PRESTAGED_PROTECTED=1`, `DESKTOP_RELEASE_REMOTE_COMPONENT_ROOT=/srv/hermes-desktop-components`, `DESKTOP_RELEASE_SSH_TARGET` and `DESKTOP_RELEASE_PUBLIC_ORIGIN=https://mrlgs.net`); note macOS publishes must pass a `/private/var`-canonicalized manifest path, otherwise the publisher rejects its own temp path. Tag `desktop-components-v0.4.16` pushed; the 0.4.15 index pair is retained for rollback. Public files under `https://mrlgs.net/desktop/components/0.4.16/`:

| File | Bytes | SHA-256 |
|---|---|---|
| `Hermes-Desktop-Components-0.4.16-arm64.manifest.json` | 2076 | `5da46a83bbd2f1f6ea5f43a88dc4d46c01a3553cc756dc1325877436ea4c86fb` |
| `Hermes-Component-connector-0.1.20-arm64.tar.gz` | 98393 | `51a1cd7c1756c609797ca8753f43ad91049f6a9a2b4c1b524efb674854c59c7c` |
| `Hermes-Component-node_runtime-22.23.2-arm64.tar.gz` | 36999103 | `325fc7bc1ef01f056316f8a8cca269528cc928a28b5f4221b75240b0a4815938` |

All three were re-downloaded from the public origin and byte-compared. The Mac mini Connector turned out to be the manual 0.1.2 dist whose service had not run since 2026-09-10 (the 0.1.19 in the item record never matched this Mac; the component channel had never been installed here). It was redeployed as the self-contained managed layout under `~/Library/Application Support/Hermes Remote/managed/0.4.16/` (connector-0.1.20 + node-22.23.2, launched via `bin/hermes-connector` with `HERMES_NODE_RUNTIME_ROOT`), a new `com.hermesremote.connector` LaunchAgent pointing at a managed run script that sources the existing `connector.env` (backed up first) plus `EXTRA_READ_ROOTS=/Volumes/TiPlus-1T`. Verification: process up, `Connected to gateway as mac-mini`, Hermes 0.21.3 contract compatible, relay-health reports the connector online, and no `EXTRA_READ_ROOTS entry unavailable` warning (volume baseline pinned, TiPlus-1T mounted). Rate limits and the original environment are unchanged; a replugged volume that changes device identity needs one Connector restart to re-pin. The acceptance standard's ~552 MB real-footage phone download, integrity check and preview remain user verification; publication and installation do not constitute acceptance.

### Desktop 0.2.51 internal publication — HG-245 allowlist, 2026-10-29 (authorized)

Desktop **0.2.51/build 54** was allocated in PR #711 and published through the established ad-hoc
internal channel from clean main `b9245879f674639c5bd0845c4d1ddb8175519d32` (which contains the
PR #710 `EXTRA_READ_ROOTS` allowlist). Gates before publication: assets consistency, **732 Swift
tests 0 failures**, app build, dev DMG packaging and `hdiutil verify`. The unified publisher
performed its own ad-hoc signature, bundle identity, version/build/arm64 verification and
source-commit gate; its first run failed transiently after the artifact install (public readback
path) and the retry succeeded, returning both `DESKTOP_INTERNAL_RELEASE_AND_WEBSITE_SYNC_OK` and
`DESKTOP_INTERNAL_APP_UPDATE_SYNC_OK`.

Public package: https://mrlgs.net/desktop/apps/0.2.51/Hermes-Go-Desktop-0.2.51-dev.dmg —
**4,265,454 bytes**, SHA-256 `48f5e316b5aaf1105182d40c8d6ad91977b0b45e1d0aa759ae90f8e1f5dc247e`,
independently re-downloaded from the public origin and byte-compared; the `.dmg` alias route and
both indexes (`internal-index.json`, `index.json`) report 0.2.51/54 from source `b9245879`.
This is temporary-signing internal distribution; notarization has not been performed. Effect:
managed connector reinstalls and repair now carry `EXTRA_READ_ROOTS` (validated verbatim), so the
external-volume attachment authorization survives managed updates on any Mac running 0.2.51+.
Desktop-app installation does not touch the running connector agent; the allowlist takes effect
on that Mac's next managed connector regeneration.


### HG-257 session operations — Gateway/Web/Connector, 2026-11-16 (authorized)

The owner authorized merge and publication in the original project conversation, then explicitly
confirmed the established temporary-signing convention and patch-version allocation. Feature
PR #750, version PR #751 and Android metadata PR #752 passed their PR and resulting main gates.
Runtime publication source is `ddc8a903c0000031bffa7d5c44096ed2afa6c0b6`, containing feature merge
`fbf9e8695dc453fe5b3459c18173e7123ed77a56`. No upstream Hermes source or production session database
was modified. Schema, protocol/minimum clients and existing account/rollout flags remain unchanged.

Gateway **0.4.42** used matching Gateway/operator artifacts from successful main OCI run
`43783116785`, verified locally and after transfer, and the fresh extracted operator entrypoint.
Native `production-release.mjs --operation deploy` committed run
`6c8adee9-10d4-4314-85ae-045bc17e64da`, active **green**, previous **blue**;
rollback point is `releases/0.4.41-78cc1585bb58`. Public capabilities report 0.4.42 and
`session-archive-rpc`. Web was published afterwards with the official package/test/atomic-switch
script: **0.1.1-ddc8a903c000**, previous `0.1.1-e96b4a29bf1f`; all **20** manifest-listed public
files were independently downloaded and checked for exact size and SHA-256.

Connector **0.1.21** is distributed through signed component channel **0.4.17**, containing only
Node 22.23.2 and Connector. The current-public-key match was verified; signing reused the existing
trusted local key under the owner's explicit single-publication exception because the protected
GitHub environment still has no private-key secret. No key was generated, rotated, copied or
exported. Exact immutable nginx routes were added with a backup, `nginx -t` and reload before the
official protected-prestaged components-only publisher switched the index and pushed
`desktop-components-v0.4.17`. Full public downloads passed independent signature, content,
size/hash and Connector BUILD-IDENTITY source checks. Component 0.4.16 remains the rollback index;
the legacy Desktop release index was not changed. No Desktop app/DMG code changed or was published.

| Public component file under `/desktop/components/0.4.17/` | Bytes | SHA-256 |
|---|---:|---|
| `Hermes-Component-connector-0.1.21-arm64.tar.gz` | 101667 | `fa1f6c6563146abf4aca33872b054bad75b05927838fdeeb24ea1f289671d676` |
| `Hermes-Component-node_runtime-22.23.2-arm64.tar.gz` | 36999073 | `0f334f49062e2f2176fbf7cd3395b772fc3fa03828e25fa67369664dd36d4c18` |

Publication does not install the Connector on every Mac or the APK on a phone. The matching
Connector and Android client must be updated before accepting the full fix. L1 tests passed;
no L2 device was attached and L3 was not run. Real browser/phone-to-Mac production end-to-end,
Basic Auth Console ticket integration and external-client concurrency remain acceptance work.
Official active-session deletion and Console title-syntax restrictions remain. Legacy writes
are not atomic CAS; unknown write outcomes require read-only refresh and are never replayed.


Android **0.1.200/code 201** was published by official workflow `43785681706`, attempt 2,
from the same runtime source. Attempt 1 stopped before publication on one of 3,032 tests:
`DoubaoVoiceSessionTest.deniedMicrophone_neverAnnouncesCaptureStarted` waits for the first
arbitrary event while a 200ms endpoint timeout can emit Degraded before the eventual Failed
callback. Previous same-source gates passed; one permitted full rerun passed without removing
or weakening a test. The first failure remains in the publication evidence.
Public `https://mrlgs.net/releases/Hermes-Remote-0.1.200-debug.apk` is **37,426,131 bytes**,
SHA-256 `ec383c761288de2badd436b0947c8c7efb9847abdbb17b3320549ad415427e48`.
Independent full download, apksigner verification and aapt identity checks passed for
`com.hermes.remote`, version 0.1.200/201 and the canonical debug certificate
`06c18dfc4a852330654c2da040a578bccab13b71dde4ac962bb9bc2271dd32c5`.
Both historical unversioned APK URLs return 404; no local development APK was distributed.

All four required artifacts were verified before HG-257 was submitted to **pending verification**
through release batch `39ca13ddf45eeed16ef512f06e326d84bb46c4e61252394a17c68918fa086bb1`.
The full candidate page contained only HG-257 plus existing no-release exclusions HG-216/HG-160;
neither exclusion's state was changed. Publication receipt SHA-256:
`98b64e0e49badc7af24d3ca815c360627b3b1c432701045470bf358abc00da95`.
The receipt is retained in the repository Git common directory as
`hg257-publication-receipt-ddc8a903.json`. This records publication and handover, not acceptance.

### HG-292 · Transcript links (source only, default off)

See [activation on go.mrlgs.net/s/, shared website TLS, persistent volume, rollback and retention gates](TRANSCRIPT_LINKS.md).
The optional templates are separate from the live edge configuration. No deployment is implied.
