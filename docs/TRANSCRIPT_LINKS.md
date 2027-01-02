# HG-292 · Public conversation snapshots

The Android owner uses Share transcript → Web link, checks the public preview and chooses
Create link and share. The system chooser receives the HTTPS URL and title hints. Cancelling that chooser
does not undo publication. Settings → My shares lists this account's links for inspection,
copy, resend or revocation. An independently published copy remains available after the chat
is deleted or the Mac disconnects. It does not automatically receive subsequent messages.

Anyone with the URL, including a forwarding recipient or a messaging service's link scanner,
can read the snapshot without authentication. No expiration. Revocation stops new retrievals,
including images, not previously downloaded copies. Check every preview for sensitive text and
screenshots. Filtering is best effort, not OCR or a guarantee. Exclude pictures if necessary.
The phone uses authorized Mac images and cached inline images only, with no arbitrary remote
fetch. Omitted media and private attachments are indicated in place. Unsupported photos require
retrying or explicitly excluding images. Images are bounded JPEG copies, not originals.

## Selected turns

For an excerpt, Android first checks the selected questions and answers against persisted
row IDs, order and content. A missing or changed row stops preparation with HR-SNAPSHOT-002.
Only matching rows enter public redaction, image and chart preparation. New links for either scope expose the redacted session title in the preview, card and reader.
Unnamed chats fall back to “Chat excerpt” (对话摘录). Existing snapshots retain their titles.
The title may reveal context outside the selected turns. Earlier text quoted within an answer remains part of that answer.
Inspect the preview before publishing. The same ownership, size and revocation rules apply.

Messages may include timestampMs (Unix milliseconds, rounded down to a minute before sharing). Android uses persisted message times. Public and offline readers group dates in the reader’s local zone, even across pages. Missing times stay hidden. Older gateways ignore this field. Deploy Gateway and the reader before relying on public time display.

## Local preview and chart snapshots

The Web link row stays visible. Opening it checks the service and Mac ownership before
reading history. For a running chat the first persisted tail anchors the export. Appends are
ignored and edits within the snapshot abort preparation. Confirmation publishes the frozen draft
and opens the chooser. Manage existing links separately from Settings.

The Android reader uses only packaged HTML, CSS and JavaScript and synthetic same-origin
requests resolved in memory. No account credentials or native bridge are exposed. Build the
Web bundle with `npm run build --prefix web` and refresh the checked-in reader using
`node web/scripts/sync-share-reader.mjs`. Remove obsolete hashed assets as reported.
Use `node web/scripts/sync-share-reader.mjs --check` to verify byte identity.

Assistant HTML preview directives are resolved on the original Mac. By default only JPEG
snapshots leave the phone. Offline previews inline these snapshots in the local page data.
The preview waits for chart images on the first page and checks every opted-in interactive
frame before publication. It advances automatically through 500 messages. For charts beyond
that point scroll to load later pages. Failed embeds require retry or switching off interaction.
When the Gateway advertises transcriptCharts, an explicit checkbox allows publishing the
underlying HTML including hidden data and scripts. Treat the entire source as public.
Only eligible assistant charts are included, up to 32 documents, 1 MiB each, 4 MiB total on
Android. If a source is filtered or the request would overflow, keep the static version.
Excluding pictures removes both. Existing links with only JPEGs need a new share for interaction.

The public reader and Android preview wrap sanitized Markdown tables in read-only cards.
Two columns share the full width equally. Wide tables scroll within the card.
On browsers supporting modal dialogs, expand a table and close it to resume reading.
Smoke-test both themes, large text, explicit column alignment, and returning to the same row.

The reader requests cN as inert text and sends it to a fixed, opaque sandbox using a one-time
message channel. Keep the frame CSP separate from the reader CSP. No native bridge, origin
access or remote libraries. Use self-contained HTML. A timeout retains the static image.
The sandbox checks the document and body backgrounds before showing an interactive chart
and on theme changes. For transparent charts with light sRGB body text it supplies dark paper
without editing the stored HTML, series colors or static image. Explicit backgrounds take priority.
Readers can switch back to the snapshot at any time. The assistant field chartHtml aligns
with chartOffsets and uses null for static slots. Page JSON exposes only embedded image indices.

## Link cards and WeChat

The /s/ entry is rewritten internally to the Gateway card endpoint. It validates the same link,
returns the trusted reader template with an escaped conversation title and Open Graph tags,
and chooses i0 or /app/icon-512.png. Messaging services can cache titles and images after
revocation. Pasted links and Android system shares depend on the receiving client.
For native Android sharing register the exact application ID and signing identity with WeChat.
Set hermes.wechat.appId in android/local.properties or HERMES_WECHAT_APP_ID in the build
environment (production GitHub variable of that name). Never supply an AppSecret.
Without an AppID the dedicated button stays hidden. When configured the explicit button sends
a webpage request with a small JPEG to the WeChat session picker. If dispatch fails immediately
the system chooser opens. Dispatch does not confirm delivery.

## Version 1 API

The optional top-level HTTPS origin string transcriptLinks in GET /v2/capabilities gates Android.
The existing Web login surface, Desktop, Connector, Hermes and tunnel protocol need no change.
The Android account bearer is used only on the normal Gateway origin. No browser cookie
authorization for management. Control checks device ownership at publication, including before
commit. The phone assembles the data, so an owner can publish arbitrary content under their own
account. A public page is not an authenticated transcript or a proof of authorship.

| Request | Response |
| --- | --- |
| POST /v2/transcript-links with UUID Idempotency-Key, known Content-Length, JSON deviceId, title, optional agent and ordered messages of role, text, optional timestampMs, images (base64 JPEG strings) | id, title, created (epoch ms), count and url. Same operation and bytes return the same record. Conflicting reuse or revoked operation fails. |
| GET /v2/transcript-links | items sorted newest first, limited by the 100 active shares per account. Check this list after an ambiguous network result before creating another link. |
| DELETE /v2/transcript-links/{id} | 204 for revocation by creating account. Unknown and unauthorized shares unavailable. |
| GET /s/{id}.{nonce} on go.mrlgs.net | Server-rendered metadata and reader shell. Revoked links return 404. No account controls or app service worker. |
| GET /v2/public-links/{id}.{nonce}/p{n} or /i{n} | Zero-based page with title/count/pages/messages, 50 rows per page and numeric image references, or JPEG. All requests recheck account and revocation. |

The optional agent display name is limited to 100 characters and falls back to Agent for
legacy snapshots. Optional chartOffsets are ordered UTF-16 positions in the text for the first
N images (up to 32 per message). Other images follow the prose. Upgrade Gateway and the
reader before distributing the updated app so older services do not discard those fields.

Client verifies two passes of the same ordered persisted history, including compacted rows.
The history limits and failures still apply. Device API access is needed to create, not to read.
The service accepts up to 16 MiB per request including base64, 3 MiB per JPEG up to 2048 px,
100000 messages, 300 title characters. Quotas charge original request bytes (256 MiB per
account, 4 GiB and 5000 active shares per installation) and reserve 512 MiB free space.
They are initial guardrails, not measured production capacity. No automatic expiry to recover space.
Errors use the HR-SNAPSHOT family in ERROR_HANDLING.md.

## Operator checklist (requires separate release authorization)

1. Ship the same Web bundle to the Gateway and edge including share.html, chart-frame.html, icon-512.png and hashed dependencies. Verify those paths match
   the allowlist in deploy/transcript-links.nginx.conf.template on every Web change. Install
   the new Gateway before switching the public routes. Update both Nginx snippets together. For a new installation start with the feature off. Do not enable until rollback, storage, backup and abuse-removal
   procedures are tested. No schema migration. Use one account database with pool size >= 2
   and working PostgreSQL advisory transaction locks across all writers.
2. Use a dedicated, empty, persistent, encrypted volume with a private 0700 directory owned by
   the Gateway user, outside every served tree. All slots must use the same volume with coherent
   reads and atomic same-volume rename. Restrict backups like production data. Content, metadata
   and nonces on this volume are sensitive. There is no application-layer encryption.
   Monitor usage, inodes, failed cleanup, rate limits and lock contention. Each write enumerates
   metadata, so load-test at expected occupancy. Keep the active dataset small until measured.
3. Reuse the existing go.mrlgs.net HTTPS website and certificate. The public URL is
   `https://go.mrlgs.net/s/{id}.{nonce}`. Keep it separate from the authenticated mrlgs.net
   origin. Install deploy/transcript-*.nginx.conf.template as /etc/nginx/snippets/transcript-*.conf
   (e.g. transcript-headers.conf). Adapt the dist root and verified Gateway upstream.
   Include transcript-limits.conf once in http before both servers with MIME types enabled.
   Include transcript-links.conf inside the existing website TLS server as shown in
   website/deploy/nginx.conf.example. Include transcript-management.conf only in the Gateway
   server. Verify precedence over generated locations. Keep the website fallback for home,
   invitations and downloads. Never proxy account APIs through the reader. Browsers may send
   website cookies to the edge. Strip all incoming headers before proxying public reads.
   Disable request-path, header and payload logging throughout. No CDN or external analytics.
   Run nginx -t and the website and reader smoke tests before activation.
4. Only after approval configure `TRANSCRIPT_LINK_ORIGIN=https://go.mrlgs.net` (no /s/ or trailing slash) and
   TRANSCRIPT_LINK_DIR (the volume directory), with account auth, binding, multi-device and Web
   hosting enabled. WEB_APP_DIR must contain share.html. Keep origin stable for existing links.
   Ensure both slots read the same secrets-free path configuration. Verify capability, creation,
   recovery after slot switch, read and revoke using a synthetic owner. Remove the feature
   configuration to disable the routes in both slots. Keep data and revocations on rollback.
5. Revocation writes a marker before removing data. The cleanup timer checks every 15 minutes,
   including abandoned staging and pending/deleted accounts. Disabled accounts cannot read.
   Keep deletion markers permanently and replicate them separately from snapshot backups.
   Never re-enable restored data before merging all newer markers and reconciling deleted accounts.
   Missing current markers or uncertain restoration must keep the feature disabled. For abuse,
   quarantine the public route, identify the affected id without retaining the URL and tombstone
   it under the same writer exclusion before restoring service. Disabling only publication does
   not retract previously copied material.

### Gateway 0.4.45 production configuration

Bind the same encrypted filesystem into both gateway-slots/{blue,green}/transcripts
before starting containers. Keep its root owned by root and data/ owned by UID 1000
with mode 0700. Require the mounts at service startup. Confirm the same filesystem
and inode via both paths and perform an isolated restore and revocation drill.
Append this exact optional pair after all existing environment lines under the release lock.

    TRANSCRIPT_LINK_ORIGIN=https://go.mrlgs.net
    TRANSCRIPT_LINK_DIR=/var/lib/hermes-go/transcripts/data

Routine releases preserve the pair. A missing data directory or same-device fallback
prevents startup. For rollback close public reads and management first, remove both lines
and keep the encrypted volume and tombstones intact. Never roll back stored data.
