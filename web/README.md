Share transcript defaults to the entire chat. Select turns to combine completed questions and replies in conversation order under a neutral excerpt title. Web exports text or Markdown through the existing share, copy and download paths. See ../docs/SMOKE_TEST.md.

HG-296 reads pins from the selected Hermes backend. While the list is visible it checks
every 15 seconds under normal conditions. Old local pins are offered for explicit import,
which affects everyone sharing that Mac and profile. Unmatched records are never uploaded.
If HR-SESS-032 appears, refresh and verify the server state before another edit. Requires
a Hermes version supporting fenced pin writes. See ../docs/HERMES_CONTRACT.md.

HG-261/HG-262 keep the role on the chat subtitle row through missing-workspace and reconnect states. Shared session rows use one decorative dot between role and actual trailing metadata, without a dangling dot. Project moves, bot sources and HG-260 new-chat controls are preserved. Production-component Chromium/WebKit geometry validation: `node web/scripts/check-profile-layout.mjs <Playwright module> <output directory> [webkit executable]`. See `../docs/HG_261_262_PROFILE_LAYOUT.md`; source implementation is not publication.

Browser layout QA for HG-260 uses the real ChatPage/Composer and RoleSheet with an isolated
fake transport: `node web/scripts/check-session-roles.mjs <chrome-executable> <output-directory>`
from the repository root (Node 22.12+ and installed Web dependencies). It checks 320/390/900px,
light/dark, 16/21px type, role/project changes, draft retention and filter none/all. It never
logs into an account or accesses production. Chromium is not iPhone WebKit/device acceptance.

HG-260 keeps the original complete Web Composer and restores the new-chat header project
chooser. The welcome-avatar role switch preserves the draft and attachments, and the project
picker reads only the selected role's folders. Role filtering uses the same bottom-sheet rows
with multiple selection and an explicit All roles action; identical paths retain their role.
Source validation is not Web publication; physical acceptance remains in the smoke plan.

HG-257 follow-up checks and repairs related session actions; rename/delete now require the
Connector-side official-interface adapter. See `../docs/HG_257_SESSION_OPERATIONS.md` for fences,
Console title restrictions, compatibility tests and remaining physical acceptance. No release is allocated.

HG-257 adds archive/restore adaptation for the Mac's current Hermes runtime: official standalone
RPC versus authority-fenced REST, current-handshake/route guards, explicit refusal/unknown outcomes
and read-only reconciliation. The Web browser permission is capability-gated by the new Gateway.
No upstream patch or source-label migration is used. Shared cases and the opt-in isolated upstream
upgrade validator are documented in `docs/HG_257_ARCHIVE_COMPATIBILITY.md` at the repository root.
Source validation does not constitute publication or real-device acceptance.

HG-256 bounds file cards by both their parent width and the existing 22rem cap. Long filenames
keep their ellipsis without widening the transcript on narrow screens or enlarged text; short
names remain compact. Code and table cards retain their own horizontal scrolling. Run the real
FileCard/Markdown layout regression with `node web/scripts/check-chat-overflow.mjs
<absolute-playwright-module> <output-directory> [webkit-executable]` from the repository root after `npm ci --prefix web`.
It needs installed Chromium and WebKit through the supplied Playwright module; browser geometry
is not covered by happy-dom. Android Chrome/PWA and iPhone physical acceptance is in
`../docs/SMOKE_TEST.md`. No native app, protocol or release version changes.

HG-255 makes a held foreground voice capture survive ASR/chat network failures. Original PCM is
journaled locally for 24 hours; a persistent recovery card retries that recording without reopening
the microphone. Reopened/interrupted/limited audio only returns draft text. A durable text handoff
protects failed sends; account invalidation clears local audio and rejects late writers. Five-minute,
full-composer and explicit-cancel rules remain. See `../docs/HG_255_VOICE_RETRY.md` for ownership,
capacity, tests and outstanding physical Safari/PWA/provider acceptance. This source change is not
publication.

HG-254 refinement keeps the 3rem send/stop target with a 2.75rem painted circle, white 1.7px
round-stroke arrow/solid Stop and the dark hairline. Disabled/preparing uses 8% secondary fill
and 75% ink. Only the dark composer background moves to #1A1D21 to match the reviewed tonal layer.
Disabled press capture prevents WebKit from retargeting an inert touch to the neighbouring Add;
it does not retain stale blur protection. Keyboard/IME and voice ownership remain unchanged.
The production-component browser check and physical-device limits are in
`../docs/HG_254_COMPOSER_ACTION.md`. This refinement does not publish Web.

HG-231 follows the initiating pointer outside the hold button and uses the final release position.
Matching touch-end/cancel events provide a fallback when WebKit omits a pointer end; other fingers
cannot finish the recording. Pointer cancellation, unexpected capture loss, window blur and missed
mouse/pen releases stop capture immediately and preserve partial text in the existing draft without
sending. Explicit Cancel/Edit buttons work even if gesture bookkeeping is missing. One terminal
action owns each recording; duplicate/late events cannot send again. Existing send, deliberate
cancel, final-result wait and five-minute rules remain. DOM regressions cover these paths; physical
iPhone Home Screen Web App acceptance is still required in `../docs/SMOKE_TEST.md` (HG-231).
No Gateway, Connector, Android, protocol, version or error-code changes are required.

HG-216 P1c adds separately capability-gated account model favorites and remembered reasoning.
Legacy stays local; existing local data requires explicit import confirmation. A durable IndexedDB
outbox uses field CAS, signed leases and explicit conflict review. Cloud updates never switch a
live model or reasoning setting. Unavailable favorites remain visible and removable; recents and
group expansion remain local. See `../docs/ACCOUNT_DATA_SYNC_MODELS.md` for schema20 and release gates.

HG-216 adds default-off account-profile sync. When the Gateway advertises version-1 accountProfile,
name/photo edits persist in an account-scoped IndexedDB queue before sending and use field CAS and
stable operation IDs. Foreground pulls preserve typing; conflicts require explicit confirmation.
Sign-out invalidates writers and clears the queue/cache. Existing Gateways keep the legacy editor.
Other open tabs consume the same logout signal and immediately hide private pages even offline;
they do not repeat server sign-out or rebroadcast. Live local-browser/native verification and the
opt-in smoke drivers are documented in `../docs/ACCOUNT_DATA_SYNC_VALIDATION.md`.
This does not enable Hermes identity decorations, pins, read state or prompts; see
`../docs/ACCOUNT_DATA_SYNC_P1A.md` for the exact scope and release gates.

HG-205 keeps chat tables as source tables and creates the shared offline chart only inside
fullscreen. Reliable time/category data gets a local recommendation; unsuitable data stays a table.
Adjust is collapsed, initial data is unfiltered, and applied filters show a range and Restore all.
Long labels use horizontal bars; explicit 100-point pages retain access to every plot point and
exact value. Closing restores the same card and ancestor scroll. The global Data presentation
setting is removed; versioned per-table preferences remain local and scoped. Vite emits the fixed
Android assets at `/app/charts/`; the existing opaque sandbox and CSP stay in force. No AI generation
request is made. See `../docs/DESIGN.md` §5.22 and
`../docs/TABLE_CHART_FULLSCREEN_VERIFICATION.md`.

HG-196 makes voice auto-send use the complete composer: existing text first, then final speech,
plus every pending image/file. The composer clears after handing the message to send; retry keeps
the complete payload. Cancel, edit, recognition failure and an unavailable send retain the draft
and attachments. Cancelling the first bot-send notice restores both text and attachments. DOM and
transport regressions are automated; real microphone/provider/browser checks remain in
`../docs/SMOKE_TEST.md`.

HG-206 makes voice recording last up to five minutes of actual audio on Web and Android. The
last 15 seconds show a countdown; automatic completion waits for the final result and keeps it
in the complete draft, never auto-sending. Release-to-send retains its independent final timeout.
Distinct bilingual failures explain disconnection, final timeout and empty recognition, with actual
text-retention copy. Requires the accompanying 330-second Gateway relay lifetime; deploy Gateway
before clients. Physical iPhone Safari/Home Screen and Android/provider checks remain pending in
`../docs/SMOKE_TEST.md`. No Connector, Desktop, database, credential or wire-format changes.


HG-197 adds the adaptive conversation workspace at `https://mrlgs.net/app/`: automatic list/chat
panes when the container can fit 15rem + 22.5rem + the 1.5rem divider (624 CSS pixels at the default
root size). The drawer's “Large screen layout” choice also offers a single column. Drag the divider,
use Left/Right/Home/End, or reset its width from the drawer; width is remembered without narrowing
the saved preference when the window folds. Chat stays mounted through resizing and pane collapse.
Draft text is scoped to origin/account/Mac/profile/session; legacy text is assigned once on opening.
Unsent attachment Blobs and reading/search snapshots survive conversation switches in page memory
only and clear on sign-out/revocation. Reading restores after Markdown paints; pane navigation waits
for any composer blur history rewind. No Gateway/Connector contract or upstream Hermes change is needed.
Real folding, Android Chrome and iPhone/iPad Safari keyboard/accessibility checks remain in the smoke plan.

HG-201 isolates the gesture that opens a session action sheet: its release click cannot activate
the newly covered menu or scrim. The next independent primary press or keyboard action restores
pointer clicks immediately; non-pointer keyboard/assistive activation remains available. The guard
survives a source row refresh and does not expire while a finger is still held. DOM regressions
cover ordinary, bot and archived rows; iPhone Safari/PWA verification remains in the smoke plan.

HG-202 sets only the iOS chat Files input to `accept="application/octet-stream"` so WebKit opens
the document picker directly; iPadOS desktop user agents are included. Files still supports multiple
selection and the actual selected MIME types, existing attachment validation and input reset.
Camera and Photos keep their existing inputs, and other platforms keep unrestricted Files selection.
Composer regressions cover platform routing, mixed files, cancellation and same-file reselection.
Physical iPhone Safari/Home Screen and iCloud checks in `../docs/SMOKE_TEST.md` are required before
publication; the iOS 26.5 Safari simulator picker experiment is not physical-device verification.

HG-203 aligns the session-list new-chat FAB with Android's themed M3 shape: a 56px rounded square
with 22px corners at the default root size, using rem for both dimensions and corners. Light/dark
and single/split layouts share the shape. The Android and Web rules in `../docs/DESIGN.md` and the
repository design-system prose now reflect it; physical browser checks are in `../docs/SMOKE_TEST.md`.

HG-204 puts a branded cold-start gate in the initial HTML. A small hashed classic script restores
appearance before paint and keeps a 15-second timeout/reload action working even without the main
bundle. The target mounts once underneath the gate: lists wait for their first result, stored chats
for history and Markdown paint, new chats for a live connection. Login, Mac choice and account pages
enter when usable. Background data never blocks entry. The 700ms status delay and 180ms transition
add no minimum hold; reduced motion uses a direct switch. Warm resume and reconnect stay on the page.
`HR-WEB-013` is Web-only; no Gateway, Connector, Android or Desktop contract changes are required.
Physical Safari/Home Screen and Android Chrome acceptance remains in `../docs/SMOKE_TEST.md`.


HG-224 reads compaction-archived display history for chat, older pages, prompt lists, search,
sharing/attachments and full tool/reasoning rows. Pages retain upstream logical order even when
representative row IDs go backwards. Older requests overlap one boundary row and fail safely
with retryable HR-SYNC-001 if the window moved; retry refreshes the tail. Android invalidates its
old active-only disk windows once. Old Hermes without display projections retains the existing
content parser. No upstream code/schema, Gateway/Connector runtime, credentials or versions change.
Real incident history and physical-device acceptance remain in `docs/SMOKE_TEST.md` (HG-224).

HG-228 restores chat run state from `session.resume.running` (or `info.running`) without depending
on a later `session.info` push. Snapshot application stays in WebSocket reader order, before newer
stream frames. Lifecycle inbox changes invalidate the snapshot and re-check Hermes; delayed inbox
entries never directly start or stop a run. Submissions wait for an in-flight snapshot, show the
existing dots/Stop UI while awaiting Hermes, and cannot be restarted by a late submit acknowledgement.
The pre-stream status is not a transcript item; real streaming replaces it without a duplicate.
A reconnecting Stop resolves the live handle and sends the interrupt. No server, upstream, credential,
version or error-code contract changes are required. Physical Safari/PWA and Android Chrome checks
remain in `../docs/SMOKE_TEST.md`.

HG-229 gates iOS chat keyboard geometry on editable focus. Blur/voice switching clears stale
visualViewport height/top immediately, and document scroll/pageshow/visibility changes recover a
leftover outer pan when no text field owns the keyboard and the page is not zoomed. Message scroll
and draft data are untouched; search/sheet text fields retain keyboard ownership. Focused and
Composer regressions replay the old failure; local iOS 26.5 Simulator Safari measurements and the
remaining physical Safari/Home Screen checks are in `../docs/SMOKE_TEST.md` (HG-229). No server,
credential, API, version or error-code changes are required.

HG-230 follow-up (2026-10-23) aligns progress with Android: reasoning starts folded for live runs
and settled history; manual expand/hide survives updates and completion. Tool timelines preview
only the newest call with access to the full list. Status text is shown without a line limit or
24/64-character pre-truncation until visible prose starts; only the live dots remain after that.
The footer releases the text's height instead of leaving a large blank. Tapping status still opens
a selectable snapshot in a sheet.
No server, credential, error-code or protocol changes. See `../docs/SMOKE_TEST.md` for visual checks.
HG-233 adds conversation More → Artifacts. Opening the list completes the display-history read
through the existing bounded 100-row preview projection. Failed or stalled reads stay visibly
incomplete with retry. This projection clips tool/reasoning text; an oversized upstream row still
fails explicitly, and is not silently treated as an empty or complete artifact index.
Uploads and tool-only media are excluded,
including flattened tool envelopes. Duplicate names are labeled without renaming source files;
repeated paths point to the latest delivery, without snapshots. Context navigation and preview
return preserve list scroll, and account/Mac/profile/conversation changes clear the panel.
HTML gets a sanitized, opaque, network-disabled static preview; Markdown/text and supported videos
get browser previews. Unsupported formats and oversized text remain downloadable. Image and
download caching retain the existing client semantics. No shared wire protocol changes are required.
Web video preview additionally requires Gateway shell CSP `media-src blob:`;
publish that Gateway policy before the Web bundle. Physical Safari/PWA and Android browser
acceptance remains in SMOKE_TEST.md.

HG-240 adds optional instance-owned model favorites and visibility for compatible Hermes runtimes. Old Hermes remains explicit independent mode. Previous account/local favorites require confirmation to import and remain intact; saved reasoning remains account-owned. See `../docs/INSTANCE_MODEL_PREFERENCES.md` for the paired upstream dependency, owner-only writes, conflict and rollout boundaries. Source implementation is not publication.
