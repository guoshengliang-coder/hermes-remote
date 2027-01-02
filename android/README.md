Share transcript defaults to the entire chat. Select turns to combine completed questions and replies in conversation order under a neutral excerpt title for local exports. Public links use the redacted chat title for both full chats and excerpts. Android also supports long images and previewed public links. See ../docs/ANDROID_SMOKE.md.

HG-301 keeps readable chats during transient automatic refresh failures. Only a second
independent failure of the same kind triggers a one-time notice. Successful reads reset it.
Explicit retries still report failures immediately, using known connection codes.

HG-297 keeps parsed, settled Markdown blocks in a bounded cache for the mounted chat.
It prepares nearby replies without rendering them and compensates for late text growth when
scrolling toward newer messages. Cached text is measured again at the current width and font scale.
Scroll controls and neighbor preparation observe viewport changes separately from the transcript.
See `../docs/ANDROID_SMOKE.md` for the scroll checks.

HG-296 reads pins from the selected Hermes backend. While the list is visible it checks
every 15 seconds under normal conditions. Old local pins are offered for explicit import,
which affects everyone sharing that Mac and profile. Unmatched records are never uploaded.
If HR-SESS-032 appears, refresh and verify the server state before another edit. Requires
a Hermes version supporting fenced pin writes. See ../docs/HERMES_CONTRACT.md.

Assistant replies use 18sp text with a 30sp line height and a centered 612dp reading column.
Code blocks and table edges align with prose. Wide tables can expand to fit their columns.
Chat tables use 17sp text and adapt short two-column status tables to wide screens.
See `../docs/ANDROID_SMOKE.md` for reading and table checks.

HG-295 keeps 12dp around fullscreen HTML previews below the toolbar in both orientations.
The page retains its own spacing. See `../docs/ANDROID_SMOKE.md` for device checks.

HG-294 lets measured inline HTML previews grow to 2400dp. Taller pages offer a full-screen
action below the preview. The initial directive height remains capped at 1200dp.

HG-293 forwards single-finger horizontal drags to inline HTML previews for continuous chart
selection. Vertical drags still scroll chat. See `../docs/ANDROID_SMOKE.md` for device checks.

HG-291 checks visible existing chats on foreground open. A confirmed running turn from another
process shows a disabled stop icon and a list spinner without granting control. The resumed list
refreshes status by visible device and profile without marking chats read.
See `../docs/ANDROID_SMOKE.md` for cross-device checks.

HG-289 keeps up to 32 confirmed new-chat defaults in app-private, non-backed-up storage scoped
by server, account, login, Mac and role. The existing profile list supplies optional display hints.
While connected in the foreground, Android refreshes the default and open draft roles every five
minutes. A failed read keeps the previous label. Only explicit choices override the first turn.
See `../docs/ANDROID_SMOKE.md` for timing and device checks.

HG-288 reveals the existing chat sent from this visit once when returning to Chats.
Read-only visits retain their scroll position. See the device cases in `../docs/ANDROID_SMOKE.md`.

HG-282 adds a one-shot inexact wakeup to the Android 15+ five-hour gateway
service cutoff. Delivery may be deferred, so local checks and system callbacks remain.
HG-281 uses the same local matching as HG-279 during inbox refresh failures and recovery.

HG-279 filters chat downloads locally by login and Mac. HG-280 waits for the live runtime to confirm a manually selected first-turn model and provider. Unverified sends remain recoverable (HR-MODEL-005). See `../docs/ANDROID_SMOKE.md`.

HG-278 recovers rejected account access credentials before asking for sign-in and restores a reachable cloud-default Mac after login. The Gateway, Web and Desktop wire contract is unchanged. See `../docs/ANDROID_SMOKE.md` for device checks.

Android new-chat default models are prefetched for the selected Mac and role. First-turn acknowledgements settle local recovery before navigation restores messages, and model switching can recover a stale session handle after an explicit refusal. See the HG-273 to HG-275 device cases in `../docs/ANDROID_SMOKE.md`.

HG-261/HG-262 keep the read-only role beneath the chat title, including conversations without a directory, and separate role metadata with the existing middle dot. Shared session/search/archive/project rows retain pins, drafts and model/project rules. No version is allocated or APK distributed. Evidence and remaining device limits: `../docs/HG_261_262_PROFILE_LAYOUT.md`.

HG-260 restores the original complete new-chat input by mounting the shared ChatScreen in a
local draft scope. Roles remain selectable below the greeting avatar until the first send;
text and attachments survive a role switch, and projects belong to the selected role.
Both clients use a bottom role filter with multiple selection and an explicit All roles action.
Source validation is not an APK/Web publication; physical acceptance remains in the smoke plans.

HG-257 follow-up checks and repairs related session actions; rename/delete now require the
Connector-side official-interface adapter. See `../docs/HG_257_SESSION_OPERATIONS.md` for fences,
Console title restrictions, compatibility tests and remaining physical acceptance. No release is allocated.

HG-257 adds archive/restore adaptation for the Mac's current Hermes runtime: official standalone
RPC versus authority-fenced REST, current-handshake/route guards, explicit refusal/unknown outcomes
and read-only reconciliation. The Web browser permission is capability-gated by the new Gateway.
No upstream patch or source-label migration is used. Shared cases and the opt-in isolated upstream
upgrade validator are documented in `docs/HG_257_ARCHIVE_COMPATIBILITY.md` at the repository root.
Source validation does not constitute publication or real-device acceptance.

HG-253 hides the meaningless `/` project segment on ordinary session, archive and search rows,
including installations that have not learned the default folder yet. Root default paths survive
preference storage and comparison; independent projects keep their names, with folder basenames
as fallback. Model, branch, pin and draft presentation remains intact. Physical-device checks
are listed in `../docs/ANDROID_SMOKE.md`. This source change does not allocate or publish an APK.

The MissionGo feedback SDK is pinned to 0.2.8, the latest release verified against its official
release record and public POM/AAR. This replaces the unavailable 0.2.5 dependency without changing
the Maven origin, feedback endpoint/token, or host reporting API. A distinct HermesFileProvider
class prevents a manifest collision with the SDK camera provider while retaining existing host
share authorities/paths and the SDK's narrow capture path. Editor Back, camera selection,
WebView compatibility and configuration changes still need physical-device verification; see
`../docs/ANDROID_SMOKE.md`. No APK version is allocated or published by this dependency update.

HG-252 gives ordinary grouped Chats one stable device/profile/session row identity and applies
regrouping, sorting and collapse changes immediately. Rows no longer fade or move through their
neighbours; runtime indicators and explicit scroll reveals remain. Dynamic regression tests use
the production list and compare intermediate rendered frames, including app-dark/system-light
and large fonts. Original-device verification remains in `../docs/ANDROID_SMOKE.md`.
This source change does not allocate or publish an APK.

HG-251 filters internal and empty sessions before the upstream list window and reads all pages
before replacing the complete Chats/Bots cache. HG-296 uses Hermes pins. The previous phone store is
only used to offer a one-time selection for a matching Mac and profile. Archive keeps its own source filters; profile errors and interrupted/stale-route
loads cannot publish partial lists. See `../docs/HG_251_SESSION_LIST.md` for the reproduced
10-chat incident, regression coverage and physical-device acceptance. No APK is published here.

HG-249 rework keeps the selected filename on sent-file cards and external open/share handoffs.
Phone-local records bind absolute file paths to Hermes history-reference aliases within their
account/Mac/profile/conversation, so refresh and cold history loads retain the local copy. Existing
cache budgets still apply; missing local bytes are not presented as downloaded. Physical-device
verification remains in `../docs/ANDROID_SMOKE.md`. This change does not allocate or publish an APK.

HG-248 gives the connection sheet an immediate, coalesced Re-check cycle with bounded progress,
explicit unchanged-failure/success results and preserved server error codes. Valid foreground
health recovery can resume a stopped WebSocket cycle; account/device repair gates remain enforced,
healthy sockets are preserved, and no prompt is replayed. HTTP GET cancellation reaches the actual
call, including body reads. Evidence and verification limits: `../docs/HG_248_CONNECTION_RECOVERY.md`.
This source change does not allocate or publish an APK.

HG-246/HG-247 unify the video-note editor into Submit, Finish later and Cancel and return; explicit
Cancel durably drops only the current draft while preserving the formal note. The retiming entry is
removed. Marking actions use equal outlined treatment; Annotate is an accessible icon and Done stays
text. A separate saved-note track clusters nearby markers, shows ranges and opens read-only previews
with explicit Edit/Close; drafts stay separate. Buffering shows a spinner and current rate; whole-file
cache coverage uses a thin bar, percentage and rate, with byte sizes in Cache details. Validation and
physical-device limits are recorded in `../docs/VIDEO_FEEDBACK.md` and `../docs/ANDROID_SMOKE.md`.
This source change does not allocate or publish an APK.

HG-243 exit/export follow-up keeps editor identity stable through IME/size changes, separates Back
from Done, and ends marking with a saved-notes-only summary and direct export/staging actions.
Drafts have a separate recovery page; empty accidental point drafts are cancelled unless retained
explicitly. Reopening starts in playback, and entering annotation starts with tools. UI and Markdown
describe approximate moments/ranges; exact timestamps remain internal. See `../docs/VIDEO_FEEDBACK.md`.
This source change does not allocate or publish an APK.

HG-243 follow-up separates watching from commenting: Annotate opens three stable marking actions
without pausing or selecting a timestamp. Point notes capture the current confirmed frame; start/end
marks form a range without typed times. New feedback resumes playback only after a successful durable
save, and stays in annotation mode. Existing-note edits return to review; unfinished comments/ranges
are offered separately and do not pin the next new note. Paused seeking renders the target frame
without starting audio, then stops player loading again. Review holds Markdown export/staging,
with existing composer content retained for the user's Send action. Local source/version isolation,
keyboard/large-text layouts and verification boundaries are in `../docs/VIDEO_FEEDBACK.md`.
This source change does not allocate or publish an APK.

HG-242 gives each unknown-delivery notice bounded Check status progress and an explicit unknown/error
result. Remove local notice requires confirmation, durably clears only that phone's record, and never
cancels Mac work, deletes server history or resends a prompt. Evidence and device limits:
`../docs/HG_242_DELIVERY_RECOVERY.md`. No APK is allocated or published by this source change.

HG-241 shows current-video network buffer speed below the central loading/buffering prompt and
in the bottom preview-cache status. A bounded two-second wall-time window sums actual playback
and precache HTTP body bytes, excludes cache/local reads and independent downloads, refreshes
once per second, and expires to zero. Background/close resets the source meter; local files show
no speed. KB/s and MB/s are decimal network units, distinct from cache MiB/GiB. Foreground-paused
precaching remains observable. No APK version or publication is allocated by this source change.

HG-239 keeps approval decisions in a fixed bottom action area while long commands, descriptions,
grants and owner warnings scroll above it. Commands remain horizontally readable in full; scrolling
cannot dismiss or approve a pending request. Standard scopes and elevated slide-to-confirm stay
unchanged. L1 layout/gesture tests and light/dark screenshots cover small viewports and 1.3× text;
physical-device checks remain in `../docs/ANDROID_SMOKE.md`. This source change allocates no APK.

HG-237 preserves ambiguous prompt outcomes as durable “Delivery unknown” bubbles with Check status
only. Unknown turns do not block history synchronization and are not matched to a server turn by text.
Account WebSockets send heartbeat pings; Android legacy connection modes are retired. No version or
APK is allocated here. Evidence, tests and verification limits: `../docs/HG_237_SEND_RECOVERY.md`.

Video playback now offers 0.5–3× constant speed (each new open defaults to 1×), plus a held
2/2.5/3× temporary speed with release/cancellation restoration and unchanged pitch. The bottom
controls separate whole-file disk-cache coverage from contiguous playable time. While the viewer
is foreground-visible, both playing and paused video fill missing verified ranges; close/navigation/
background cancels precaching. Reopening reuses the same-generation cache. Playback/seek and explicit
downloads preempt this low-priority filler. Capacity, low storage and manual-clear rules bound work;
one viewing never cycles through self-evicted ranges. The Media3 maximum buffer follows roughly eight
seconds of real playback, with a separate 24MiB compressed-sample target ceiling. See
`../docs/VIDEO_SPEED_PRECACHE.md` for validation and physical-device limits.

# Hermes Remote Android

HG-254 refinement keeps the 48dp touch/layout slot with a smaller 44dp circle, 24dp round-stroke
up arrow and solid Stop. Disabled actions retain an 8% secondary-colour disc with 75% ink;
compact empty input keeps Add. The real `ComposerSurface` is shared with nested rendering checks.
The dark action retains its own fill/hairline, independent of the list FAB. Evidence and remaining
physical-device limits: `../docs/HG_254_COMPOSER_ACTION.md`. This refinement does not publish an APK.

On measured fast links, sequential video read-ahead refills its bounded window before awaiting
the current range. A request-local body-goodput sample excludes first-byte latency; unknown or
sub-1 MiB/s responses retain conservative scheduling. A shrunken one-range window never refills
early. Initial/index/seek reads remain
256 KiB; foreground plus future requests respect negotiated concurrency (up to four), with the
existing validated range delivery, cache, shrink-on-slow-read and cancellation rules. Measurements
and physical-device limits are in `../docs/ATTACHMENT_PERFORMANCE.md`. No APK is published here.

In-app updates show live sub-chunk progress and a three-second moving download speed, independently
of the durable resume journal. Four workers now request up to 4 MiB each, reducing HTTP round trips
and fsync/journal writes; each worker still streams through 64 KiB memory. Resume trusts only fsynced
chunks (up to 16 MiB of uncommitted work may be re-fetched). No version or APK is allocated here.

Video preview shares a device-local 3 GiB cache, adjustable to 1/3/5 GiB in Settings → Video cache.
Capacity eviction uses last access with lower watermarks (3 → 2.5 GiB, 5 → 4 GiB, 1 → 0.8 GiB),
and segments unused for 30 days expire opportunistically at startup/open. Below 1 GiB free storage,
old cache is reclaimed and new disk caching pauses until 1.5 GiB is available; streaming continues.
An in-memory LRU index replaces per-batch directory scans, reconciling at startup/settings refresh.
Active playback protects at most 16 MiB per source. Explicit clear defers those hot blocks until
playback stops and rejects old in-flight writes; complete downloads remain untouched. This source
change does not allocate or publish an APK.

The video preview uses an immersive black media surface with auto-hiding controls, buffered and
played timeline segments, drag target time, landscape fullscreen and explicit replay. Pause stops
the Media3 loader (foreground disk precaching remains active) while retaining a bounded last-frame image; rotation restores the scoped file, playback
position and intent. Real backgrounding still requires manual Play. Download/external playback
live in More, with the existing bilingual HR recovery actions preserved. This UI iteration does
not allocate or publish an APK.

HG-236 expands sequential video read-ahead to a negotiated, bounded window: start with up to two
256 KiB ranges, grow to at most four 1 MiB requests on fast reads, and shrink on slow reads.
Initial/index and seek reads stay small; close, pause and background cancel the Media3 window.
The newer independent disk filler continues while foreground-paused. Legacy peers
stay single-range readers. Original quality, generation/owner checks, download priority and the
generation-bound shared block cache are preserved (capacity/cleanup policy is described above). See `../docs/ATTACHMENT_PERFORMANCE.md` for evidence and limits.
This source change does not allocate or publish an APK.

HG-233 adds More → Artifacts to the open conversation. It collects settled assistant deliveries
from the complete display history, excluding original uploads and process-only media. Duplicate
names get display suffixes; one path represents its latest delivery and current file reference,
without historical snapshots. Existing image/file/video viewers and durable downloads are reused.
View context lands on the assistant turn; Back to artifacts and system Back restore the list.
No version is allocated or release published by this source change.

HG-232 negotiates up to four attachment ranges with both Gateway and Connector. Downloads grow
from 256 KiB to at most 1 MiB ranges on fast batches and shrink on slow ones, retaining only fully
verified, fsynced sequential checkpoints. Video prefetch starts after sequential reads, stays one
block ahead, and is cancelled on close/seek/background. Old peers keep their serial path; Web is
unchanged. Source/testing scope and local measurements are in `../docs/ATTACHMENT_PERFORMANCE.md`.
This source iteration does not allocate or publish a release.

Attachments show size and distinct file-type icons before download (HG-222). With compatible
Gateway and Mac components, downloads use an independent binary HTTP channel, durable task records
and app-private files. The 100 MiB threshold controls non-video quick open and file sharing: larger files download first;
any completed file can open/share through installed apps. Android 14+ uses user-initiated transfer
jobs, with an older-platform foreground-service fallback. Cards show progress, pause/resume/cancel
and recoverable errors; background completion notifies without launching a viewer. Source generation
and account/device identity are checked on resume. Legacy small-file opening stays compatible.
The HG-222 video follow-up adds in-app Media3 playback on compatible file channels for videos both
below and above 100 MiB (within the Mac safety cap), with bounded Range reads, tail-index seeking,
a shared evictable cache (now 3 GiB by default) and playback priority over local downloads. Complete local videos
play offline; explicit Download stays available and sharing waits for a complete file. Pausing or
backgrounding stops the player loader and preserves position; user-paused downloads stay paused.
Unsupported device codecs offer download/external playback instead of a raw decoder failure.
See `../docs/ARTIFACT_DOWNLOAD.md` and `../docs/ARTIFACT_CHANNEL.md` for API and release requirements.

The selected base is [`adebnar/hermes-android`](https://github.com/adebnar/hermes-android), pinned at tag `v0.1.52` / commit `9f08f39ed2b9fc7cb29a551b1d9b695a409fdb7a`.

Conversation search navigates to each marked occurrence, including multiple matches inside a long
reply (HG-221). Counts and marks use the same rendered Markdown text; hidden link destinations,
image metadata and code fences do not inflate the counter. Matching is prepared off the UI thread.
New conversations do not prefetch older history until a persisted window is known (HG-218);
structured device errors and failures in real history remain visible.

Chat image previews resolve from the same displayed conversation turn as the transcript (HG-198).
An assistant answer split across tool-call records opens all of that answer's cached images in order;
history message-id replacement retains the viewer through the stable image id. User messages and
pending attachments keep their own image scope.

The image viewer accumulates continuous pinch and pan gestures from live transform state (HG-225).
Zoom remains between 1–5x, persists after finger release and original-image hydration, and double-tap
can reset it before paging. Pan follows viewport pixels at every zoom level.

Sending recovers a reclaimed runtime by resuming the original durable conversation (HG-211).
Live-handle preparation has a total deadline; leaving before submission preserves a retryable
unsent turn in its original conversation, including attachments. Unsent turns do not block later
completed history, and sending another message does not erase their retry record (HG-213/214).
Cancellation or response timeout after submission starts waits for server reconciliation to avoid duplicate prompts.

Cached history preparation runs off the main thread (HG-215). Embedded-object scanning and parsing
have bounded work; very long literal paragraphs render in smaller blocks without dropping text.
Leaving a chat cancels pending memory-cache preparation, and newer authoritative history wins.

HG-216 adds optional account-profile consumption: compatible Gateways advertise `accountProfile`;
foreground refresh updates the name/photo on Settings → Hermes GO account. The photo cache is
private and separate from Hermes identity decoration. Editing remains on Web in this first slice;
no sync capability means the existing account flow is retained. See `../docs/ACCOUNT_DATA_SYNC_P1A.md`.

HG-216 P1c separately gates account model favorites and remembered reasoning. Account mode uses
an app-private SQLite snapshot/outbox, exact field revisions and explicit import/conflict review.
Legacy remains local; recents and group expansion do not sync. Remote updates never change a live
conversation or Mac default. See `../docs/ACCOUNT_DATA_SYNC_MODELS.md` for scope and schema20 gates.

The upstream client is Kotlin + Jetpack Compose and already implements Hermes REST, `/api/ws` JSON-RPC, sessions, streaming chat, Markdown, attachments, reconnect, and encrypted credential storage. Hermes Remote retains those foundations and routes them through the HK Relay.

## Chat queue

In an active account-routed chat, typing switches the right composer action from Stop to Send.
Messages submitted during a run are stored on the phone, and the open chat drains them in order
after Hermes confirms idle. **Send now** interrupts the session and sends the selected entry after
idle. Ordinary Stop pauses the queue. Entries recovered after process death are also paused. An
entry can carry attachments and cannot send if any staged attachment is unavailable.

## First UI pass

### HG-197 large-screen workspace

Settings → Large-screen layout defaults to Automatic and also offers Always single column.
When the usable width fits a 240dp list, 360dp chat and 24dp divider (624dp at standard font scale,
or more when large text needs it), Chats and the selected conversation
share one workspace. Drag the divider, use its accessibility actions, or use Left/Right/Home on
an attached keyboard to resize/reset the list. Collapse is temporary; narrow windows retain the
saved width. Reading and composer content are capped at 720dp. Separating/occluding hinges use
fixed, unobstructed regions rather than a draggable division.

Canonical conversation changes retain account/Relay/Mac/profile/session-scoped draft, search and
reading state without retaining another chat ViewModel. Pending attachments stay in the existing
application runtime for the process and are cleaned on removal/send or account/Relay changes.
First distributed in Android 0.1.168 / code 169. Physical foldable posture and vendor keyboard checks
remain in `docs/ANDROID_SMOKE.md`; Web scope is being clarified against the approved HG-197 plan.

- Application ID: `com.hermes.remote`
- Default Relay: `https://mrlgs.net` (standard HTTPS/WSS port 443)
- Hermes GO email + six-digit verification code is the only connection setup. HG-237 removes
  URL/App Token/password/ticket/QR setup, migration-pending transport and legacy fallback.
- Upgrade clears retired secrets and mode flags while preserving the encrypted account session and
  installation ID. A signed-out phone returns to login; an account without a Mac opens selection.
- Device requests use the account Bearer and capability-appropriate `/api/*` or
  `/v2/devices/{id}` routes. No Mac credential enters the app.
- Email-code challenges use the server's absolute expiry and resend deadlines: Android restores only
  a still-valid encrypted challenge after process death, never persists the entered code, disables
  early resend, and clears locally expired or malformed challenges before verification.
- Retry on an account error repeats the failed send, exchange, device refresh, or Mac-selection
  operation; it does not silently substitute a generic page refresh.
- Durable lifecycle notifications use the Relay-owned account endpoint with the phone Bearer rather
  than a selected-Mac route. Their local cursor is hashed and isolated per Gateway/account/phone
  installation; retired legacy cursors are not used by account connections.
- Startup preserves account error intent: only invalid session families require sign-in; rate
  limiting, disabled accounts, service outages, and an offline Connector keep their own stable codes.
- Unexpected account invalidation persists a reauthentication gate across restart and stops REST,
  lifecycle, WebSocket, share and new-chat traffic until account recovery. Sign-out returns to login.
  Local sign-in/device gates stop WebSocket backoff until an explicit or foreground recovery cycle.
- Reauthentication retains only the previous account Gateway origin, never its credentials, and
  prefers it over an unrelated legacy Relay. Repair screens preserve the current navigation stack
  and return to the interrupted chat/page after account and Mac readiness succeed.
- Runtime account WebSocket rejection no longer retries forever: `401` requires sign-in, while `404`
  retires only the rejected Mac. Losing a historical/shared Mac preserves the still-valid default
  selection. Gateway 4403 closes are acknowledged and receive only one classification retry;
  operation-scoped `HR-AUTH-006` never destroys the account session.
- Account-routed Hermes REST responses are classified centrally: session-family invalidation opens
  the persistent sign-in repair, explicit `HR-BIND-011` repairs only the request's Mac route, and an
  ordinary `404` or `HR-AUTH-006` leaves the valid account/default route intact.
- A successful Connector-routed REST call now prompts an immediate, coalesced `/api/status` recheck
  when the health strip is stale. Only that status probe can clear the strip, and WebSocket state is
  kept independent, so a recovered data path is reflected without waiting for the 30-second poll.
- Authenticated account/device management calls use the same classifier and immediately stop a stale
  active route when sign-in or Mac selection must be repaired. Recent-auth `HR-AUTH-006` keeps the
  current account transport and shows its registered bilingual explanation.
- Settings exposes permanent Cloud-account deletion only when the independent capability is on.
  Android requires exact `DELETE`, a separate acknowledgement, and a fresh code sent to the current
  account email; it encrypts the challenge/grant/replay keys but never the typed confirmation or OTP.
  An ambiguous DELETE is replayed with the exact key after restart. Once committed, a durable local
  terminal gate blocks device traffic, explains the 30-day Cloud cleanup and preserved
  Mac data, and can be left only by explicitly choosing another email account or Legacy connection.
- Account conversations persist their originating Mac per account/profile/session. Lists, search,
  and new chats use the selected Mac; reopening history, startup recovery, and notification actions
  explicitly return to the original Mac without changing that default.
- When a signed-in account has no Mac yet, the Remote devices page automatically discovers while it
  remains visible and connects the first sole Desktop after the normal default/probe gate succeeds.
- If the selected Mac is later removed, a sole remaining Mac can take over through the same gate;
  ambiguous choices stop the stale route and wait for the user instead of choosing silently.
- Calm mint/neutral visual system with a floating, full-width composer inspired by WorkBuddy's layout language.
- Real Markdown rendering, readable JSON output normalization, and collapsed tool-result cards.
- Camera, photo picker, voice input, saved prompts, sessions, and model selection remain available.
- Ordinary picker and share-sheet files are staged in private cache and may be sent up to 50 MiB;
  files above that limit show `HR-FILE-008`. Images retain their existing compression path. A PDF
  uses `file.attach`, so it is delivered as a file without Mac-side rasterization.
- Chat voice input uses a hold-to-talk composer and Gateway-proxied Doubao streaming recognition.
  The provider key is read only by the Gateway from `DOUBAO_ASR_API_KEY_FILE`; it is never stored
  in the Android build. Releasing sends the existing typed draft, final transcript and all staged attachments together
  (HG-196). Sliding up left cancels; sliding up right inserts editable text. Cancelling, failed
  recognition or an unavailable send keeps the draft and attachments for review; failed delivery
  retries the complete message.
- Version 0.1.2 uses a document-style assistant layout with stronger Chinese/Markdown typography,
  compact user bubbles, reply actions, a floating composer, and a WorkBuddy-inspired attachment sheet.
- Version 0.1.3 extracts JSON/terminal payloads that Hermes flattened into assistant prose and
  restores them as collapsed tool cards; expected background polling misses stay hidden. The same
  cleanup is applied when reopening existing conversation history.
- Version 0.1.4 shows the live session title in the chat header, replaces header search with a
  one-tap new-chat action, and expands the focused composer to expose the current model picker,
  attachment action, multiline input, and send control.
- Version 0.1.5 removes internal `<untrusted_tool_result>` safety wrappers from chat prose, keeps
  source data behind collapsed tool cards, simplifies the header to an adaptive session title,
  and collapses the focused composer when the conversation area is tapped.
- Version 0.1.6 also sanitizes historical messages stored with Hermes' `tool` role, preventing
  reopened sessions from rendering raw web-search wrappers and payloads as system prose.
- Version 0.1.7 removes every internal tool/function history turn at the repository boundary,
  covering command JSON, escaped markdown, skill documents, and future tool payload formats.
- Version 0.1.8 merges adjacent assistant records into one conversation turn, so copy, feedback,
  read-aloud, and more actions appear only once after the complete answer.
- Version 0.1.9 moves live runs into an application-level multi-session store, preserving reasoning
  and streaming output when leaving a chat. Session rows show live status, warm data remains visible
  during refresh, history uses an in-memory cache and skeleton, and settled chats reveal only after
  their initial bottom position is ready.
- Version 0.1.10 carries session title/profile through navigation, resets the composer for a newly
  created chat, follows reasoning and streamed output with a user-pausable bottom anchor, and uses
  the black-and-gold Hermes H launcher icon.
- Version 0.1.11 makes opening a conversation reliably land at the true latest-content bottom after
  cached/server history and Markdown layout settle, with retry-safe initial positioning.
- Version 0.1.12 streamlines Chats with a compact new button and long-press actions, adds running and
  persistent unread indicators, and introduces Chinese/English app language selection (Chinese default).
- Version 0.1.13 migrates the default Relay to `mrlgs.net` and restores automatic, versioned APK
  distribution artifacts so test packages can always be matched to their source version.
- Version 0.1.14 merges the hardened Connector `/api/files` download endpoint and disables Android
  cleartext traffic outside localhost development targets.
- Version 0.1.15 rebuilds the tester APK with the canonical shared debug signing identity so packages
  produced by Hermes, Codex, and Claude Code can update the same installed application.
- Version 0.1.16 fixes first-message delivery in a new conversation by navigating with Hermes'
  durable `stored_session_id` and resuming it into a live handle before submitting the prompt.
- Version 0.1.17 adds the in-app update center under “我的”, with a signed version catalog,
  resumable downloads, APK integrity/signature checks, and system-confirmed overwrite installation.
- Version 0.1.18 is the first release published specifically to verify the complete in-app update
  flow from version discovery through signed download and system-confirmed overwrite installation.
- Version 0.1.19 makes chat and session state self-healing: missing or reordered stream events recover
  their assistant turn, terminal/reconnect paths reconcile against server history with delayed retries,
  resumed runs restore their generating state, and warm session lists refresh without visual flashing.
- Version 0.1.20 moves all public Relay, WebSocket, and APK traffic to standard HTTPS/WSS port 443,
  automatically migrates stored `:8444` production URLs, and adds resumable APK byte-range downloads.
- Version 0.1.21 replaces competing chat auto-scroll effects with one coordinated state machine,
  preserves manual history browsing during streams, reliably jumps to the true tail, and reduces
  Markdown re-layout churn with stable conversation keys and frame-coalesced rendering.
- Version 0.1.22 adds bounded camera/photo/file input, raw attachment upload, image compression,
  output image previews, downloadable file cards, and acknowledged streaming downloads so large
  results cannot overflow the Connector control WebSocket.
- Version 0.1.23 unwedges chat scrolling: a failed jump-to-bottom falls back to browsing instead
  of locking the screen, tail detection tolerates dense-screen layout rounding, history refreshes
  no longer yank an upward-scrolled reader to the bottom, and tail-follow yields to search scrolls.
- Version 0.1.24 keeps the chat scroll executor alive when a user drag steals the scroll mutex
  from a programmatic snap; that collision previously cancelled the executor coroutine silently,
  after which the jump-to-bottom button and stream following never worked again for the screen.
- Version 0.1.25 rebuilds the chat list on reverseLayout: the viewport pins to the newest content
  by layout instead of chasing it with 64ms programmatic snaps, eliminating stream jitter, making
  jump-to-bottom a single exact scrollToItem(0), and turning at-bottom detection into an integer
  comparison with no pixel tolerance or scroll-mode state machine.
- Version 0.1.26 recognizes image-generation results that report a Mac absolute path in natural
  Chinese/English prose, local Markdown, or `file://` form; it hides the unusable Mac path and
  resolves the original image through the authenticated Relay into an on-device preview.
- Version 0.1.27 explicitly pins debug builds to the verified shared keystore, preventing CI or
  agent-specific Android home directories from silently producing an incompatible APK signature;
  it carries forward the Mac image-output preview support introduced in 0.1.26.
- Version 0.1.28 handles Hermes' actual image-generation reply shape where `图片路径：` is a
  Markdown hard-break label and the Mac path appears as inline code or a fenced block on following
  lines, removing that path and replacing it with the authenticated image preview.
- Version 0.1.29 recognizes generated-file prose such as `已生成:` followed by a Mac path, including
  inline-code, multiline, fenced, Chinese-filename, and size-suffix forms; it replaces the unusable
  path with a downloadable file card while keeping image extensions routed to image previews.
- Version 0.1.30 implements Hermes' canonical `MEDIA:<path>` attachment protocol in one parser for
  images, documents, archives, audio/video, quoted or spaced paths, multiple attachments, and local
  Markdown file links; protected examples remain prose and unsupported tags are never silently lost.
- Version 0.1.31 runs the full display-organization pass on every streaming render snapshot, so a
  tool payload that balances mid-stream becomes a collapsed card immediately instead of exploding
  into raw markdown and collapsing again at completion; payload masking now starts with the blob's
  first characters, and snapshots are organized off the main thread. Verified on an emulator against
  a scripted mock stream: prose above the stream stays pixel-stable through the payload lifecycle.
- Version 0.1.32 adds original-quality image export from the full-screen viewer: Android 10+ saves
  directly into `Pictures/Hermes Remote` through MediaStore, Android 8/9 uses the system Save As
  picker, and every supported version can share the hydrated original through a protected content URI.
- Version 0.1.33 makes streaming payload masking string-aware: braces inside JSON string values no
  longer flip the mask verdict between 64ms snapshots, ending the whole-answer height oscillation a
  user screen recording captured at ~7Hz. The verdict is now monotone (one transition per payload),
  enforced by a prefix-monotonicity unit test and re-verified on an emulator with zero reversals.
- Version 0.1.34 fixes camera capture on devices that enforce the CAMERA permission contributed by
  the QR-scanner dependency: the app requests permission before capture, resumes automatically after
  approval, offers a settings recovery path after denial, and hardens FileProvider URI grants for OEM
  camera apps. An API 36 emulator verified permission, capture, return, and pending-image staging.
- Version 0.1.35 ships the first phase of semantic chat rendering: tool cards gain status dots
  (pulsing while running, mint check on success, coral cross with the exit code on failure),
  command-shaped payloads render `$ command` with terminal output behind a hierarchy rail and are
  expandable in Product mode, unified diffs render as red/green rows with add/del counts, inline
  code becomes a soft chip, and reasoning-card expansion survives lazy-list recycling.
- Version 0.1.36 completes the normal-content typography pass: GFM tables render in a bordered
  rounded container with a tinted semibold header row, and H2/H3 headings gain top breathing room
  so long answers read in visual chapters.
- Version 0.1.37 adds the second semantic-rendering phase: task-list payloads render as checklist
  cards with a progress bar and per-item state, and three or more consecutive tool calls collapse
  into one timeline card with per-row status, command summary, duration/exit metadata, and
  tap-to-expand output — long agent runs no longer render as a wall of separate cards.
- Version 0.1.38 upgrades in-chat search to occurrence-level hits with context snippets across
  text, reasoning, and tool outputs; adds long-press "Select text" full-screen selection; stamps
  messages with timestamps and renders time separators after 20-minute gaps; collapses setup into
  a single verify-then-save connect action; and localizes twelve secondary screens (cron, usage,
  archived, management, admin, tools, memory, MCP, env, prompts, diagnostics, messaging) to Chinese.
- Version 0.1.39 adds typewriter streaming: a paced reveal boundary decouples the display from
  bursty WebSocket delta arrival, so the pinned viewport grows in small uniform steps instead of
  multi-line lurches; latency stays bounded (~4 ticks) and reconnect-sized backlogs fast-forward
  in one hop. Probe-verified smooth reveal straight through arrival stalls.
- Version 0.1.40 is a chat-polish batch aligned with the Claude-app design audit: the action row
  persists only on the latest assistant turn (history turns use the long-press menu); markdown
  paragraph/list rhythm gains ~+10dp of measured breathing room; a downward drag on the
  conversation dismisses the keyboard; and a persistent running-status line shows the active tool
  command, a one-line reasoning tail, or a breathing "generating" state for the whole run.
- Version 0.1.41 is the second experience batch: de-chromed top bar (bare icons, + folded into a
  restyled overflow menu), a composer that grows with content and unifies send/stop into one
  accent circle (collapsing after send), a live elapsed timer on the running-status line,
  bottom-sheet message actions with retry-on-another-model, wrapping table cells, code-block
  language header bars, proportional user-bubble width, a one-time post-pairing notification
  onboarding sheet, and Home surfacing sessions blocked on approval/clarification.
- Version 0.1.42 adds durable cross-device task monitoring without changing Hermes itself: the Mac
  Connector observes session lifecycle read-only, the Relay persists acknowledged transitions, and
  Android restores running/waiting/completed state after backgrounding or reconnecting. Smart
  monitoring stays real-time while the app or a phone-started task is active, falls back to a
  low-frequency system job when idle, and exposes Realtime/Smart/Power-saving choices in Settings.
- Version 0.1.43 rounds off real-device feedback: the send/stop circle gets a fixed 48dp size and
  theme-primary color (no more per-profile neon egg), the model selector loads lazily with
  loading/failed-retry states instead of a silent empty sheet, and tables tighten their fixed
  column width, gain a header bar with copy-as-cells, and open a fullscreen viewing dialog.
- Version 0.1.45 adds table image export (fullscreen viewer saves/shares a PNG containing every
  column via a GraphicsLayer recording of the full-width node), rotation-proof fullscreen viewing
  with a manual landscape toggle, a synchronous-parse fix for the blank-on-open dialog, a debug
  component gallery (settings -> diagnostics), Roborazzi screenshot tests with six goldens, and a
  one-command dev stack under scripts/dev/.
- Version 0.1.46 moves table export onto the in-chat card (copy / save / share / fullscreen in
  the header bar) via a record-only offscreen exporter, and makes fullscreen viewing genuinely
  rotation-proof by hoisting its state to the screen level — the previous in-tree fix was lost
  during the markdown re-parse window on Activity recreation.
- Version 0.1.56 ships the card-page polish that missed the 0.1.55 build: the dark-mode fix
  (theme-truth via surface luminance, one-step lifted cards and gear button), the hand-drawn
  1.7dp stroke icon set at reference sizes with the avatar initial at 35% of its circle, and the
  remaining Hermes GO renames (wordmark, QS tile, About, crash report, diagnostics subject,
  table-export filename) plus the theme quick-switch and current-model rows.
- Version 0.1.59 fixes the composer model chip displacing the send/attach buttons on real
  devices: the mic and trailing controls are measured first at fixed size, the chip only takes
  the leftover width (long names ellipsize at one smaller type step), the 此对话 override tag and
  tonal background are removed from the chip (the override state lives in the model sheet's
  summary strip with 恢复默认), and the pre-load placeholder reads 默认模型 instead of 自动.
- Version 0.1.60 stabilizes message identity: history reconciliation reuses live message ids
  (per-role ordinal alignment) and list keys become ids verbatim, so viewport anchors survive
  every background history swap — fixing the random jump-to-bottom / position-drift class of
  bugs at the data layer. Anchor/key diagnostics probes ship behind the diagnostics toggle.
- Version 0.1.62 keeps the model catalog warm: a process-wide ModelCatalogStore refreshes the
  provider list in the background on every app start/foreground (plus profile switch and the
  reconnect edge), so the model picker opens instantly from cache. Loading/error states appear
  only when nothing is cached; a failed background refresh silently keeps the previous list, and
  setting a new default refreshes the shared cache so the chat sheet's current markers follow.
- Version 0.1.63 fixes the fling-arrest mis-tap on the scroll-to-bottom FAB (hidden while any
  scroll is in progress, fading in on rest) plus per-frame costs on the fling path, and closes
  the 0.1.60 open-path regression: acceptHistory now id-aligns like reconciliation, the pre-open
  frame shows a bottom-anchored skeleton, and the chat list state is keyed per session.
- Version 0.1.65 brings the reasoning-effort experience: a 推理强度 panel in the chat model
  sheet (思考 toggle + seven levels, session-scoped via the same config.set RPC the desktop
  client uses), the composer chip shows the current effort (fable-5 · 高), and each model's
  chosen effort is remembered device-locally and re-applied whenever that model is selected
  (row suffixes mirror the desktop list). The sheet drops the 此对话/默认 scope control —
  it now only changes the current chat, with the profile default edited solely on 设置 › 模型 —
  and both surfaces gain a manual force-refresh button with an in-flight spinner.
- Version 0.1.70 keeps layout-only lifecycle changes entirely local: rotating, folding/unfolding,
  and returning from a fullscreen table reuse the live conversation without history loading or a
  skeleton. Same-width returns restore the stable lazy item and exact offset; real width changes
  restore the same semantic reading line, including while a reply streams, while a user drag always
  takes control. The chat header drops the profile avatar, promotes search beside More, removes the
  unused New chat menu entry, and adds a manual conversation refresh that preserves visible content,
  waits for active streaming to finish, then force-syncs and remeasures the transcript in place.
- Version 0.1.92 ships no app-visible change: the APK is functionally identical to 0.1.91.
  The only commit behind it fixes `scripts/dev/dev-stack.sh`, a developer-machine tool that is
  not part of the package — it used to free its ports by killing whatever held them, which on
  2026-09-04 would have taken down an unrelated project's dev server listening on 8787. It now
  tracks the PIDs it starts and refuses to start when a port belongs to someone else.
- Version 0.1.93 makes the session phase the single truth for whether a turn is running. A run
  that finished while the phone was asleep used to keep its bubble on 生成中 with a live timer,
  unlock the composer under it (a second live bubble stacked on a follow-up), and a reconnect
  rewrote 等待你处理 into 思考中. History reconciles now keep the reasoning card and tool
  timeline instead of erasing them — `MessageDto` finally models the `reasoning` and
  `tool_calls` fields the gateway had been relaying all along — and a run that is active before
  its first token shows the running mark in the transcript's bottom slot instead of nothing.
  Reconstructed from the 2026-09-05 incident behind HG-6/7/8; nothing about the transport
  changes, so a completion still arrives late while the phone sleeps — it is just shown
  truthfully once it does.
- Version 0.1.94 makes a turn rebuilt from history look exactly like the turn that streamed:
  dynamic MCP calls are labelled by their real target instead of the `tool_call` wrapper, and the
  persisted tool-result rows are joined back onto their cards so every row carries its output,
  exit code and duration. A completed turn's timeline now folds behind a one-line summary
  (calls · duration · failures); a timeline watched to completion stays open, one first seen
  complete starts folded (docs/DESIGN.md §5.4, decision 2026-09-05).
- Version 0.1.97 gives the diagnostic log what the 2026-09-05 investigation lacked. Under the
  existing diagnostics switch (off by default, zero cost while off — hot-path lines are now lazy
  and never build their string) the session store writes one `[phase]` line per visible state
  change with its cause, a refused history reconcile names the coverage gap, and an observed
  lifecycle event records how late it reached the phone. The diagnostics page gains a chip per
  session the log mentions; the list and the Share button follow it, so a report carries exactly
  the conversation that misbehaved. `docs/DIAGNOSTICS.md` is the read-only runbook that turns the
  HG-6/7/8 reconstruction into a ten-minute procedure.
- Version 0.1.96 closes the two ways a run's state could still go wrong after 0.1.93. Events for
  a session id the app has not aliased yet (a run started on the Mac, a scheduled run, a handle
  not yet resumed) are held for a minute and replayed the moment the alias appears instead of
  being dropped — so a completion that arrives under an unknown id closes the turn at once. A run
  the app believes active is asked about: on waking up, every three minutes of silence in the
  foreground, and whenever the user refreshes; Hermes' session.info settles it. A transport error
  never invents an outcome; only thirty silent minutes plus two failed probes mark a run
  interrupted, so a row cannot spin forever after the Mac disappears. Manual refresh no longer
  queues behind a run: it asks first and reports「运行已结束」or「仍在运行 · 已运行 N 分钟」.
- Version 0.1.230 分享预览表格支持两列等宽、宽表横滑和全屏固定表头，关闭后保留阅读位置。
- Version 0.1.229 修复分享预览中透明背景图表在深色模式下文字看不清的问题。
- Version 0.1.228 聊天和分享页逐条显示时间，跨日分组。分享链接使用会话名称，提问以气泡展示。
- Version 0.1.227 支持勾选多轮问答并按原顺序分享，展开后可以核对回复、附件和图片数量。
- Version 0.1.226 修复会话中断误报完成、回复和工具过程消失、列表刷新反复提示，以及通知角标和已读提醒重复出现的问题。
- Version 0.1.225 优化 AI 逐步回复时的流畅度，修复生成时滑动聊天记录反跳和阅读位置漂移的问题。
- Version 0.1.224 修复聊天记录跨回复滑动时文字跳动和回到最新消息后位置偏移的问题。
- Version 0.1.223 修复会话图表预览，支持明确勾选后分享交互图表，并改进会话链接卡片。
- Version 0.1.222 expands inline HTML charts, adds fullscreen margins, previews shared transcripts
  with chart snapshots and syncs session pins with Hermes.
- Version 0.1.221 Show read-only cross-device run indicators, support horizontal gestures in inline
  charts, and improve chat typography and table alignment.
- Version 0.1.220 Share a revocable public conversation snapshot directly from Android and manage
  links in Settings.
- Version 0.1.219 HG-291 checks run status when opening a conversation and displays confirmed
  cross-process activity without adding controls.
- Version 0.1.218 Reveal the last sent chat once on return and remember new-chat model defaults per
  Mac and role.
- Version 0.1.217 adds 12dp of space on each side of inline HTML previews and keeps pending task
  counts consistent across the sessions and scheduled tasks screens (HG-286, HG-287).
- Version 0.1.216 improves process-cold startup by overlapping session preparation, reusing verified
  affinity and profile data, reducing duplicate first-screen reads, and recording redacted startup
  timings (HG-285).
- Version 0.1.215 HG-284：启动换网后有限复查连接，区分安全握手失败、设备读取失败与空列表，补充脱敏连接诊断。
- Version 0.1.214 Quiet background checks and conditional session refresh for cached lists and
  conversations (HG-283).
- Version 0.1.213 adds a follow-up message queue, verifies manually selected first-turn models and
  protects chat entry and background connections from timeouts.
- Version 0.1.212 fixes the Android background connection timeout and falls back to periodic inbox
  sync (HG-277). It also recovers expired account access and reconnects to a reachable cloud-default
  Mac after sign-in (HG-278).
- Version 0.1.211 会话列表自动刷新时显示顶部进度细线（HG-276）。
- Version 0.1.210 预读新会话默认模型，修复首条消息投递误报和重连后切换模型失败
- Version 0.1.209 修复首条消息恢复崩溃，并提示会话仍在使用时的删除拒绝
- Version 0.1.208 修复新会话创建超时后草稿无法恢复，补充回包诊断
- Version 0.1.207 修复发送后立即返回列表时新会话延迟出现或已有会话延迟更新
- Version 0.1.206 修复返回列表时发送中断，以及聊天历史误显示压缩续跑说明和重复提问
- Version 0.1.205 修复 Android 聊天图表留白，补齐会话操作等待反馈。
- Version 0.1.204 统一聊天角色布局与图表预览，修复新会话模型显示和键盘避让。
- Version 0.1.203 恢复完整新会话输入和顶部项目选择，统一 Android/Web 底部角色多选筛选。
- Version 0.1.202 优化多角色会话的角色切换、显示与置顶布局。
- Version 0.1.201 HG-259：多 Hermes 身份会话、创建时绑定身份，以及改名和隐藏
- Version 0.1.200 HG-257：适配 Hermes 会话归档、删除和重命名，补齐安全状态核对。
- Version 0.1.199 语音输入支持断网继续录音、原录音重试及本机恢复。
- Version 0.1.198 优化聊天页发送按钮尺寸与空输入状态，保留48dp触达，改善深色视觉层次。
- Version 0.1.197 统一聊天发送／停止按钮为中性灰黑与细上箭头，保持48dp；默认项目列表隐藏重复根路径。
- Version 0.1.196 fixes grouped session ghost rows (HG-252) and updates MissionGo feedback SDK to
  0.2.8 with separate camera/share providers. Physical-device acceptance remains outstanding.
- Version 0.1.195 renders upstream `::preview{file="…"}` inline HTML charts from Mac-started
  conversations as isolated cards (opaque origin, no network, no bridge) with a full-screen
  interactive view; adds HR-PREVIEW-001/002.
- Version 0.1.194 restores complete filtered session lists and older phone-local pins (HG-251), with
  atomic pagination and route isolation.
- Version 0.1.193 preserves original sent filenames for cards and external open/share, restores
  phone-local copies across history refresh and cold reopen, and safely resolves recorded
  history-reference aliases (HG-249).
- Version 0.1.192 修复会话归档无响应（HG-250）与定时任务编辑保存失效；适配 Hermes 0.22.5 写围栏
- Version 0.1.191 HG-249: files sent from this phone now open from the kept local copy
  (deterministic download-cache slot) instead of re-fetching from the Mac, so a missing upstream
  upload no longer fails with HR-FILE-005; previously downloaded files also open locally. Absorbs
  the orphaned 0.1.97 release notes.
- Version 0.1.190 fixes HG-248 connection recheck progress/results and stopped recovery while
  preserving account/device repair gates; includes HG-246/HG-247 unified video-note actions,
  saved-note markers and simplified cache/buffer status, plus decimal file-size presentation.
- Version 0.1.189 修复视频批注返回反复弹框，完成后直接汇总导出；独立草稿管理及近似时间说明。
- Version 0.1.188 视频批注连续打点与片段选择、保存后继续播放及独立草稿恢复。
- Version 0.1.187 HG-244：拥塞状态分层、聊天入口保留及文件空闲预算对齐。
- Version 0.1.186 视频时间点与区间批注、本机草稿恢复和 Markdown 反馈；加入播放器实时缓冲速度及未知发送结果的状态恢复。
- Version 0.1.185 adds model favorites/visibility sync for compatible Hermes instances, confirmed
  legacy import and owner-only writes; upstream Hermes support is required and older runtimes retain
  independent mode.
- Version 0.1.184 fixes long approval content hiding decision buttons (HG-239). Actions stay fixed
  at the bottom while command, description and grants scroll independently; standard scopes and
  elevated slide confirmation remain unchanged.
- Version 0.1.183 Version 0.1.183 修复投递结果未知阻挡历史同步，保留防重复规则，补齐账号心跳并退役 Android 旧式连接。
- Version 0.1.182 adds video speed selection, held acceleration and foreground whole-file precaching
  with bounded playback buffers; includes live update progress and adaptive video read-ahead.
- Version 0.1.181 Updates video playback and shared preview caching (#649): auto-hiding controls,
  buffered timeline, seek target, landscape fullscreen/replay, pause-frame and scoped playback
  recovery; Settings adds a default 3 GiB shared pool with 1/3/5 GiB choices, usage/manual clear,
  access-based eviction, 30-day expiry and low-storage recovery. Protects bounded active fragments
  and leaves complete downloads intact. Mac transfer-rate configuration remains an independent
  operator setting.
- Version 0.1.180 HG-236: adaptive parallel video read-ahead on compatible file channels, with
  bounded memory, cache reuse, coordinated renewal and cancellation on pause/seek/background.
  Original quality and legacy single-range compatibility are preserved. No Gateway, Connector,
  Desktop release or server rate change is included.
- Version 0.1.179 adds conversation artifacts with source navigation, current-file semantics and
  recoverable full-history collection (HG-233).
- Version 0.1.178 improves attachment download throughput with negotiated concurrency and adaptive
  chunks, and reduces video cache I/O (HG-232).
- Version 0.1.177 starts reasoning folded and shows full running status until visible answer prose
  begins, retaining manual disclosure and the latest-tool preview (HG-230).
- Version 0.1.176 previews live reasoning, folds it at completion while preserving manual choices,
  previews the latest tool and opens full status text (HG-230); stabilizes attachment cards and
  identifies HTML files (HG-227).
- Version 0.1.175 restores compacted conversation history, continuous image zoom, resumable app
  updates and in-app video playback (HG-224/HG-225/HG-223/HG-222).
- Version 0.1.174 adds durable resumable attachment downloads over a separate file channel with
  size/type metadata, and includes the merged history/search and unsent-message improvements. Large
  files require Download before external Open/Share; Gateway and Connector must be updated first
  (HG-222).
- Version 0.1.173 fixes durable-session recovery after reclamation, bounds send preparation,
  preserves cancelled unsent messages and attachments, and reconciles completed replies without
  duplicate prompt replay (HG-211, HG-213, HG-214).
- Version 0.1.172 settles chat re-entry before revealing content and restores existing output
  without replaying the typewriter; bounds saved session UI caches and retries failed attachments
  from retained disk copies with a longer upload timeout.
- Version 0.1.171 moves automatic table charts into fullscreen with collapsed adjustments,
  source-table chat cards, per-table preferences, complete-data pages and touch panning (HG-205).
  It also adds five-minute voice input, a final countdown, draft retention at the limit and clearer
  failure messages (HG-206); Gateway 0.4.33 must be deployed before this package.
- Version 0.1.170 fixes HG-198: image previews resolve from the complete displayed assistant answer
  and keep stable selection across history refresh.
- Version 0.1.169 Fix Automatic split layout on unfolded phone windows below 840dp by using the
  actual pane width budget; retain drafts and saved width through fold-size changes.
- Version 0.1.168 adds adaptive tablet/foldable split conversations, adjustable list width and
  scoped chat-state restoration (HG-197).
- Version 0.1.167 fixes voice auto-send to include the existing draft and every staged image or file
  (HG-196), with complete retry and input retention while attachments are preparing or the
  connection is unavailable.
- Version 0.1.166 fixes voice auto-send to include the existing draft and every staged image or file
  (HG-196), with complete retry and input retention while attachments are preparing or the
  connection is unavailable.
- Version 0.1.165 fixes HG-195: streamed Markdown updates retain the last rendered content while
  parsing, preventing transient blank content and bottom-follow jumps.
- Version 0.1.164 keeps output haptics aligned with the visible completion tail, including async
  Markdown, while Stop/interruption/error remain silent.
- Version 0.1.163 adds Diagnostics output-haptics tuning with system/custom modes,
  interval/duration/strength controls, finite previews, persistent device defaults and versioned
  parameter copying (HG-187). Custom pulses require amplitude control and respect system touch
  settings. Built-in tick/100ms stays until the user chooses final values.
- Version 0.1.162 语音输入采音启动与取消/转文字/发送动作切换触觉，边缘缓冲及一致松手提示（HG-188）。
- Version 0.1.161 修复输出正文持续增长时触感不触发，调整系统短促触觉兼容性并补充实际渲染回归覆盖。
- Version 0.1.160 adds default-on, system-respecting output haptics for newly visible assistant
  prose (HG-187), with no replay after scrolling, waiting or lifecycle changes and retryable local
  preference failures.
- Version 0.1.159 attributes a stuck attachment upload in the diagnostics and lets an unsent message
  be withdrawn (HG-161/162).
- Version 0.1.158 speeds up in-chat model switching (HG-121), marks GitHub links (HG-154), and shows
  child-agent status (HG-158).
- Version 0.1.157 syncs phone and PC session run states through the shared Gateway snapshot (HG-155)
- Version 0.1.156 judges the hold-to-talk release by the drawn swipe targets and buzzes on entering
  one (HG-153), stops agent prewarm from marking a session unread (HG-150), and names the failing
  link in connection errors from one shared catalogue (HG-151/152)
- HG-155 aligns an open phone conversation's running and waiting state with the same read-only
  Hermes `session.active_list` snapshot used by the PC and Connector. Delayed progress after a
  completion cannot restart the timer; a foreground status check never attaches to a PC-owned run.
- Version 0.1.155 supports 50 MiB picker and shared files, sends PDFs with file.attach, and bounds
  upload memory (HG-145)
- Version 0.1.154 redesigns the voice input interface (HG-146): the voice bar keeps the keyboard
  bar's layout of keyboard toggle, hold-to-talk pill and add button, hold-to-talk opens a
  full-screen recording overlay with a live clock, waveform and transcript plus cancel /
  speech-to-text targets, and that add button becomes stop while a voice run is generating.
- Version 0.1.153 Version 0.1.153 makes voice input actually work (HG-144): the session disposer
  cancelled every voice session one recomposition after it started, so recognition never ran;
  0.1.152 bounded-wait defence exposed it. Also carries cross-device transcript sync fixes
  (HG-141/142/143).
- Version 0.1.152 Version 0.1.152 bounds the voice recognition wait (HG-144): the finishing banner
  is tappable to cancel, a 20s backstop clears a lost-callback hang, and the voice path logs
  diagnosable bookends.
- Version 0.1.151 ships Doubao streaming voice input, including live transcription and corrected
  audio sequencing; 0.1.150 was canceled before publication.
- Version 0.1.150 was reserved for Doubao streaming voice input but canceled before publication
  after the live provider smoke exposed incorrect first-audio sequencing.
- Version 0.1.149 Version 0.1.149 failure diagnostics now name the network (wifi/cellular/vpn) they
  failed on (HG-140).
- Version 0.1.148 adds bounded startup retries and clear connection diagnostics for HG-139.
- Version 0.1.147 Android 0.1.147：冷启动恢复「已完成」结论前先核对未读标记，早已看过的旧结论不再反复出现（HG-138）。
- Version 0.1.146 Android 0.1.146：修复冷启动后会话列表重复显示「已完成」的问题（HG-137）。
- Version 0.1.145 改进 @url: 链接显示、应用图标及历史长内容加载。
- Version 0.1.144 修复新建会话与视频预览问题，改进模型切换体验及跨端诊断日志。
- Version 0.1.143 修复从会话列表进入会话不显示电脑端新消息、需手动刷新的问题；本地遗留的失败消息不再卡住自动同步（HG-124）
- Version 0.1.142 PC 端新消息自动同步到已打开的会话页；粘贴链接的会话不再把网页正文显示成你输入的内容（HG-124/HG-125）
- Version 0.1.141 Version 0.1.141
  会话列表与聊天记录改为分页加载并合并刷新，打开会话先显示最近消息、上滑加载更早内容（HG-104）；修复账号模式下本机记录缓存不生效。
- Version 0.1.140 FCM real-time push for account-mode phones with Google Play services (HG-94);
  streamed chat content stays continuous (HG-96).
- Version 0.1.139 修复 Relay/Connector 卡死请求的自动回收与离线状态恢复，并支持聊天正文原位选字复制。
- Version 0.1.138 Mac 端 Hermes 不兼容时在状态条给出错误码与受影响功能
- Version 0.1.137 兼容新版 Hermes 的审批与追问协议、会话与发图参数，修复相册缩略图
- Version 0.1.136 会话跨端占用可重试恢复，选图器升级为九张与四列相册，定时任务触发会核对后台状态
- Version 0.1.135 内部自动化会话不再混入会话、归档、搜索与机器人分段
- Version 0.1.134 跨端占用改为只读、运行态会主动校准，图片密集历史不再拖垮连接；并更新图库、加载与会话交互
- Version 0.1.133 历史加载失败按成因分类，不再一律显示同一个错误码
- Version 0.1.132 超大附件会话不再拖垮连接；PDF 改按文件发送
- Version 0.1.131 未读徽标不再凭空出现、带图会话历史能打开、停止按钮与新建会话失败都会说明原因，并为华为/荣耀补上桌面图标未读角标。
- Version 0.1.130 会话跑完后手机不再一直转圈，带图片的会话历史与下拉刷新不再同步不上
- Version 0.1.129 PDF 附件失败改说 Mac 缺渲染依赖并收回无效重试，会话运行状态不再漏判，长等待显示已运行时长
- Version 0.1.128 会话列表按真机定稿整体回松一档
- Version 0.1.127 会话列表新增「昨天」分组与三档时间色柱，多图缩略图完整显示并变小，修复已发图片事后消失、切换 Mac 后抽屉不更新，定时任务告警条跳转与操作失败错误码
- Version 0.1.126 会话列表分组标题改为着色胶囊，并修复账号异常时的修复入口
- Version 0.1.125 Version 0.1.125 登录独立成页并说明被动退出原因，搜索态收起输入区、命中不再套蓝框
- Version 0.1.124 Version 0.1.124 聊天内搜索三处调整、表格内联图标、代码块示例不再变附件、连接卡死修复，并补记 0.1.98/0.1.120/0.1.121
  漏掉的四条
- Version 0.1.123 新增添加会话与分享到会话，草稿跨重启保留，新会话顶栏收敛，聊天内搜索与定时任务改版
- Version 0.1.122 会话列表整体收紧、状态跨重启保留，设置页与聊天更多菜单精简
- Version 0.1.121 恢复「反馈与建议」入口，补充会话回收修复说明，并统一模型等待动画
- Version 0.1.120 重做模型选择器（设计基线），并修复会话列表调参面板的行距一档无效
- Version 0.1.119 修复开发 Relay 停止后消息无法发送，并让冷启动连接错误进入账号登录
- Version 0.1.118 修复本地开发连接残留导致消息 SESS-007、且邮箱账号登录无法回到公网 Relay 的问题。
- Version 0.1.117 会话列表按 Stitch 设计稿重做尺寸与配色（标题字重区分未读、等宽副行、四色分组竖杠、56dp
  顶栏），修掉顶栏被状态栏压扁的真机缺陷，并临时加入一个会话列表调参页用于定参数。
- Version 0.1.116 会话列表按设计稿对齐：修掉空状态行造成的异常空白，正在运行/等待处理/加载圈/分组头/提示条五处配色，以及行内三档字的行高字重；新增设计一致性测试（17 色 + 5
  字体档）。
- Version 0.1.115 finishes the job 0.1.114 started. That release repainted the app but left two
  systems untouched, because neither was ever in a re-skin's scope: the type scale and the
  segmented switch. Text now sets the way the design does — tighter at 16sp and above where it
  used to be looser, and one weight heavier on titles and labels, so hierarchy comes from weight
  instead of size alone. Session rows finally read as a title with a subtitle rather than two
  competing lines: the title steps down to 15sp and the subline to 12sp, and all four lists that
  show that line — chats, search, a project's chats, the archive — get the same one, because they
  were quietly disagreeing. The switch between 会话 and 机器人 stops being a slab of brand blue
  and becomes a raised chip on a sunken track, with its icons back now that there are two segments
  instead of four; five other screens carried hand-made copies of the old switch and now share the
  real one, so they cannot drift apart again. Nothing about colour changed in this release.
- Version 0.1.114 repaints the whole app on warm paper. The ground moves from a cool near-white to
  #FAF9F5, and pure white is promoted to the raised layer: cards, sheets and menus now sit BRIGHTER
  than the page instead of one shade darker. Dark mode moves to a warm obsidian. Session groups
  finally read at a glance — each header carries a small leading bar, and only 需要你处理 is
  coloured, because a time range is not something that needs you. Counts became chips, the incident
  banner became an inset card, and the new-chat button turned a neutral near-black so the one thing
  that creates is not another blue thing among the blues that report state. Three colour faults are
  fixed along the way, two of which predate this release: raised surfaces used to pick up a blue
  cast from an undefined tint token; status colours picked the wrong light/dark tier whenever the
  app was set to Dark on a phone set to Light, leaving "已完成" and "运行失败" below the readable
  contrast floor; and the home-screen widget still wore the mint green retired back in 0.1.61.
- Version 0.1.113 completes the Android side of Hermes GO account binding. Email-code login now
  discovers the Mac already bound by Hermes Go Desktop through the production single-binding
  contract, then carries both REST and WebSocket traffic over the account bearer session. A working
  legacy connection stays active until that account route has passed its probe; the pending handoff
  survives an app restart, and the app switches transport only after the device and route mode can
  be committed together. The capability gate keeps the same build compatible with the future
  explicit multi-device routes without calling those disabled endpoints in today's rollout. This
  release also restores the public notes for the diagnostic-session filtering work that shipped in
  0.1.97 but was omitted from the update index.
- Version 0.1.112 turns a project into something you can actually make. Until now a project was
  a folder that happened to hold chats: it had no name of its own, no colour or glyph, could not
  span two folders, and did not exist at all until something ran inside it. Hermes has had
  first-class projects the whole time and the phone simply never read them. 项目 now shows the
  Mac's own list and can edit it — create a project (name, glyph, colour and a folder you browse
  to on the Mac), rename or restyle it, add and remove folders and choose which one new chats are
  created in. Removing one is called 移除分组, not 删除, because that is what it does: the project
  row goes away while every chat, folder and file stays exactly where it was, and the folder comes
  straight back as an auto-detected project. Glyphs and colours are the desktop's own, so a
  project styled on the phone looks the same over there. One limit worth knowing: Hermes keeps
  projects per installation rather than per identity, so this list belongs to the default identity
  — switch to another one and 项目 stays the read-only folder view it has always been.
- Version 0.1.111 makes a bot conversation just a conversation. Opening a DingTalk or Slack row
  now opens the ordinary chat screen, and the separate read-only transcript page is gone — it was a
  second renderer over the same history, and it had already missed four things the chat screen
  handled, most recently the timestamps that prompted this. So the times are there, and so is
  everything else the chat screen does. You can also type: the page was read-only on a rationale
  that turned out to be wrong — nothing sent from the phone ever reached the other platform, and
  nothing could, because outbound delivery lives in a process the phone does not talk to. What is
  true is that your message joins the shared conversation context, so the person on the other app
  gets answers shaped by something they never saw; a dialog says that once per channel and then
  stays out of the way. Three older defects went with it: the model chip named the profile's
  default model as though it had answered on DingTalk, copying or exporting a channel transcript
  signed the other person's messages 你, and merely opening one of these conversations spun up a
  runtime on the Mac and started polling it.
- Version 0.1.110 makes the Chats screen shorter. 项目 and 已归档 leave the segment row for a new
  overflow menu beside search, and each becomes a full-screen page — they are low-frequency
  management actions that were competing for width with the list you actually read, and four cells
  on a 390dp screen left 91.5dp each (which is why the English archive label had to be the less
  accurate `Archive`; it is `Archived` again). The row now carries only what is content — which
  batch of chats you are looking at — so it holds 会话 and 机器人, and when no messaging channel is
  configured it does not render at all: the screen is a plain list. Search keeps its top-bar slot,
  because burying it costs a tap without buying any room. A chat opened from Projects or Archived
  returns to that page instead of bouncing home, so reading several chats inside one project stays
  in that project; the drilled-in project is remembered for the session but no longer across
  launches, and creating a chat from inside one still lands in that folder.
- Version 0.1.109 changes almost nothing you can see, and changes what happens after something
  goes wrong. HG-27 arrived with 5,864 diagnostic entries across 31 hours and still could not say
  why a socket had sat in 「正在连接 Relay…」 for a minute: every silent early-return on the
  reconnect path left no trace, and a recovery path failing looks exactly like nothing happening.
  The socket now records the HTTP upgrade completing (which separates "never dialled" from "the
  Relay took the connection and went quiet" — different faults, different owners), every
  connection transition including the way back to Connected, which guard stood the handshake
  watchdog down, who asked for a close and why, and the scheduled reconnect that never ran. When
  the chat banner rises, one line writes the socket's whole internal state; it never carries the
  ticket. Paying for those lines, six repeating shapes that were 41% of the buffer are gone —
  two of them defects: `thinking.delta` had slipped past the streaming filter, and the health
  probe's "only log changes" check compared a value containing the latency, so it had never
  suppressed anything. `/api/status` deliberately stays: "the web calls kept working while the
  socket was stuck" is the contrast that makes a stall readable. Diagnostic logging is now on by
  default in debug builds, because a stall can only be diagnosed if capture was already running —
  the switch in 设置 → 诊断 still turns it off and the choice sticks.
- Version 0.1.108 makes the machine-facing text stop reaching the reader, and gives the two list
  pages the shape the design specifies. The bot transcript no longer decides for itself what a row
  is: it now asks the chat screen the same question the chat screen asks, so the compaction
  carriers, the server-injected `[ASYNC DELEGATION …` scaffolding and the empty turns left behind
  after that text is stripped disappear from a DingTalk conversation the same way they already
  disappeared from your own. Each turn also names the conversation rather than the platform —
  a direct message says 私聊, a group says 群聊 — because Hermes leaves `display_name` blank on
  DMs and the row had nothing else to show. 定时任务 says when a job runs in words: 每天 18:15
  instead of `15 18 * * *`, 每 2 分钟 instead of `*/2 * * * *`; an expression nobody taught it is
  still shown verbatim rather than guessed at. Both 消息渠道 and 定时任务 now match the drawing:
  one leading glyph for the row's kind, one trailing chevron and nothing else in the row, the
  已配置/全部 filter fixed above the list instead of scrolling away with it, and the health strip
  at the top of 定时任务 is now a target — tapping it scrolls to the jobs that need you.
- Version 0.1.107 stops the app assuming everyone reads Chinese, and cleans up two things the
  transcript was showing that nobody wrote. The language setting now leads with 跟随系统 and starts
  there: a Chinese phone gets Chinese, every other phone gets English, where before the stored
  default was the literal string "ZH" and nothing read the device locale at all — an English phone
  opened in Chinese and stayed there until its owner found Settings, in Chinese. Bold now survives
  Chinese punctuation; CommonMark refuses to close a `**` run that sits between a full stop and the
  next word, which is the ordinary shape of a Chinese sentence, so emphasis had been reaching every
  reader as literal asterisks. And a file attached on DingTalk no longer drags Hermes' internal note
  about where the cached copy lives into the person's own message. Separately, a Markdown link
  pointing at a website's own path is no longer mistaken for a file on the Mac: quoting a fetched
  page used to produce an attachment card that could only ever fail to open.
- Version 0.1.106 makes reopening a session immediate and a filed report complete. Transcripts now
  live on disk instead of in a ten-entry memory cache that died with the process, so with a couple
  of hundred sessions an app update or a background eviction no longer made almost every open a
  cold one; the reveal also stopped keying on "is a request running" and now asks "is there
  anything to show", so a transcript already in hand is no longer held behind a skeleton until the
  network answers. The bot transcript renders Hermes' markdown instead of delivering tables as rows
  of pipes, and each turn now names whoever was speaking on the other platform. A feedback report
  carries the whole rolling diagnostic log as an attachment rather than the last 500 lines, and a
  reported crash carries the untrimmed trace; the inline entries and the trimmed description stay,
  because attachment upload happens after the item is created and a refused file must not leave a
  report with nothing in it.
- Version 0.1.105 finishes the messaging-channel work. The channels page in 设置 opens on the
  channels this Hermes actually has, with the full catalogue one segment away, and a configured
  channel now has its own page: health with Hermes' own error text as detail, the delivery target
  both scheduled delivery and a session handoff land on, and links to its conversations and to the
  jobs that depend on it. The scheduled-jobs list is brought in line with the other two — grouped
  needs-you-first, Material's filled glyphs dropped for a status dot on StatusColors (the brand
  blue had been doubling as a success colour), and every row now says where its result goes. A job
  can finally be told where to deliver from the phone, with channels that have no target shown but
  not selectable. A channel that stops connecting raises a notification once, riding the existing
  fifteen-minute wake-up rather than a timer of its own, and the home screen's single alert slot
  merges channel and job trouble root-cause-first. A conversation can be moved to a channel from
  the chat's overflow menu, with every consequence stated before the tap. §5.16 of docs/DESIGN.md
  now records the whole design.
- Version 0.1.104 gives testers a way to report from inside the app. The card page gains 反馈与建议
  after app updates, and the crash screen gains 上报 next to Share. A report carries what the device
  already knew and previously had no way to send: build and version, model and OS, the screen you
  were on, and a snapshot of the diagnostic log when you had it running — so a bug no longer arrives
  as a screenshot and a sentence. The crash path goes through a queue that survives the process, so a
  crash with no network still reports once there is one. The entry points are absent, rather than
  broken, in a build with no feedback configuration. Diagnostic redaction was strengthened on the way
  in: the rule set now covers `Authorization: Bearer <credential>`, whose credential the old pattern
  left in the clear because it stopped at the first space.
- Version 0.1.103 stops Hermes' context-compaction handoff from being read as conversation. When a
  conversation outgrows its context window Hermes compacts the earlier turns and carries the
  handoff through the same user-role channel a person's messages use; upstream strips it before
  showing a transcript, the dashboard REST history does not, and nothing on this side was
  projecting it — so every compacted conversation showed a wall of English machine scaffolding.
  A carrier can hold real conversation, so the projection keeps the prior tail before the
  delimiter and the live message after the legacy end marker, and drops only a carrier left
  holding nothing; matching is anchored at content start so a person quoting a marker still says
  something real. The delimiters are pinned by HermesContractTest. The home screen's alert slot
  also merges channel and scheduled-job trouble root-cause-first: a channel that is down absorbs
  the deliveries it swallowed and says so, instead of one outage counting four times across two
  screens.
- Version 0.1.102 makes Hermes' other conversations visible. A fourth Chats segment, 机器人, lists
  what Hermes has been saying on DingTalk, Slack and the rest — grouped by channel, appearing only
  once a channel exists and stepping aside when the last one goes. Those transcripts are read-only
  by nature: Hermes is a bot over there, so nothing sent from the phone could appear as you.
  The channels page in 设置 gained the two things that made its switch meaningless — a gateway
  restart (saving only writes config; adapters stay untouched until the gateway comes back) and a
  connection test — plus grouping that puts a broken channel above twenty working ones. Its status
  light no longer lies: it reads Hermes' own `state` instead of inferring "connected" from an
  enabled flag and a live gateway, so 待重启 and 启动失败 stop showing green. A scheduled job whose
  run succeeded but whose output never reached its channel (`delivery_failed`) is finally an alert
  instead of a clean row, and raw English server tokens no longer reach the user as primary text.
- Version 0.1.101 merges two consecutive tool calls into one group instead of two cards, restores
  the missing times in 我的提问 (Hermes always sent them under the column name `timestamp`; the
  client was reading a `created_at` that upstream never emits, so every message loaded from history
  arrived timeless), and reworks the chat top bar: 新建对话 takes the icon slot, search moves to the
  head of the 更多 menu, and 归档对话 joins it. Archiving now confirms first, in the chat and in the
  sessions list alike.
- Version 0.1.100 quiets a finished turn. The reasoning toggle and the folded tool-call summary
  drop their chip and card borders for one grey line each, with click behaviour unchanged; a task
  list stops claiming an item is in progress once the run has ended; and Hermes' context-compression
  scaffolding is no longer rendered as if the user had typed it. That last one cuts the scaffolding
  off the message rather than hiding the message, because upstream appends it to a real user turn.
- Version 0.1.99 fixes five reported defects. Sharing a transcript as a Markdown file could do
  nothing at all — the export ran on a coroutine scope the share sheet cancelled on its way out,
  taking the failure toast with it. Pinned sessions that looked lost were being inserted above an
  already-anchored list, so the list now waits for the pin set before its first frame and follows a
  session you just pinned. A file card opens from anywhere on the card, not only from a small icon.
  The version record no longer hides the notes of the build you are running. The two halves of the
  stat card are top-aligned, so a wrapped latency line stops pushing the other half down. It also
  carries the previously unreleased HG-1 and HG-10 fixes and the shared diagnostic log.
- Version 0.1.98 identifies this app to Hermes as its own client (`source=hermes_remote`) on
  session create and resume, so the agent stops receiving the terminal capability block that
  told it attachments were impossible here; the matching text lives in the Mac's
  `platform_hints` config (docs/HERMES_CONTRACT.md). It also documents the artifact-download
  error codes (HR-FILE-003..007) and the Connector's refusal logging, which shipped in 0.1.97
  without a release note.
- Version 0.1.95 moves an assistant reply's file attachment below the reply text, so a long
  report no longer scrolls its download card out of view, and records attachments in both the
  Markdown and long-image transcript exports, which previously dropped them entirely.
- Version 0.1.91 keeps a running task connected while you switch away, and stops reporting outages
  the task never noticed. Backgrounding the app mid-run used to drop the socket 45 seconds later
  and greet you with "reconnecting" on your return: the notification switch was evaluated before
  the active-run rule and defaults to off, an intermediate `message.complete` released the phone's
  claim on a run whose background processes were still working, and a foreground-service start
  refused by Android 12+ killed the whole monitoring loop. A run this phone owns — one it started,
  or one whose chat is open — now holds the connection regardless of the notification switch, with
  Power saving still able to opt out. When a run keeps the connection with notifications off, a
  silent ongoing card says so, and Background monitoring stays reachable so that choice can be
  reversed. The chat banner waits out a short grace before announcing anything, timed only while
  the chat is on screen, so a brief switch away says nothing at all; an interruption that heals
  itself is styled as progress rather than failure. Reconnecting no longer re-downloads the
  transcript of an idle chat that merely happened to be open, and the WebSocket ping window widened
  from 20s to 45s so a sleeping device stops killing its own healthy socket.
- Version 0.1.90 rebuilds the usage page and gives the app one loading language. The usage figures
  used to contradict each other: the headline summed Hermes's main-agent rows while the model list
  underneath already included auxiliary calls, so the rows added up to more than the total. Both
  now derive from one response and the split is stated outright. 本周用量 means seven calendar days
  rather than the last seven days that happened to have traffic, and the chart plots real dates
  instead of spacing unequal gaps evenly. The window is selectable (7 / 30 / 90); the trend has an
  axis and opens a per-day breakdown on tap; auxiliary spend is broken out by task, answering what
  context compression actually costs; cost is isolated at the bottom with a sheet explaining what
  it excludes, and it follows Hermes's own switch when that is turned off. An offline Mac and a
  timed-out request now say so instead of sharing one generic failure, and a profile with no usage
  gets an empty state rather than zeros that looked identical to a broken connector. Loading is now
  one system derived from the launcher icon — light moving over a still shape, on a single period
  and a 250ms reveal gate, replacing every bare spinner. The assistant body gets a spacing and type
  contract, and links opened from an answer no longer crash on a device with no browser.
- Version 0.1.89 stops the app from re-downloading a conversation it already has, and stops a
  routine reconnect from hiding the conversation behind the launch screen. Chat open, history
  reconciliation, foreground recovery and the startup coordinator used to wake together after a
  reconnect and each fetch the same transcript: one 0.5 MB conversation was pulled 144 times in a
  day, up to seven times in five seconds for a single screen recovery, and every fetch the phone
  abandoned stalled the Connector for a further 30 seconds. Identical in-flight fetches now share
  one round trip, and the history reconciliation ladder stops as soon as a snapshot is accepted
  instead of running all four rungs. The startup gate no longer renders for a warm reconnect: the
  conversation keeps the screen with the content it already committed while the socket comes back
  on its own backoff, and only a cold start or a real failure takes the screen. A blip shorter than
  three seconds now costs nothing at all.
- Version 0.1.88 adds session search and transcript sharing. Search V1 runs automatically as you
  type, across session titles and message bodies, and returns enriched hits that anchor to the exact
  message rather than the session; CJK queries are quoted so a Chinese phrase is matched as a phrase
  instead of being split into characters, and a failed search surfaces `HR-SEARCH-001` with a retry
  instead of an empty list. Opening a result hands the query to the chat, which marks every substring
  occurrence, auto-expands collapsed content around a hit, and keeps a search bar in the top bar for
  searching inside the open conversation. A conversation can now be shared as plain text, as a
  Markdown file, or as an image. A new chat opens on a greeting empty state instead of a blank
  transcript. Landing feedback is outline-only, and sheet gestures are off as a global rule: list
  scrolling never collapses or dismisses a sheet, which closes only from the grab area, the scrim, or
  the back key.
- Version 0.1.87 makes both halves of the card page's stats block real entries. 本周用量 had
  been silently tappable with no chevron while 远程设备 was inert; now each half carries its own
  16dp chevron and destination (usage, and the relay/token screen until a device page exists), and
  the ripple covers a whole half because the padding moved inside the clickable. Cell side padding
  drops to 14dp so the 23sp value keeps full size next to the new chevron.
- Version 0.1.86 redesigns the chat's 我的提问 sheet around the user task of returning to any
  turn in a long chat. Rows carry a 26dp ordinal circle, the prompt, a time only when the message
  has one (gateway history carries no timestamps, which had collapsed the old rows into plain
  text), and a thin chevron; the current row is a primaryContainer block with a filled ordinal and
  no extra label (TalkBack gets a state description), and the sheet opens with two rows above it.
  The header is centred with the prompt count as subtitle and 回到最新 on the right. Jumping
  highlights the landed prompt for 1.5 s; the pill carries its list segment from three groups on
  and long-pressing it opens the list. Design contract in `docs/DESIGN.md` §5.4, mockup under
  `docs/design/prompt-list-redesign.html`; device-verified on the HONOR phone.
- Version 0.1.85 finishes the turn-jump fix: 0.1.84 could still end a far jump at the bottom of
  the chat, because the turns below the target compose a line or two tall until their Markdown
  parses and the first placement clamped the list before they grew. The settle loop now keeps
  re-placing the target from its last known size while the neighbours grow (bounded to 24 frames
  at a clamped end), verified on the HONOR phone and by a `TurnJumpAlignTest` case that fails on
  0.1.84. It also stops `GatewayConnectionService` crashing with
  ForegroundServiceDidNotStartInTimeException on a fast background/foreground flip: a stop requested
  while a foreground start is pending is deferred until `startForeground()` has run
  (`ForegroundStartGate`, covered by `ForegroundStartGateTest`).
- Version 0.1.84 fixes the turn-jump pill freezing the chat. Jumping to a prompt in the last one
  or two turns — the usual target when reading near the bottom — left the list clamped at its
  end, and the settle loop bounced every frame between placing the target at the bottom and a
  relative scroll that could not move, flickering for ~3 s while swallowing touches. Corrections
  are now absolute `scrollToItem` calls that stop as soon as the list is at the needed end
  (device-reproduced with per-frame logging and covered by `TurnJumpAlignTest`). The startup
  entrance also starts at 2× so the icon is continuous with the system splash glyph.
- Version 0.1.83 fixes the avatar photo that never refreshed once replaced (the decoded bitmap
  was kept across cache-key changes, so the identity preview stayed on the first photo and the
  list header disagreed with the card page) and tidies four interactions. Terminal run verdicts
  now clear when the chat is opened: a stop pressed in the app leaves no status at all, remote
  interruptions and failures persist only until seen, and 已中断 / 运行失败 rows drop their dot.
  The pinned marker moves from ListItem's leading slot into the subline as a 14dp stroke pin so
  every title shares one left edge (search title matches carry it too). The chat's turn-jump pill
  fades 1.5 s after the list settles and returns on the next scroll. The identity settings page
  pins 保存 to a bottom bar (new DESIGN.md §5.12) and shows the profile name as the display-name
  placeholder without a floating label. JVM tests and screenshot goldens cover the first four;
  the identity page layout and the 0.1.82 splash handoff still need a device pass.
- Version 0.1.82 redesigns the startup gate around the wordmark: a 144dp icon over a bold
  `HERMES GO` lockup anchored at 22.5% of the screen, with the status line and a 144dp progress bar
  grouped beneath it and the version line at the bottom. Status is withheld for 700 ms and never
  shown when the gate is ready before then, six phase strings collapse to three, the dot animation
  goes, the icon lands in from the system splash and the gate fades out while the first screen
  rises in. The gate now follows the app theme with a dark `#0D141B` background and a `values-night`
  twin of the window colour; failure hides the bar, prints the HR code on its own line, and uses
  centred 240dp actions; short/landscape screens get a compact row layout. Design contract in
  `docs/DESIGN.md` §5.11 with the mockup under `docs/design/`. Verified with JVM tests and
  Roborazzi goldens only; the device run reached Setup because the test phone had no stored Relay
  configuration, so the on-device splash handoff still needs verification.
- Version 0.1.81 adds per-profile identity personalisation, kept on the phone until account sync
  exists. Each Hermes profile can carry a display name (the profile name moves to the subline on
  the card page and the picker), a photo (system Photo Picker, centre-cropped to a 512px WebP under
  the app's private avatars directory), a colour from the swatches or a hue slider whose saturation
  and lightness stay locked so white initials keep their contrast, and a solid or outline lettered
  style (outline lifts its hue on dark surfaces). A new 身份设置 screen — opened from the pencil on
  each picker row — previews the draft on a 96dp avatar, saves explicitly, and asks before
  discarding; the old palette button and colour sheet are gone. Notifications use the custom
  colour as their accent. Colours chosen in earlier versions migrate automatically. New error codes
  HR-MEDIA-002 (photo could not be read) and HR-STORE-001 (identity settings could not be saved).
- Version 0.1.80 reworks the notification shade into one card per session. WebSocket and Relay
  inbox events fold into the session runtime store first and a single projector turns each
  session's phase into its one card (running → needs approval / needs your answer → done or
  failed), so nothing stacks and an inbox replay of an already delivered completion is a no-op.
  Every card names the task (session title), carries identity · state in the header, tints the
  small-icon circle with the profile's avatar colour, shows the real event time (a live timer
  while running, todo progress and Android 16 Live Update promotion), puts error codes and
  durations on the last body line, and ships a redacted lock-screen version. Approval cards keep
  Allow once / This session / Deny (elevated: Deny / Open); clarify cards with up to two choices
  offer the choices as buttons plus Reply; done cards quote the reply and duration; failures get
  their own channel and settings toggle. The chat being viewed gets no card, cards elsewhere in
  the foreground app are silent, answering anywhere clears the card, swiped cards stay gone until
  the state changes, and shade actions show Working… / HR-NOTIF-001 feedback. Channels are
  renamed (attention, completed, failures, run_progress, service, updates), so per-channel
  settings from earlier versions are reset once. New codes: HR-SYNC-002, HR-NOTIF-001.
- Version 0.1.79 makes every session say which project it belongs to and fixes where new chats
  land. List, archived and search rows share one subline (folder glyph + project · model; the
  default project shows the model alone), and the multi-profile "身份：xxx" text is gone. The
  Projects segment lists the gateway launch directory as the always-first 默认项目 with last-active
  sublines and chevrons; drilling in shows the path and branch · model rows, with a one-time
  notice that the FAB now creates in that project (the Sessions FAB creates in the default
  project). Sessions can be moved between projects from the long-press menu or the new chat
  top-bar subtitle (project · branch, live from session.info) via session.workspace.move, with
  HR-SESS-003/004/005/006 covering missing folders, busy sessions, failures and silent
  fallbacks. Bottom-sheet titles are left-aligned everywhere, including the model selector.
- Version 0.1.78 is the sheet-polish release: the full M3 surfaceContainer family is defined in
  both themes (cool blue-tinted), removing the purple baseline cast from every bottom sheet,
  menu and dialog; all sheets adopt hermesSheetState (skipPartiallyExpanded) so they size to
  content and never open half-way; the model sheet gets a centered title, a merged model +
  reasoning-effort status card, a filled search field, and handle-only dismissal (list scrolling
  can no longer close it); and the sessions list reveals newly promoted 需要你处理 rows —
  auto-scrolling near the top, or floating a tappable ↑ pill when the reader is deep in the list.
- Version 0.1.77 stops covering the status bar and silences injected protocol turns. The app now
  declares edge-to-edge explicitly and drives status/navigation-bar icon appearance from the app's
  own theme (dark icons over the light UI even when the OS is in dark mode), so the clock and
  signal cluster stay visible. Server-injected system turns (async delegation reports, model
  switches, crash resumes) render as one-line centered timeline notes — expandable into a
  collapsed monospace card when they carry a body — instead of half-screen user bubbles;
  display_kind=hidden rows leave the transcript entirely and unknown future markers degrade to a
  quiet generic note.
- Version 0.1.76 rebuilds App updates around one safe recommended version: opening the page checks
  automatically while any local download recovers independently, history is read-only, and only the
  manifest latest can download/install. Downloading now has queued, paused, cancelling, retry and
  cleanup recovery states, APK/index resource limits, precise diagnostics, accessible state changes,
  and light/dark/large-font screenshot coverage. The release pipeline now validates APK minSdk,
  isolates release credentials, pins CI Actions, and serializes publication with a kernel lock.
- Version 0.1.75 fixes the root cause of decision-card answers arriving empty (verified live
  against the production Hermes): newer Hermes emits every clarify as a questions[] batch, so a
  single question is a one-element batch. Answering it without question_id released the agent's
  wait but the batch parser read an empty user_response. The respond now carries question_id
  whenever the wire provided a real qid, regardless of batch size; legacy no-qid payloads keep
  the old shape for older servers.
- Version 0.1.74 makes a lost decision-card answer visible and traceable: clarify.respond's
  server status is now read back, an answer that lands on an expired request appends an
  HR-CLARIFY-001 chat notice (instead of silently looking delivered) and the diagnostics log
  records the request id, answer length, and respond status/failure for every clarify exchange.
- Version 0.1.73 finishes the residual viewport and refresh pass: fold/unfold, rotation, and
  fullscreen-table returns first recover the stable conversation turn, then align the same semantic
  Markdown or table row across width changes and only release the anchor after several stable frames.
  Manual refresh no longer remounts the entire transcript — identical history stays pixel-still,
  changed stable-id rows update in place and restore the reading position, and queued refresh during
  streaming remains intact. The chat header also tightens its back/search/More icon spacing without
  shrinking or overlapping their 48dp touch targets, and shortens the Chinese refresh/copy labels.
- Version 0.1.72 hardens the decision card round-trip: single-select now works in two steps
  (tap to select, explicit Confirm to submit) matching multi-select, a failed clarify.respond
  restores the card for retry instead of silently dropping the answer, the parser falls back to
  clarify_id/requestId when request_id is absent, and the clarify path logs request ids and
  respond outcomes to the diagnostics log for on-device evidence.
- Version 0.1.71 ships the structured decision card: clarify questions render their upstream
  choices (single-tap answer, multi-select confirm, batch step-through with per-question
  locking), the free-text Other path is always present, skip is explicit (no more silent
  empty-answer on outside tap), and clarify notifications preview numbered choices so an
  inline reply of a number selects an option.
- Version 0.1.69 completes the residual chat-motion pass: authoritative history remains behind a
  softly sweeping skeleton until Markdown and reverseLayout stay geometrically stable, then enters
  through a short crossfade without exposing an intermediate user-bubble frame. Fold/unfold and
  full-screen table returns restore the reader's relative position inside the same semantic block
  across several stable frames instead of reusing a stale pixel offset. Live Markdown and the
  background-process slot animate measured height changes from the bottom edge, preventing the
  remaining small bidirectional steps during typewriter output and final settlement.
- Version 0.1.68 stabilizes the entire chat lifecycle: opening conversations is serialized onto one
  canonical navigation destination, back always returns directly to Chats, and profile switches can
  no longer race pending opens. Initial history, live typewriter output, and completion now share one
  stable presentation pipeline, eliminating entry flashes, streaming rewinds, and end-of-run jumps.
  Semantic viewport anchors preserve the exact reading position across fold/unfold, configuration
  changes, and full-screen table viewing; the jump-to-bottom control cannot intercept a fling while
  hidden. Redacted navigation breadcrumbs are also attached to crash reports for future diagnosis.
- Version 0.1.67 refines the session list: the segmented control drops its selected checkmark
  (labels no longer shift on switch), Recent splits into 今天 / 前 7 天 / 更早 (rolling 7-day
  window, newest-first inside each collapsible group), project folders become 1.7dp stroke
  outlines with the project colour on the line, and archived rows get the matching stroke
  archive-box leading icon, lose their dividers and trailing button, and gain a long-press
  sheet with unarchive and delete (restoring the delete action lost in the segment merge).
- Version 0.1.66 fixes the navigation completion guard that incorrectly treated every destination
  as a finished connection-repair screen, so existing chats, New chat, search, models, cron, and
  settings now stay open instead of immediately returning to Chats. First-time pairing now keeps
  the startup gate up until the socket, profiles, and initial session snapshot are ready; later
  foreground disconnects restore the gate and refresh the exact visible chat/list/project/search
  destination before revealing it. Connector-offline responses are also distinguished from Relay,
  URL, and token failures, and connection tests cannot save a stale in-flight result.
- Version 0.1.64 completes the startup experience: phase-based progress now advances continuously
  with a moving highlight and animated status dots; cold and interrupted warm starts stay behind
  the gate until the destination's critical data is ready, while a healthy warm return remains
  instant. Network/Relay failures stay retryable on the gate, invalid URLs or rejected credentials
  open a prefilled repair screen with a masked token, and saving reruns the complete readiness gate
  before cold starts enter Chats or warm starts return to the exact previous screen. The unsupported
  offline bypass is removed and the official product slogan stays English in every brand lockup.
- Version 0.1.61 moves the brand colour from mint to the launcher icon's blue (#0B5FD0 light,
  #A9C7FF dark, hue 215) and re-tints the neutrals cool to sit under it. It also splits status
  colour out of the brand: a shared StatusColors palette backs both the connection traffic light
  — which gains the dark tier it never had, its green and red previously sitting at ~3.2:1 on the
  dark surface — and the session list's completed state, which used to resolve to primary and
  under a blue brand would read the same as the section headers and FAB around it. The startup
  screen was already icon-blue while the app was mint, so the splash no longer changes colour on
  the first frame. Palette values and their contrast floors are pinned by StatusColorsTest.
- Version 0.1.58 settles the card page's density and iconography: shortcut rows drop to 17sp
  text / 22dp icons / 15sp trailing values with tighter padding (user-picked density), the gear
  becomes a proper toothed cog (the hub-and-ticks simplification read as a brightness glyph),
  the update box gains a step of visual weight, and the last two Hermes GO renames land
  (transcript share subject, crash-report notification title).
- Version 0.1.57 fixes the landscape toggle bouncing back when auto-rotate is off (orientation
  reset moved to explicit close paths), makes the fullscreen table viewer edge-to-edge and
  immersive on the dialog's own window, draws a faint full grid on tables, and replaces the
  inference-based send-to-bottom with an action-driven tick so background history reconciliation
  can no longer yank readers to the bottom.
- Version 0.1.55 adds a connection-aware startup gate using the current multicolour icon: configured
  cold starts wait for `gateway.ready`, unconfigured first runs go straight to Setup, healthy warm
  returns preserve the current screen, and interrupted returns show bounded recovery with retry,
  settings and cached-UI actions. It also upgrades the model selector with current/default/session
  scope visibility, collapsible provider groups, search expansion and stable localized model errors;
  updates the public name to Hermes GO without changing the install identity (wordmark, QS tile,
  About, crash report, diagnostics subject, and table-export filename included); fixes card-page
  dark mode (theme-truth via surface luminance, one-step lifted cards and gear button); redraws the
  card icon set as 1.7dp stroke vectors at reference sizes with the avatar initial scaled to 35% of
  its circle; and locks the card page
  to design scale with lockstep stat sizing, near-white cards and reference-proportioned typography.
- Version 0.1.54 upgrades the fit strategy to shrink-then-wrap: values shrink to the minimum
  acceptable size on one line first, and only if the floor still overflows do they wrap to two
  lines at that floor — ellipsis remains solely as a two-line last resort (verified with a
  23-char device name at fontScale 1.3).
- Version 0.1.53 makes the stats card resilient to large system font scales: auto-shrink now
  actually fires under overflow=Ellipsis (isLineEllipsized, not didOverflowWidth), the sub-lines
  and shortcut values shrink too (deep floors), cell padding is trimmed, and latency above 999ms
  formats as seconds — "mac-…"/"已连接 · 2…" truncation is gone.
- Version 0.1.52 re-derives the card page type ramp from the reference by internal ratio
  (label anchored at 15sp): 23sp auto-shrinking stat values (numbers never truncate, floor
  17sp), 20sp shortcut rows with 28dp icons and 16sp trailing values, 32sp wordmark, 24dp page
  margins, warm-neutral containers, a full-height stats divider, the boxed-arrow update glyph,
  and lighter chevrons.
- Version 0.1.51 pins the card page to the reference shot: outlined icons (clock, moon, cube,
  update, gear) replace the filled set, the stats cells use the exact 15/27/15sp type ramp, and
  the usage value drops the "token" suffix.
- Version 0.1.50 rebuilds the card page to the real-device base design: Hermes wordmark with a
  settings gear, an identity card showing only the current profile (tap → a dedicated profile
  picker where each profile's avatar colour is customisable via a 12-swatch sheet, device-local,
  avatar-only), a neutral two-cell stats container per the reference layout, and four shortcut
  rows (scheduled jobs with a neutral badge, theme quick-switch sheet, current default model,
  app updates with the current version).
- Version 0.1.49 fixes the card page's interaction contract: system back closes the card instead
  of finishing the app (drawerState-wired sheet + a belt-and-braces BackHandler), returning from a
  screen opened FROM the card restores the open card, scrim taps only dismiss, and the usage tile
  says "token".
- Version 0.1.48 aligns the card page with the design: the drawer keeps a scrim gap (86% width,
  360dp cap), sits on plain surface with end-only rounded corners, and the settings sub-line
  ellipsizes. The remote-device tile now reads the production edge's /relay-health (bare /health
  belongs to the release server there), fixing the false "connector offline".
- Version 0.1.47 is the single-screen redesign: the session list becomes the only main screen
  (bottom tabs, Home feed, You/Management/Profiles/Session-admin screens removed). A card page off
  the top-left avatar is the app's one profile-switch point, with weekly-usage and remote-device
  tiles plus cron/settings/update entries; switching profiles now scopes EVERYTHING (sessions,
  projects, archived, search, cron, usage, models, skills, messaging) and a refused switch keeps
  the old profile with a retry toast. The list gains 会话/项目/已归档 segments, a collapsible
  needs-you group that jumps approval-blocked runs to the top, and a cron alert strip; search moves
  to its own screen (archived included). Per-profile chrome tinting is retired — identity lives in
  the solid avatar colour alone — and legacy tab deep links land on the list.
- Version 0.1.44 makes background recovery self-healing: a short background switch keeps a 45-second
  socket lease, returning to the foreground reconnects immediately, and interrupted turns reattach
  and reconcile against authoritative history so partial output and stale “generating” state do not
  linger. Connection recovery is visible in chat, failures carry stable error codes with redacted
  diagnostics, and notification/channel/action copy follows the language selected inside the app.
- The production Relay hostname is resolved directly inside the app so Chinese carrier DNS cannot
  break the connection when Tailscale is disabled. HTTPS hostname and certificate checks remain in place.
- Relay requests are bounded so a failed endpoint becomes a retryable error instead of an endless spinner.

## Output haptics (HG-187)

Settings → Output haptics defaults on and remembers the explicit device-local choice. Only newly
revealed assistant answer text produces feedback (built-in default: ordinary system tick, minimum
100ms interval); reasoning,
tools and receiving placeholders do not. The chat must be resumed, focused and showing the actual
end of the prose. Scrolling into history, overlays, tool waits, interruption/error, Stop, navigation,
backgrounding and locking suspend feedback. Natural completion drains feedback with the remaining
newly revealed prose until the final Markdown is actually painted; network completion alone must
not end feedback early. Only a live run observed on this screen can drain; completed history and
later corrections stay silent. Stop, interruption and errors suppress the remainder immediately;
the local Stop latch resets at the next generation, not at completion. Returning establishes a baseline without replay.
Feedback reads the prose actually published by the async Markdown renderer, even while that parsed
snapshot trails the next input; equality with a continuously growing input must not starve ticks.
Loading/processing retains the last published parser success until replacement or block disposal,
so slower parsing cannot reset the baseline before each new visible snapshot.
System touch-feedback settings remain authoritative; rejected requests are not retried with a
stronger vibration. Read/write failures expose retryable HR-STORE-002 and keep this optional feedback
disabled. API 34+ uses SEGMENT_TICK and API 26–33 CONTEXT_CLICK, which request the ordinary system
tick rather than the texture tick that some phones omit. Diagnostic category `haptics` records gate
reasons and whether the system accepted a request, without answer text. Acceptance is not proof of
physical vibration. Hardware strength and long-answer comfort require the same physical phone comparison
with Grok; 100ms is a prototype throttle, not a claim about Grok. See `docs/SMOKE_TEST.md` HG-187.

Diagnostics → Output haptics tuning provides system tick, soft tick, keyboard tap and custom short
pulse, plus a 40–500ms minimum interval. Only devices with amplitude control can select custom pulse;
it exposes duration (1–30ms) and strength (1–255). Custom pulses require VIBRATE and use touch/sonification
attributes; they still respect system touch settings, foreground/focus and all existing chat gates.
System effects keep device-controlled duration/strength. The minimum interval cannot force feedback
faster than the actual visible text reveal.

Edits are drafts until Save as device default succeeds. The device-local versioned preference survives
restart, upgrade and profile switching; output-off remains off. Preview once / Preview 1 second are
explicit, finite auditions independent of the app toggle. Stop, draft changes, leaving the screen,
backgrounding or focus loss cancel them; platform suppression/failure has localized, retryable
HR-HAPTIC-001 with redacted details. Reset restores the built-in **draft**, requiring Save to apply.
Copy parameters exports a schema-versioned JSON containing only the chosen haptics parameters.
Freezing a new built-in default happens in a later release, after the user supplies their chosen values.

## Runtime language contract

- Chinese remains the default, and changing the in-app language updates Compose screens, widgets,
  notifications, setup and crash-recovery surfaces without requiring an app restart.
- ViewModels and background components carry language-independent `LocalizedText` or stable
  `AppError` values; user-facing copy is resolved only at the display boundary.
- Product and protocol names, model or project identifiers, user/assistant content, server release
  notes, command output, and expanded diagnostic details remain in their source language.
- `LocalizationCoverageTest` rejects newly added raw Compose UI literals unless the line includes a
  reviewed `l10n-allow` reason for one of those intentional exceptions.

## Startup and connection recovery

- HG-285 stages the full cold-start list alongside the status check, publishes it only
  after readiness for the same login and Mac, and hands it to the first Sessions screen.
  The gate starts its normal exit without an extra success hold. With Diagnostic logging
  enabled, startup milestones and network timings are grouped by a process-local attempt number.

- A configured process-cold launch shows the branded startup gate until the shared WebSocket has
  received `gateway.ready`, the active profile is resolved, and the first session-list snapshot is
  cached. The Sessions destination is created only afterward, so it renders the cached first screen
  instead of replacing the startup gate with a second blocking loader.
- A first launch with no stored Relay configuration skips the custom gate and opens Setup directly.
- Foreground returns keep the existing navigation stack. A healthy connection shows no gate; a
  disconnected connection gets a 200 ms no-flash recovery window before the gate overlays the
  current destination. The overlay remains until the visible Chats/Projects/Archived, conversation,
  or Models ViewModel has committed its critical refresh, then returns to that same destination.
- Device-offline, DNS/timeout, Relay 5xx, and initial-data failures stay on the startup gate with
  retry and connection-settings actions. Invalid URLs and rejected credentials route to a repair
  version of Connection Settings with the stored values prefilled and the token masked; saving
  re-runs the complete startup gate before returning to the previous route. There is no offline
  bypass because the app has no supported offline mode.
- The gate is a brand lockup first (icon 144dp, `HERMES GO` wordmark, slogan) anchored at 22.5%
  of the screen height, with the status line and a 144dp progress bar grouped under it and the
  version line (`0.1.81 · DEBUG`) at the bottom. Status and progress are withheld for 700 ms and
  never appear if the gate reaches READY before then, so a fast launch is a single quiet fade.
  Copy is merged into "Connecting" / "Preparing conversations" / "Connection ready" (recovery:
  "Restoring connection" / "Restoring the current screen"); the phase granularity still drives the
  bar, whose gradient is anchored to the full track width. The moving highlight is the only
  continuous motion. Failure hides the bar, prints the `HR-*` code on its own line, and offers a
  240dp Reconnect button plus a Check-connection-settings text button. The gate follows the
  effective app theme (light `#F8FAFD` / dark `#0D141B`, with a `values-night` twin of
  `startup_background`), lands the icon in from the system splash on cold start, and fades out
  while the first screen rises in. Design contract: `docs/DESIGN.md` §5.11.
- The startup brand lockup keeps `HERMES GO` and the official slogan
  `Your AI agent, in your pocket.` in English; operational status and recovery actions still follow
  the in-app language setting.

## Conversation entry

HG-300 reconciles an observer-only completion with the latest history. While the outcome is
pending, the unread list row shows Syncing and a readable conversation shows its progress line
after 250 ms. An interrupted turn keeps visible steps and partial text with a single stop note.
The existing bounded reads end in HR-SYNC-001 with manual refresh if no answer or interruption
can be confirmed. Refresh never resubmits a prompt. See docs/ANDROID_SMOKE.md for device checks.

HG-220 lets a preparing message be withdrawn into the composer with its text and attachments.
Once a prompt or remote attachment staging RPC has started, the original bubble remains until
delivery is reconciled; withdrawal does not imply that an ambiguous request was never accepted.
Editing an unsent message retains its identity and replaces its bubble only when Send is confirmed.
Cancel edit keeps the original message and attachments. Composer recovery survives restart, and
records are isolated per message so editing one failure preserves other outstanding messages.
An existing draft is preserved with `HR-SESS-021`; ambiguous delivery uses `HR-SESS-020`.
These codes are local Android outcomes; Desktop, Web, Cloud and the upstream wire contract are
unchanged. Already-sent messages retain their existing text-copy edit behavior.

Transcript presentation readiness is local to each mounted conversation. Cached completed and live
answers wait for their initial Markdown parsing, saved reading position and layout to settle before
reveal, without waiting for a network refresh or showing a cold-load skeleton. Once revealed, the
same mounted transcript stays visible through refresh and completion. Regression tests pause real
parsing on re-entry and check the intermediate rendered frame as well as the restored item/offset.
The reveal cursor is also local to the mounted page. The first non-empty transcript establishes the
entry baseline even if the ViewModel initially emitted an empty loading state: existing live text
is shown in full, including text generated while away. Completed answers never resume an old cursor.
Subsequent live output and its final completion still use paced reveal.

## Build

For local development checks, no MissionGo credentials are needed:

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Assembly still requires the canonical signing identity; do not generate or copy a replacement.
Without a provisioned signing key, run `:app:testDebugUnitTest :app:lintDebug` instead. Development
APKs without feedback configuration are for local verification only, never tester distribution.

Official APKs are built by `.github/workflows/android-release.yml` using repository secrets. The
owner-authorized release train prepares a release PR using unit tests and lint, without building an
APK; its separate `publish` command triggers the CI build/publish gate. See `../docs/APP_UPDATE.md`.
Do not copy feedback credentials into a local worktree to run preparation.

CI runs `./scripts/package-debug-apk.sh` from the repository root. This distribution gate verifies
MissionGo configuration before tests/compilation and fails early with `HR-RELEASE-005` when it cannot
verify it. It then runs unit tests/assembly and validates the feedback constants in the final APK,
package metadata, version, signature, staged filename and SHA-256 before printing `APK_RELEASE_OK`.
Disabling feedback validation is not supported. A successful development build or release PR is not
an approved distributable APK.

Gradle keeps its canonical APK at `app/build/outputs/apk/debug/app-debug.apk`. After every debug
build, the tester-facing APK is staged automatically as:

```text
app/build/outputs/apk/distribution/debug/Hermes-Remote-0.1.230-debug.apk
```

For every APK distributed to testers, increment `appVersionName` by one patch version and
increment `appVersionCode` by one in `app/build.gradle.kts`. Never distribute the unversioned
canonical APK.

Debug APKs currently use the temporary shared signing identity documented in `../docs/SIGNING.md`.
Every `assembleDebug` verifies that certificate before compiling, so a new Agent or build machine
cannot silently produce an APK with an incompatible signature.

See `UPSTREAM.md` and `../docs/ANDROID_BASE_AUDIT.md` before importing or distributing the derivative app.

### JVM test safety (HG-160)

The asynchronous image-layout and streaming-Markdown JVM tests use `createHermesComposeRule()`,
which supplies a `StandardTestDispatcher` to the existing Compose rule. Composition and effect continuations are queued on the rule's scheduler;
use `waitForIdle()` / `runOnIdle()` to synchronize. The v1 unconfined default could resume UI work
on a real image-decoder or Markdown-parser worker and intermittently fail thread/layout checks.
The shared rule retains real asynchronous work, UI assertions, and thread checks. This follows
the [Compose 1.10 testing guidance](https://android-developers.googleblog.com/2025/12/whats-new-in-jetpack-compose-december.html).
The image-editor gesture suite also uses this rule: real IO completion must queue effect
continuations on the UI scheduler. Its Deferred/real-worker regression fails under the old rule
before migration; all original tool, crop, undo/redo and completion assertions remain.

Every Gradle JVM test task loads the build-only `test-watchdog.jar`; it is never packaged in the
APK. A separate, small JVM watches each test worker's PID and start time and forcibly stops that
worker after **600 seconds of real time** with `HR-TEST-001`. It does not stop other Gradle builds,
Java processes, Hermes, or Connector. It exits when its worker exits, including abnormal exit.
The budget covers the **entire fork**, not an individual test or compilation. Direct Gradle calls,
CI and `scripts/package-debug-apk.sh` all use the same protection. For a controlled reproduction,
use `-PhermesTestWorkerTimeoutSeconds=45`; only positive values are accepted.

Session-runtime tests additionally use a **30-second per-test JUnit timeout**. Their app-lifetime
jobs use `eagerAppScope()` backed by `runTest.backgroundScope`: event delivery stays eager,
`advanceUntilIdle()` does not chase continuous polling, and success/failure both cancel the jobs.
Tests that need delayed persistence or reconciliation explicitly advance a bounded interval
(`advanceTimeBy` plus `runCurrent`). Repository fixtures explicitly stub empty process and
subagent snapshots instead of relying on MockK's generic relaxed proxies.

The worker watchdog is the hard stop when interruption or coroutine cancellation cannot finish a
test. `:verifyTestWatchdog` runs automatically before JVM tests and proves normal exit, forceful
termination of a JVM stuck in a shutdown hook, and isolation from another JVM. It can also be run
without Gradle/Android using `python3 android/test-watchdog/test_watchdog.py -v` from the repo root
(JDK 17+ and Python 3 required). Fix the hanging test before retrying; do not increase heap or
terminate processes by name. See `docs/DEVICE_TESTING.md` §8 for the incident and reading limits.

Gradle runs this complete safety suite through `test-watchdog/run_tests.py`. It discovers every
case in the original module, runs independent cases in fresh processes with at most three workers
(bounded by available CPUs), and requires complete, successful, non-skipped unittest results.
One available CPU uses the original serial suite. Each parallel case compiles its own fixture;
that cost is included in the measured comparison. The original serial CLI above stays available.
The worker timeout, actual tests, test-JVM fork count and heap are unchanged. Evidence and limits:
`../docs/CI_WATCHDOG_PERFORMANCE.md`.

Ordinary Android CI opts into stall evidence with `HERMES_TEST_DIAGNOSTICS_DIR` pointing to a
fresh runner-temporary directory. Gradle's built-in STARTED/PASSED/FAILED/SKIPPED logging identifies
unfinished tests in the job log and remains compatible with configuration-cache reuse. The external
watchdog requests two snapshots at 50% and 80% of the unchanged worker budget (300s and 480s by
default). It calls only its JDK's `jcmd <validated-worker-pid> Thread.print -l`, asynchronously with a
five-second collector limit. A stalled/missing collector or unwritable evidence directory cannot
postpone the hard stop. Exported files contain worker PID/start/budget, numeric thread IDs, states
and Java frames; thread names, object details, paths and raw exceptions are excluded. Raw dumps
are temporary, outside the upload directory, and removed after filtering.

Only a failed ordinary CI job uploads these `*.txt` files, with seven-day retention; successful
jobs keep the normal console evidence. The flag is absent from release/lint/local defaults, and no
signing or feedback inputs are supplied to these diagnostics. Full real-JVM regression coverage
includes capture, sanitization/limits, a blocked collector, failed output, normal exit, reused-PID
protection and another JVM remaining alive. This is diagnostic support, not a fix for an unidentified
hang. The bounded repeat record is in `../docs/ANDROID_CI_DIAGNOSTICS.md`.

### FCM push (HG-94)

Distribution requires all four client values and verifies the compiled APK before publication
(see `../docs/APP_UPDATE.md`). Plain development builds and ordinary CI can omit them.
The inbox and FCM fallback consult the same device-local read receipts. The newest 2,048 read
conversations keep the last observed terminal event and viewing time per account installation,
Mac and profile. For socket-only turns, late inbox records are checked against the viewing time
using Gateway receipt time where available. Known terminal IDs are acknowledged as read for this
installation on a best-effort basis after local persistence. Losing the network does not block local reads. This fallback assumes synchronized clocks. A live progress hint from the list or chat
expires after 75 seconds without confirmation and does not grant control of a remote session.

A build carries FCM wake hints only when it is given the four Firebase client values; without them
the app never initialises Firebase and keeps its periodic inbox check. They are read at configure
time from `local.properties` (never committed) or the environment, and no `google-services.json` or
Google Services Gradle plugin is used:

```properties
hermes.fcm.apiKey=...      # or HERMES_FCM_API_KEY
hermes.fcm.appId=...       # or HERMES_FCM_APP_ID
hermes.fcm.projectId=...   # or HERMES_FCM_PROJECT_ID
hermes.fcm.senderId=...    # or HERMES_FCM_SENDER_ID
```

Push also needs Google Play services on the phone, an account-mode sign-in, notifications turned
on, and a Gateway that advertises `capabilities.push` (`../docs/ARCHITECTURE.md`, "Push wake
hints"). Settings → Notifications shows which of these is missing.

## App updates

The You tab links to a manual update page. It uses a credential-free HTTP client to read the internal
channel manifest from `https://mrlgs.net/releases/index.json`, downloads with Android DownloadManager,
and verifies the complete APK before opening Android's user-confirmed package installer. It does not
perform automatic, forced, silent, incremental, or downgrade installs. Release descriptions live in
`releases/<version>.json`; derived hashes, sizes, timestamps, and signing data are generated only by
the release gate and publisher. See `../docs/APP_UPDATE.md`.

HG-205 keeps completed chat tables in their source form with a single Expand entry. Fullscreen
uses a local chart only for reliable dimensions and metrics; other tables stay as tables. Adjust
is collapsed until requested, all valid data is selected initially, and applied filters show a
range and Restore all. Large plots use explicit 100-point pages with access to every point;
source rows and exact values remain complete. Closing restores the chat table and reading position.
Per-table settings are local and scoped; the global Data presentation setting and legacy defaults
are no longer used. The shared renderer remains isolated without credentials or network access.
See `../docs/DESIGN.md` §5.22, `../docs/ANDROID_SMOKE.md` and
`../docs/TABLE_CHART_FULLSCREEN_VERIFICATION.md`.


HG-224 reads compaction-archived display history for chat, older pages, prompt lists, search,
sharing/attachments and full tool/reasoning rows. Pages retain upstream logical order even when
representative row IDs go backwards. Older requests overlap one boundary row and fail safely
with retryable HR-SYNC-001 if the window moved; retry refreshes the tail. Android invalidates its
old active-only disk windows once. Old Hermes without display projections retains the existing
content parser. No upstream code/schema, Gateway/Connector runtime, credentials or versions change.
Real incident history and physical-device acceptance remain in `docs/SMOKE_TEST.md` (HG-224).

HG-227 gives all chat file cards a stable header (type icon, up to two filename lines, type/size,
and Share) above a separate download status/progress/action area. HTML/HTM and HTML MIME types
use a webpage outline with an explicit HTML label. Download-state changes no longer move the
header controls; localized actions wrap at narrow widths. Existing quick-open, large-file
download-first, and video playback rules remain in place. See `docs/DESIGN.md` §5.4 and the
HG-227 physical-device checks in `docs/ANDROID_SMOKE.md`.

HG-230 follow-up (2026-10-23; included in 0.1.177): reasoning starts folded during
the run and in history; explicit expand/hide survives updates and completion. Tool timelines
preview the newest call only. Running status displays its complete current text without a line limit
until visible prose starts, then keeps only the dots. Its extra height is released so no large blank
remains below the answer. Tapping status still opens a selectable snapshot.
Both Android and Web share these rules; see `docs/DESIGN.md` and `docs/SMOKE_TEST.md`.

HG-240 adds optional instance-owned model favorites and visibility for compatible Hermes runtimes. Old Hermes remains explicit independent mode. Previous account/local favorites require confirmation to import and remain intact; saved reasoning remains account-owned. See `../docs/INSTANCE_MODEL_PREFERENCES.md` for the paired upstream dependency, owner-only writes, conflict and rollout boundaries. Source implementation is not publication.


## HG-255 voice network recovery (source, unpublished)

Held foreground recording continues after a recognition/chat connection failure. Private no-backup
PCM files preserve the original recording for retry; complete pending audio survives App restart,
but restored/interrupted/limited audio only becomes draft text. The persistent VoiceRecoveryCard
uses theme tokens and wrapping actions. Account invalidation clears audio; old writers cannot recreate
it. Retention is 24 hours, bounded to 32 MiB, with no cloud storage or background recording. Long
retries may take the original duration and cost another recognition request. See
`../docs/HG_255_VOICE_RETRY.md` and `../docs/SMOKE_TEST.md` for verification and remaining device gates.


HG-263 isolates new-chat default-model reads from project loading, exposes reading/unavailable
states and a localized retry in the model picker, and preserves manual model/reasoning choices.
The full-screen new-chat window delegates IME and system-bar insets to the chat composer once.
No default model is changed by these reads. See `../docs/ANDROID_SMOKE.md` for the remaining
physical-device and vendor-keyboard acceptance checks.

### HG-283 · Conditional session refresh

An automatic check over readable chats stays silent. The 250 ms reveal timer starts only after
a changed validator or different response has been observed. Each list page and the latest
history preview can reuse an exact in-memory representation on 304. A missing validator keeps
the ordinary GET path. The session owner, login generation, device, origin and query must match.
A changed tail still goes through window merging and runtime reconciliation. See
[device checks and local measurements](../docs/ANDROID_SMOKE.md#hg-283).

### HG-284 · Secure connection diagnostics and startup recovery

Consistent secure handshake failures without contradictory HTTP evidence offer HR-CONN-012.
A foreground cold start or initial setup can make one additional status check after a stable
default-network change or a connection that recovered during diagnosis. Authentication, route
ownership, gateway readiness and initial data gates still apply. The device picker shows discovery
instructions only after a successful empty result. See docs/ANDROID_SMOKE.md for physical checks.
