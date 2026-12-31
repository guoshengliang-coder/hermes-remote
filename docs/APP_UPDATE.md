# Hermes Remote app updates

This is the authority for the internal Android update channel and the HTTPS version repository.

## Security and architecture

The update service and Gateway share the `mrlgs.net:443` Nginx edge and remain separate upstreams. Android constructs a new,
minimal OkHttpClient for the index request; it has no Gateway cookie jar, authenticator, interceptor,
or token. Only HTTPS URLs on `mrlgs.net` (default/443), `com.hermes.remote`, channel `internal`, and the
certificate digest defined once in `android/app/build.gradle.kts` are accepted. Beta and future stable
application IDs/channels cannot install into internal.

`release-server` is a Node HTTPS listener with no runtime dependency. It reads, but never generates,
the data-root `index.json`; only filenames registered there are served. `/health` and `/ping` support
GET/HEAD, `/releases/index.json` is `no-store`, registered APKs are immutable, byte ranges support
resumable downloads, and `/` redirects to the latest versioned APK. Every APK response carries a
strong `ETag` equal to the manifest SHA-256 and a `Last-Modified` date from `publishedAt`; `If-Match`
fails closed with 412 when the validator differs, and a stale `If-Range` is answered with the full
entity instead of a 206 that would splice two builds. Without those validators Android's
DownloadManager refused to resume (`ERROR_CANNOT_RESUME`), which is the failure HG-223 reported.
Traversal and arbitrary-file reads fail closed. TLS is mandatory through `TLS_CERT`, `TLS_KEY`,
`RELEASE_DATA_ROOT`, `HOST` (production `127.0.0.1`), and `PORT` (production `9443`).

## Manifest schema

The root requires `schemaVersion` (currently 1), `channel`, `latestVersionCode`, ISO-8601 `generatedAt`,
and `versions`. Every version requires `versionName`, positive integer `versionCode`, `applicationId`,
`channel`, ISO-8601 `publishedAt`, basename `fileName`, HTTPS `downloadUrl`, positive `sizeBytes`,
64-hex `sha256`, 64-hex `certificateSha256`, positive `minSdk`, string-array `releaseNotes`, and
`sourceCommit`. Missing or invalid required fields reject the whole index. Dates must use canonical UTC
`Z`. The server caps the index at 1 MiB and 100 versions; each release has at most 20 non-empty notes,
each at most 500 characters and free of control characters.

## Client state machine

Opening the page independently starts an index check and resumes any persisted task. The task moves
through enqueuing → waiting/paused → downloading(progress) → verifying → installable, cancelling, or
failed. Failure exposes a stage-specific retry/recovery action.

Downloads run in `UpdateDownloadEngine` behind a foreground `dataSync` service, not in Android's
DownloadManager (HG-223). The engine splits the APK into four contiguous ranges, requests up to 4 MiB per
HTTP call with `Range` and `If-Range`, and writes each chunk at its absolute offset in
`<file>.part`. A chunk is fsynced before its offset is journaled, so at most one in-flight chunk
per worker can be lost (up to 16 MiB across four workers); a checkpoint never counts bytes that are
not on disk. Larger requests reduce HTTP round trips, fsyncs and synchronous journal writes without
buffering the whole chunk in memory (each worker still writes through a 64 KiB buffer). Parallel ranges reduce the
single-stream stall that made a 32 MB APK slow over the Hong Kong link.

The page polls the engine's live snapshot every 300 ms, including bytes received before a chunk is
committed. Snapshot reads use only the atomic record and memory telemetry; they never acquire the
engine's journal monitor, so a synchronous preference write cannot block the page's main thread.
The live total stays separate from the resume journal and cannot rewind when another
worker commits or retries its range. Speed is three-second moving goodput using a monotonic clock;
it excludes restored bytes, decays to zero on stalls, and resets on pause, source restart or a new
attempt. Waiting/paused/failed snapshots expose only committed bytes and no speed. A restart may
therefore legitimately show fewer bytes than the previous live display. Notifications retain their
one-second refresh limit. Size, ETag, Content-Range, final SHA-256 and APK identity checks remain required.

Leaving the page, backgrounding the app, a network drop, or process death only pauses the task: the
service resumes from the committed offsets, and the journal (selected version, ETag, size, per-range
progress) lives in private SharedPreferences. A permanently failed task keeps its `.part` file and
exposes "继续下载"; cancellation deletes the journal, the partial file, and the residual APK, and owns
the task slot until that cleanup finished. An origin that starts serving different bytes for the same
URL restarts the transfer once rather than splicing builds. If a pre-0.1.180 install left a
DownloadManager job behind, the engine removes that job the first time it restores state.

Only the manifest's `latestVersionCode` is offered for download/install. History is collapsed and
read-only. An offline restored task remains usable, but once a successful check discovers a higher
latest code, the old task is marked superseded and installation/retry are blocked until it is deleted.

Before installation, the client checks URL policy, byte length, SHA-256, archive application ID,
manifest version code/name, and the sole APK signer certificate SHA-256. The `.part` file is renamed
to the versioned APK name only after the engine has every byte; verification runs on that file. Any mismatch is terminal and
does not open an installer. On Android 8+, missing unknown-source permission opens the per-app settings
page; the user can return and press install again. Installation uses a FileProvider content URI and the
system installer, and always requires user confirmation. Older versions remain visible with “in-place
downgrade is not supported.”

## Publishing

Before dependency installation or compilation, `android-release.yml` runs
`node scripts/release-preflight.mjs android`. It receives only boolean presence flags for the five
required release inputs; credential values remain on the existing signing/deployment steps. It
validates the checked-out version and release description, fetches only the public release index
(no credentials or redirects, 15-second deadline, 1 MiB maximum), and refuses an invalid/unavailable
index, a full catalog, an existing version name/code, or a non-increasing code with `HR-RELEASE-008`.
This is an early rejection check, not publication approval: the complete package gate, current-main
checks and the server's transactional conflict checks still run. Concurrent publication can still
race this read-only check, and `main` advancing during a build still blocks publication.

`merge-when-green.mjs` prints `GATE_TIMING` JSON for `pr_checks` and `main_checks`;
`android-release-train.mjs publish` prints it for `android_publish`. `elapsedMs` includes API/probe
latency, polling and confirmation waits; `state` is the original success/failure/timeout/none verdict.
It measures the caller's wait, not runner CPU time or preparation before the script was started.
The workflow's step timestamps remain the source for build/upload timings. No release was run merely
to measure this change. See `GITHUB_FLOW_AUDIT.md` for the baseline and follow-up decisions.

> **A version number allocated on a feature branch is a version number that can be lost.** See
> *Incident: 0.1.97 was allocated twice and published never* below before bumping anything.

The steps below are chained by `scripts/android-release-train.mjs`; run it rather than the steps by
hand. `prepare --notes-file <notes> --summary "<README entry>"`, from a fresh, clean worktree at
`origin/main`, allocates the version, runs credential-free Android unit tests and lint (which compile
the app), opens the release PR and merges it through `scripts/merge-when-green.mjs --allow-red`.
It then stops. **Preparation produces no APK and does not satisfy the distribution package gate.**
Do not copy `android/missiongo.properties`, read `environment.md`, or provision feedback credentials
to make local preparation pass. Set `ANDROID_HOME` to the local SDK when the new worktree has no
`android/local.properties`.

`publish <version>` is the separate, owner-authorized publish gate. It refuses unless `origin/main`
carries exactly that version and release file and no `android-v<version>` tag exists yet, then pushes
the tag and waits for `android-release.yml`. That trusted CI workflow supplies the existing repository
secrets, runs **the complete package gate**, publishes and verifies the public APK. A green release
PR alone never approves a distributable package. If CI is unavailable or its configuration check
fails, fix that path; do not weaken feedback validation or substitute a local development APK.
Publish each version through one path only — android-v0.1.139 failed with `version conflict` because
its tag was pushed after the same version had already been uploaded another way.

1. The integration agent bumps `appVersionName` and `appVersionCode`, updates `android/README.md`, and
   adds `android/releases/<version>.json` containing only channel and release notes. Do this with
   `node scripts/bump-android-release.mjs --notes-file <notes> --summary "<README entry>"`, which
   writes all three and fails closed on the two ways this went wrong by hand: allocating from a tree
   that is not the current `origin/main`, and reusing a number an existing release file or `origin`
   tag already carries. It validates the notes against `release-server/src/schema.mjs` at allocation
   time rather than at upload. It deliberately does not commit, tag, build, or publish.
2. Merge the release PR through the reviewed merge gate and confirm the resulting `main` checks.
   The normal official build/publish path is the CI workflow triggered by the owner-authorized
   `android-release-train.mjs publish <version>`. Developer Macs do not need MissionGo credentials.
   `scripts/publish-android-apk.sh` remains the CI publisher; it requires a clean isolated worktree at
   current `origin/main` and the existing SSH configuration. Do not run a second publishing path for
   the same version or copy credentials into a task worktree.
3. The workflow runs `package-debug-apk.sh` and supplies its atomically written JSON gate output to
   the publisher. The package gate always checks MissionGo configuration **before** tests/compilation,
   using the actual Gradle inputs without reusing the configuration cache. Missing configuration or
   build prerequisites fail with `HR-RELEASE-005`; use the CI release build or repair its inputs.
   `APK_REQUIRE_MISSIONGO_CONFIG=0` is rejected. The final generated-BuildConfig/dex check remains
   mandatory (`HR-RELEASE-006`), and only after it passes is `missionGoConfigured: true` recorded.
   The exact Gradle values used by the build must contain both the feedback endpoint and SDK token;
   the gate records only a boolean proof, never either secret, and the publisher rejects a supplied
   gate without that proof.
   Android distribution also requires four Firebase Android client values for `com.hermes.remote`.
   Configure `HERMES_FCM_API_KEY`, `HERMES_FCM_APP_ID`, `HERMES_FCM_PROJECT_ID` and
   `HERMES_FCM_SENDER_ID` as production environment secrets. Never use the Gateway service account.
   Missing secrets fail preflight (`HR-RELEASE-008`). Only the build step receives values.
   Gradle checks presence and `scripts/lib/apk_push.py` checks the generated constants against the
   actual BuildConfig fields in the signed APK with SDK dexdump (`HR-RELEASE-010`). Publication
   requires `fcmConfigured: true`. This proof covers packaging only. Run the FCM device checks in
   `DEVICE_TESTING.md` to verify registration and delivery.
   The gate reads `minSdk` from the built APK with `aapt` together with package/version/signature data;
   publication metadata must consume that measured value and must never hard-code it. The publisher
   uploads the APK, metadata, and the reviewed `deploy/publish-release.mjs` plus its schema from the
   same clean `origin/main` commit, then executes that temporary copy remotely. It must not trust an
   independently deployed server-side publisher that may lag the tested source.
4. A bounded Linux `flock` covers the full remote transaction; the kernel releases it when a publisher
   exits or crashes. While holding that fence, the official CLI may clear a directory lock left by the
   prior crashed process. The Node layer never guesses that a lock is stale or steals it: it fails
   closed, records an unguessable owner token, and prevents an old owner from releasing a successor's
   lock. Temporary data and the parent directory are fsynced, and the prior legal index is replaced
   atomically through a temporary `index.json.prev`. Only a complete entry with every field equal is
   idempotent. `publishedAt` is the Git HEAD commit timestamp in UTC, making retries deterministic.
5. The publisher downloads the complete public versioned APK and verifies HTTP, size, and SHA-256,
   then checks the public index entry/latest value. Only the printed versioned URL is deliverable.

## Automatic publishing from GitHub

Owner-approved exception (2026-11-05): an exact three-file version-only PR targeting `main` may skip
its Android unit-test and lint jobs only after trusted BASE-loaded validation and confirmation of
successful main CI at that BASE SHA. Unavailable or uncertain evidence retains full checks.
Main push checks, local `prepare`, the official package gate and publication authorization remain
unchanged. See [ANDROID_RELEASE_METADATA_PLAN.md](ANDROID_RELEASE_METADATA_PLAN.md) for the boundary.

The repository includes `.github/workflows/android-release.yml`. Normal pushes and pull requests run
unit tests, lint, and source compilation without any signing or deployment secret; they deliberately do
not package an APK. Publishing runs when a tag named `android-v<appVersionName>` is pushed, or when the workflow
is manually dispatched from `main`. The job uses the `production` environment and a concurrency lock,
so configure a required reviewer for that environment in GitHub Settings → Environments when the
repository plan supports environment reviewers. The workflow then performs the protocol tests, provisions the canonical debug key,
runs the package gate, publishes through the existing SSH publisher, and verifies the public APK and
`index.json`. A tag whose version does not match `android/app/build.gradle.kts` or whose commit is not
the current `origin/main` is rejected. Even without reviewer protection, the deliberate version tag,
main-commit check, clean-worktree check, and public hash/index verification remain mandatory gates.

Third-party Actions are pinned to full commit SHAs. Release secrets are scoped only to the trusted
shell steps that consume them, rather than the whole job. The signing step writes the debug key,
produces an atomic package-gate JSON, and removes the key with a shell trap. A separate deployment step
creates only the SSH key, publishes by consuming that existing gate through `APK_RELEASE_GATE_FILE`,
then removes the SSH files and gate with its own trap. Signing and deployment credentials therefore
never coexist on disk, and third-party post-job actions run only after both are gone. Configure these
repository secrets once (never commit their values):

- `HERMES_DEBUG_KEYSTORE_BASE64`: base64 of the shared `~/.android/debug.keystore` (password remains
  `android`).
- `HERMES_FCM_API_KEY`, `HERMES_FCM_APP_ID`, `HERMES_FCM_PROJECT_ID`, `HERMES_FCM_SENDER_ID` in the production environment, as described in the package gate above.
- `MISSIONGO_ENDPOINT`: the production feedback service origin compiled into the released APK.
- `MISSIONGO_SDK_TOKEN`: the Android SDK token compiled into the released APK.
- `RELEASE_SSH_PRIVATE_KEY`: the deployment key allowed to log in as `kkk@mrlgs.net`.
- `RELEASE_SSH_KNOWN_HOSTS`: the pinned `mrlgs.net` SSH host key line(s).

After a release commit is pushed, create and push the matching tag, for example
`git tag android-v0.1.23 && git push origin android-v0.1.23`; GitHub then handles the build, upload,
index update, and public verification after the production approval. This automation publishes only
the Android update artifact; Gateway/Connector service deployment remains an explicit server operation.

## Incident: 0.1.121 published before its final notes merged (2026-09-12)

A manual workflow run published 0.1.121 from `395ae11` while the release-note PR was still pending.
The immutable public entry therefore contains only the feedback-restoration note. Its APK is valid
(31,438,496 bytes, SHA-256 `470750b8dc3f9e34c5928d3325654836b8fb1dc843c817971314f903e3778eba`).
L2 verification on vivo V2166BA and HONOR CLK-AN00 confirmed the restored row and version; vivo
V2166BA also opened the full MissionGo editor. Only the metadata race was wrong. The repository's
`android/releases/0.1.121.json` must mirror that public entry rather than claim that an immutable
record was changed later.

Two shipped changes still needed a public note: HG-29 reclaimed-session recovery (already present in
0.1.120) and the model-selector waiting-indicator correction (present in 0.1.121). Do not rerun or
tag 0.1.121 to repair prose: a same-version entry with a different source commit or release-note
list is a conflict by design.

**Discharged by 0.1.124** (2026-09-13). Both notes are in `android/releases/0.1.124.json`, each
saying which version it actually shipped in. Nothing is outstanding here — a later release that
repeats them would be telling users about a change they received weeks ago.

`scripts/bootstrap-release-server.sh` creates `/opt/hermes-release-server`, `/srv/hermes-releases`, a
legal empty index, TLS directory, environment, and systemd unit. Test locally with
`SYSTEM_ROOT=$(mktemp -d) scripts/bootstrap-release-server.sh`. Import 0.1.14–0.1.16 by passing each
APK/metadata pair to `scripts/import-android-release-history.sh`; it uses the same `publishRelease`
validation and transaction. SSH authentication remains external and no script contains a password.

`scripts/deploy-edge-router.sh` installs and validates Nginx, moves the release server to loopback 9443,
and claims public 443 only after both upstreams pass health checks. It restores the previous release
environment and service if activation fails.

Replace the old combined Hermes Certbot hook with `deploy/certbot-hermes-services-hook.sh.template`,
but retain the derper hook. It atomically copies the `mrlgs.net` files into `/etc/hermes-remote/tls`
as `root:hermes-remote`, `/etc/hermes-release-server/tls` as `root:kkk`, and the Nginx edge certificate
as `root:root`. It verifies both upstream restarts and reloads Nginx. Services never read the live
Certbot private key. The unit fixes `ReadOnlyPaths=/srv/hermes-releases` and enforces
`UMask=0077`, restricted address families, and native syscall architecture.

## Incident: 0.1.97 was allocated twice and published never (2026-09-05)

The public index goes 0.1.96 (code 97) → 0.1.98 (code 99). Nothing was ever published as code 98.
What the user saw was a hole in 版本记录; what actually happened is worse, and it is worth stating
exactly because the rule that would have prevented it already existed and was simply not followed.

Evidence:

- `f0518d9` (09-05 18:58 +0800) bumped 0.1.95 → **0.1.96** / code 97. Published 11:05:53Z. Fine.
- `b34704e` (09-05 20:34 +0800), on the diagnostics branch, bumped 0.1.96 → **0.1.97** / code 98.
- `62707e8` (09-05 20:42 +0800), on the remote-source-identity branch, bumped 0.1.96 → **0.1.97**
  / code 98 as well — eight minutes later, in parallel, from the same base.
- Merging the two conflicted on `android/app/build.gradle.kts`. The conflict was resolved by moving
  straight to **0.1.98** / code 99, which published at 13:16:15Z from `b2b8906`.

So 0.1.97 was never built and never served — there is no missing index entry to restore, and no APK
to back-fill. **The thing that was actually lost is its release notes.** `android/releases/0.1.97.json`
still exists and still describes real, shipped work (per-session diagnostic-log filtering and sharing,
`c9572b2`, which is an ancestor of `android-v0.1.98`): that feature reached every user inside 0.1.98,
and no release note in any version has ever mentioned it. Nobody was told the feature exists.

Root cause: **two feature branches each allocated a version number.** `AGENTS.md` already reserves the
bump for the integration agent, after all Android changes for that package are integrated, precisely
so that a number cannot be claimed twice. Grepping for the current version before bumping — the earlier
lesson from the 0.1.95 collision — does not help here: both branches grepped correctly and both saw
0.1.96. Only serializing the bump behind integration does.

Two obligations follow, and neither is optional:

- **A superseded bump orphans its notes file.** When conflict resolution moves a release to a higher
  number, the notes of the number being dropped must be folded into the surviving release's notes.
  `android/releases/0.1.97.json` was the outstanding case: its three entries describe work that
  shipped undocumented. **Discharged by 0.1.124** (2026-09-13), which carries the per-session
  diagnostic-log filtering and sharing notes and says they took effect in 0.1.98. Do not absorb them
  again.
- **Nothing currently detects this.** The publisher verifies the entry it just wrote; it never asks
  whether some earlier `android/releases/*.json` never made it into the index. A pre-publish check
  comparing local notes files against the public index would have flagged 0.1.97 the moment 0.1.98
  went out. Not implemented — decide before the next release whether a hole should block a publish.

## Verification and recovery

Run `npm run build`, `npm test`, Android unit tests, and `git diff --check`. For a distributed APK run
the full package gate. After authorized deployment, check GET/HEAD health, index, APK length/type, the
versioned download hash, and confirm arbitrary/traversal paths return 404.

The active index is capped at 100 versions. The publisher warns when 10 or fewer slots remain and fails
closed before mutating the data root when the next release would exceed the cap. It never silently
removes a registered APK. Retention is an explicit operator decision: archive the metadata and artifact,
remove only a reviewed non-current entry through a dedicated maintenance change, validate the resulting
index, and preserve rollback data before publishing again.

### Retiring old releases

```bash
scripts/retire-android-releases.sh --keep 10 --dry-run   # prints what would go
scripts/retire-android-releases.sh --keep 10
```

Keeps the newest `--keep` entries and retires the rest. It runs under the same guards as the
publisher — allow-listed host and data root, clean worktree, `HEAD == origin/main` — and executes
`deploy/publish-release.mjs --retire` from that commit rather than the copy installed on the
server, for the same reason publishing does.

**Nothing is deleted.** A retired APK is renamed into `$RELEASE_DATA_ROOT/archive`, off the served
path but still on disk; the prior index is left in `index.json.prev`; and the release notes for
every version live in `android/releases/<version>.json` in this repository, permanently. To bring
one back, move the file out of `archive/` and re-run the idempotent publisher — never hand-edit the
index.

The index is written before the files move, so a client reading mid-operation sees a valid index
whose every entry still resolves. The reverse order would serve 404s. Afterwards the script checks
from the public URL, not from the box, that the surviving count is right and that every surviving
entry returns HTTP 200.

**What retiring costs a device.** `classifyVersion` matches each index entry against the installed
versionCode, so a phone whose version is no longer listed simply has no "current" row — higher
versions are still offered and the update path is unaffected. What it loses is "Export APK" for
those old rows, which only ever worked when the device had kept the file locally anyway (the client
keeps the newest five). Rolling a channel back does not depend on old entries either: the runbook
below re-publishes old code under a **new, higher** version.

`--keep 10` matches what the update page already surfaces — the newest ten render under the
recommended card and anything older sits behind a reveal.

Publication validates everything before replacing the index, so failures leave the prior index usable.
An APK rename followed by an index failure may leave an unreferenced file; it is not downloadable and
can be removed manually after comparing it with the current index. Never repair by hand-editing the
index: correct the input and rerun the idempotent publisher. Keep the previous data-root/index backup
for operator rollback. To restore, validate `index.json.prev`, copy it to a same-directory temporary,
fsync it, rename it to `index.json`, then fsync the directory; never edit it by hand. Android
intentionally will not overwrite-install an older version.

## Channel rollback (roll-forward runbook)

Android will not overwrite-install an older version, so a bad release is rolled back for the whole
channel by **re-publishing the old code under a new, higher version** — every device then "updates"
into the previous behavior through the normal channel. This is the primary rollback path; the
in-app APK export exists only for single-device emergencies (see the update page's rollback dialog).

Executed by the integration agent, from a clean isolated worktree:

1. Identify the last good release commit (`git log --oneline -- android` and the release notes in
   `android/README.md`). Do NOT reset or rewrite `main`.
2. Create a roll-forward branch from current `main`, then restore the Android sources of the good
   release into it: `git checkout <good-commit> -- android/app/src` (widen the pathspec if the
   regression spans Gradle files; leave version metadata and `android/releases/` alone).
3. Bump `appVersionName`/`appVersionCode` past the broken release as usual, write a release
   description in `android/releases/<version>.json` that names the restored version and the broken
   one, and add the matching `android/README.md` note.
4. Run the full package gate, merge to `main` after review, and publish with
   `./scripts/publish-android-apk.sh` from an isolated worktree — the standard flow; nothing about
   publication changes.
5. Verify `latestVersionCode` on the public index, then confirm on a device that the in-app
   updater installs the roll-forward build.

Keep the broken release registered in the index (clients already validated it; retention is a
separate maintenance decision) — the roll-forward simply supersedes it.

## On-device retention and rollback material

The client keeps the APKs of the newest five releases in its private download directory as
rollback material and deletes older ones during each index check. The update page's version
record offers "Export APK" for old releases whose file survived retention: the file is re-hashed
against the manifest, then copied to the device's public Downloads collection (Android 10+;
older devices get a share sheet). The documented single-device rollback is: export → uninstall
(clears local connection settings; conversations live on the server) → install from the file
manager → reconfigure the Relay URL and App Token.
