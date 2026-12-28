package com.hermes.client.data.error

/** Stable product error identifiers. Meanings are registered in docs/ERROR_HANDLING.md. */
enum class AppErrorCode(val value: String) {
    INSTANCE_MODELS_FAILED("HR-MODEL-001"),
    INSTANCE_MODELS_CONFLICT("HR-MODEL-002"),
    INSTANCE_MODELS_READ_ONLY("HR-MODEL-003"),
    FIRST_MODEL_UNVERIFIED("HR-MODEL-005"),
    MODEL_DEFAULT_READ_FAILED("HR-MODEL-004"),
    // The device has no usable network and the gateway probe failed too. Registered since the code
    // existed; the app carried it as a bare string (StartupFailure.DEVICE_OFFLINE, the health
    // strip's HR-CONN-001) until HG-152, so it had no summary of its own to share.
    DEVICE_OFFLINE("HR-CONN-001"),
    CONNECTION_FAILED("HR-CONN-002"),
    // The Relay accepted the socket and then never said `gateway.ready`, so the RPC was never
    // sent. Registered since the code existed; nothing produced it until HG-42, where every
    // blocked call surfaced as a generic send failure and hid the fact that the connection, not
    // the message, was the thing that had failed.
    HANDSHAKE_TIMEOUT("HR-CONN-003"),
    CONNECTION_INTERRUPTED("HR-CONN-004"),
    CONNECTOR_OFFLINE("HR-CONN-005"),
    // The selected device is online, but the Hermes service it reports is unreachable. The Relay
    // and Connector are fine, so this is the one connection code that points at Hermes on the Mac
    // rather than at the transport. HG-151 wired it end to end; HG-152 gave it the shared copy.
    HERMES_UNREACHABLE("HR-CONN-006"),
    // Not a single drop (that is CONNECTION_INTERRUPTED): the socket keeps being accepted and then
    // dropped, so the operation dies with whichever connection happened to carry it and retrying
    // right now lands on the next one. Only claimed when the client has actually counted repeated
    // dropped connections — saying "it keeps failing" on the first failure would be a guess.
    CONNECTION_UNSTABLE("HR-CONN-007"),
    ADDRESS_NOT_FOUND("HR-CONN-008"),
    CONNECTION_TIMEOUT("HR-CONN-009"),
    SERVICE_UNAVAILABLE("HR-CONN-010"),
    SECURE_CONNECTION_FAILED("HR-CONN-012"),
    CONNECTION_FLAPPING("HR-CONN-011"),
    RPC_FAILED("HR-RPC-001"),
    RPC_TIMEOUT("HR-RPC-002"),
    MODEL_LIST_FAILED("HR-RPC-003"),
    MODEL_SWITCH_FAILED("HR-RPC-004"),
    MODEL_DEFAULT_FAILED("HR-RPC-005"),
    MODEL_REASONING_FAILED("HR-RPC-006"),
    // Not a refused switch: the Mac's Hermes could not start its slash worker at all, so every
    // slash command is dead, not just this one. Telling the user to retry would be false.
    SLASH_WORKER_UNAVAILABLE("HR-RPC-007"),
    MODEL_SWITCH_UNCONFIRMED("HR-RPC-008"),
    CONFIG_READ_FAILED("HR-CONFIG-001"),
    CONFIG_WRITE_FAILED("HR-CONFIG-002"),
    CONFIG_INVALID_URL("HR-CONFIG-003"),
    AUTHENTICATION_FAILED("HR-AUTH-001"),

    // Already registered account codes, now also used by the shell's connection check.
    ACCOUNT_SESSION_EXPIRED("HR-AUTH-003"),
    ACCOUNT_SESSION_REVOKED("HR-AUTH-004"),
    ACCOUNT_SESSION_REUSED("HR-AUTH-005"),
    ACCOUNT_RATE_LIMITED("HR-AUTH-007"),
    ACCOUNT_DISABLED("HR-ACCOUNT-001"),
    ACCOUNT_SERVICE_UNAVAILABLE("HR-ACCOUNT-002"),
    ACCOUNT_DESKTOP_REQUIRED("HR-BIND-001"),
    ACCOUNT_DEVICE_REQUIRED("HR-BIND-009"),
    ACCOUNT_DEVICE_UNAVAILABLE("HR-BIND-011"),
    UPDATE_FAILED("HR-UPDATE-001"),
    UPDATE_CHECK_FAILED("HR-UPDATE-002"),
    UPDATE_ENQUEUE_FAILED("HR-UPDATE-003"),
    UPDATE_DOWNLOAD_FAILED("HR-UPDATE-004"),
    UPDATE_VERIFICATION_FAILED("HR-UPDATE-005"),
    UPDATE_FILE_MISSING("HR-UPDATE-006"),
    UPDATE_INSTALLER_FAILED("HR-UPDATE-007"),
    UPDATE_CLEANUP_FAILED("HR-UPDATE-008"),
    UPDATE_SUPERSEDED("HR-UPDATE-009"),
    // The transfer itself is fine; there is nowhere to put it. Telling the user to "retry"
    // without naming storage would loop them through the same failure.
    UPDATE_STORAGE_FULL("HR-UPDATE-010"),
    FILE_READ_FAILED("HR-FILE-001"),
    LINK_FAILED("HR-SNAPSHOT-001"),
    LINK_HISTORY("HR-SNAPSHOT-002"),
    LINK_IMAGE("HR-SNAPSHOT-003"),
    LINK_LIMIT("HR-SNAPSHOT-004"),
    LINK_DENIED("HR-SNAPSHOT-005"),
    LINK_CONTENT("HR-SNAPSHOT-006"),
    LINK_OWNER("HR-SNAPSHOT-008"),
    LINK_OPEN("HR-SNAPSHOT-007"),
    TRANSCRIPT_FILE_FAILED("HR-FILE-002"),
    // Downloading a Hermes-delivered artifact. Split by cause: a 403/413/missing file is not worth
    // retrying, and "no app can open this type" is not a transfer failure at all — collapsing them
    // into one message left both the user and the agent unable to tell which had happened.
    ARTIFACT_FORBIDDEN("HR-FILE-003"),
    ARTIFACT_TOO_LARGE("HR-FILE-004"),
    ARTIFACT_MISSING("HR-FILE-005"),
    ARTIFACT_DOWNLOAD_FAILED("HR-FILE-006"),
    ATTACHMENT_NO_VIEWER("HR-FILE-007"),
    UPLOAD_TOO_LARGE("HR-FILE-008"),
    UPLOAD_BUSY("HR-FILE-009"),
    UPLOAD_SERVER_LIMIT("HR-FILE-010"),
    ARTIFACT_CHANGED("HR-FILE-011"),
    ARTIFACT_CHANNEL_UNAVAILABLE("HR-FILE-012"),
    ARTIFACT_CHANNEL_BUSY("HR-FILE-013"),
    ARTIFACT_STORAGE_FULL("HR-FILE-014"),
    ARTIFACT_REFERENCE_EXPIRED("HR-FILE-015"),
    VIDEO_SPEED_UNSUPPORTED("HR-FILE-018"),
    VIDEO_CACHE_CAPACITY("HR-CACHE-003"),
    VIDEO_UNSUPPORTED("HR-FILE-016"),
    VIDEO_PLAYBACK_FAILED("HR-FILE-017"),
    VIDEO_CACHE_FAILED("HR-CACHE-001"),
    VIDEO_CACHE_LOW_STORAGE("HR-CACHE-002"),
    VIDEO_NOTES_STORAGE("HR-ANNOT-001"),
    VIDEO_NOTES_EXPORT("HR-ANNOT-002"),
    VIDEO_NOTES_INVALID("HR-ANNOT-003"),
    VIDEO_NOTES_ATTACHMENTS_FULL("HR-ANNOT-004"),
    AVATAR_PHOTO_FAILED("HR-MEDIA-002"),
    TRANSCRIPT_IMAGE_FAILED("HR-MEDIA-003"),
    IMAGE_DECODE_FAILED("HR-MEDIA-004"),
    IMAGE_EDIT_SAVE_FAILED("HR-MEDIA-005"),
    GALLERY_READ_FAILED("HR-MEDIA-006"),
    PROFILE_IDENTITY_SAVE_FAILED("HR-STORE-001"),
    CHART_RENDER_FAILED("HR-CHART-001"),
    CHART_SETTINGS_FAILED("HR-CHART-002"),
    CHART_RANGE_EXCEEDED("HR-CHART-003"),
    // An inline `::preview{file="…"}` card (docs/DESIGN.md §5.23). Fetching the file keeps the
    // HR-FILE-* download codes; these two are the frame itself: it failed to render, or the file
    // is too large to load into a frame at all.
    PREVIEW_RENDER_FAILED("HR-PREVIEW-001"),
    PREVIEW_TOO_LARGE("HR-PREVIEW-002"),
    OUTPUT_HAPTICS_SETTINGS_FAILED("HR-STORE-002"),
    UNKNOWN_NOTICE_REMOVE_FAILED("HR-STORE-003"),
    OUTPUT_HAPTIC_PREVIEW_FAILED("HR-HAPTIC-001"),
    SESSION_NOT_FOUND("HR-SESS-001"),
    PROJECT_FOLDER_MISSING("HR-SESS-003"),
    SESSION_BUSY("HR-SESS-004"),
    PROJECT_MOVE_FAILED("HR-SESS-005"),
    PROJECT_FELL_BACK_TO_DEFAULT("HR-SESS-006"),
    MESSAGE_SEND_FAILED("HR-SESS-007"),
    SESSION_ARCHIVE_FAILED("HR-SESS-008"),
    PROJECT_NOT_FOUND("HR-SESS-009"),
    PROJECT_NAME_INVALID("HR-SESS-010"),
    PROJECT_SAVE_FAILED("HR-SESS-011"),
    FOLDER_BROWSE_FAILED("HR-SESS-012"),
    // Another client is running this conversation, so upstream refused the prompt. Retryable, but
    // only once the other side lets go — so it must say that instead of the generic send failure.
    SESSION_OWNED_ELSEWHERE("HR-SESS-013"),
    // The sessions list's rename/delete row actions (HG-250): unlike the archive path these had no
    // failure surface at all, so a refused write read as a no-op.
    SESSION_RENAME_FAILED("HR-SESS-023"),
    SESSION_DELETE_FAILED("HR-SESS-024"),
    SESSION_ARCHIVE_UNCONFIRMED("HR-SESS-025"),
    SESSION_MUTATION_UNCONFIRMED("HR-SESS-027"),
    SESSION_MUTATION_REFUSED("HR-SESS-028"),
    SESSION_PIN_IMPORT_STORAGE("HR-SESS-033"),
    SESSION_PIN_UNCONFIRMED("HR-SESS-032"),
    SESSION_DELETE_IN_USE("HR-SESS-031"),
    SESSION_PROFILE_UNCONFIRMED("HR-SESS-029"),
    SESSION_ARCHIVE_REFUSED("HR-SESS-026"),
    ARCHIVE_INCOMPATIBLE("HR-COMPAT-004"),
    // Fetching ANOTHER conversation's transcript failed while turning it into a Markdown
    // attachment (HG-38). Not HR-SYNC-001: nothing is out of sync and the open conversation is
    // untouched — one conversation the user asked to reference could not be read.
    SESSION_TRANSCRIPT_UNAVAILABLE("HR-SESS-014"),
    // A refused send restored after the app restarted, whose staged attachments did not survive:
    // they are in-memory bytes and only the text is persisted (HG-49, data/repository/UnsentStore).
    // The words are still on screen, but replaying the send would deliver less than the user meant,
    // so the tap is withheld rather than quietly sending half of it.
    UNSENT_ATTACHMENTS_LOST("HR-SESS-015"),
    // The Mac's Hermes refused a PDF attachment because it could not find its rendering
    // dependency (`pdf.attach` 5028). Upstream words this as "pdftoppm not installed", but it
    // really means "not on my PATH": the managed Hermes is a launchd agent whose PATH is the
    // bare /usr/bin:/bin:/usr/sbin:/sbin, so a Homebrew poppler is invisible to it (HG-58).
    // The conversation is fine and the words are still on screen, but nothing the phone can do
    // makes the next attempt land, so the tap is withheld rather than replayed into the same
    // refusal — the HG-29 rule.
    PDF_RENDER_DEPENDENCY_MISSING("HR-SESS-016"),
    // The Mac answered, but the answer was too large for the relay to carry, so the Connector
    // dropped it and said so (`connector/src/oversized-frame.ts`, JSON-RPC -32001). What grows is
    // the conversation itself: Hermes stores an attachment as a reference but re-inlines it as
    // base64 on every read, so one 37-page PDF turns a `session.resume` answer into 12.59 MiB and
    // the whole transcript into 26.3 MiB. Retrying repeats it byte for byte, so the tap is
    // withheld — the HG-29 rule — and the conversation is still readable through history.
    SESSION_TOO_LARGE("HR-SESS-017"),
    SESSION_CREATE_UNCONFIRMED("HR-SESS-018"),
    SUBAGENT_UNFINISHED("HR-SESS-019"),
    MESSAGE_DELIVERY_UNCONFIRMED("HR-SESS-020"),
    UNSENT_COMPOSER_OCCUPIED("HR-SESS-021"),
    MESSAGE_OUTCOME_UNKNOWN("HR-SESS-022"),
    MESSAGE_JOURNAL_FAILED("HR-SESS-030"),
    INSTALL_PERMISSION_REQUIRED("HR-PERM-003"),
    GALLERY_PERMISSION_REQUIRED("HR-PERM-004"),
    MICROPHONE_PERMISSION_REQUIRED("HR-PERM-005"),
    VOICE_UNAVAILABLE("HR-VOICE-001"),
    VOICE_RECOGNITION_FAILED("HR-VOICE-002"),
    VOICE_DISCONNECTED("HR-VOICE-003"),
    VOICE_FINAL_TIMEOUT("HR-VOICE-004"),
    VOICE_EMPTY("HR-VOICE-005"),
    VOICE_STORAGE_FAILED("HR-VOICE-006"),
    HISTORY_INCOMPLETE("HR-SYNC-001"),
    RUN_UNCONFIRMED("HR-SYNC-002"),
    // The Mac's Hermes answered the transcript request with a 5xx. The conversation and the
    // connection are both fine — the failure is inside Hermes, and the relay forwarded it
    // faithfully. Retrying repeats it, so the tap is withheld and the copy points at the Mac.
    HISTORY_UPSTREAM_FAILED("HR-SYNC-003"),
    // The transcript arrived and could not be parsed: a shape this build does not understand.
    // Distinct from a 5xx (the Mac is fine) and from a dropped connection (the bytes arrived).
    // The same bytes parse the same way next time, so the app has to be updated instead.
    HISTORY_UNREADABLE("HR-SYNC-004"),
    HISTORY_PREVIEW_FAILED("HR-SYNC-005"),
    ACCOUNT_PROFILE_CONFLICT("HR-SYNC-006"),
    ACCOUNT_PROFILE_SYNC_RESET("HR-SYNC-007"),
    ACCOUNT_PROFILE_NAME_INVALID("HR-SYNC-008"),
    ACCOUNT_PROFILE_AVATAR_INVALID("HR-SYNC-009"),
    MODEL_SYNC_CONFLICT("HR-SYNC-012"),
    MODEL_SYNC_RESET("HR-SYNC-013"),
    MODEL_SYNC_INVALID("HR-SYNC-014"),
    MODEL_SYNC_QUOTA("HR-SYNC-015"),
    MODEL_SYNC_PENDING("HR-SYNC-016"),
    MODEL_SYNC_STORAGE("HR-SYNC-017"),
    NOTIFICATION_ACTION_FAILED("HR-NOTIF-001"),
    // Registering this phone's FCM token with the Relay failed (HG-94). Nothing is lost: the
    // 15-minute JobScheduler sync and the foreground socket keep running, so alerts are only
    // slower. The token itself never enters the technical cause.
    PUSH_REGISTRATION_FAILED("HR-NOTIF-002"),
    SEARCH_FAILED("HR-SEARCH-001"),
    FEEDBACK_UNAVAILABLE("HR-FEEDBACK-001"),
    FEEDBACK_SUBMIT_FAILED("HR-FEEDBACK-002"),
    FEEDBACK_REJECTED("HR-FEEDBACK-003"),
    FEEDBACK_RATE_LIMITED("HR-FEEDBACK-004"),
    CRON_DELIVERY_FAILED("HR-CRON-001"),
    // The job itself failed, so the fix is the job — as opposed to HR-CRON-001, where the run
    // succeeded and only its delivery did not. The detail screen used to label this case
    // HR-RPC-001, a transport code that says nothing about a schedule.
    CRON_RUN_FAILED("HR-CRON-002"),
    // The tap the user just made, as opposed to CRON_RUN_FAILED's run that already happened. Only
    // reached when the server sent no stable code of its own — when it did, that code is shown.
    // This replaces the blanket HR-RPC-001 the cron screens used to print for every throwable
    // (HG-51): a transport code claimed to know a cause that had never been read off the wire.
    CRON_ACTION_FAILED("HR-CRON-003"),
    MESSAGING_LIST_FAILED("HR-MSG-001"),
    MESSAGING_SAVE_FAILED("HR-MSG-002"),
    MESSAGING_PROFILE_CONFLICT("HR-MSG-003"),
    MESSAGING_PLATFORM_FAILED("HR-MSG-004"),
    MESSAGING_RESTART_FAILED("HR-MSG-005"),
    // The Connector checked the Mac's own Hermes against the REST contract this app depends on
    // (docs/HERMES_CONTRACT.md §2) and found it wanting. Hermes GO no longer pins Hermes, so these
    // are what an owner's `hermes update` moving an upstream route looks like — named up front
    // instead of as a vague failure later. None is retryable: only updating Hermes or the app helps.
    HERMES_INCOMPATIBLE("HR-COMPAT-001"),
    HERMES_FEATURES_MISSING("HR-COMPAT-002"),
    HERMES_BELOW_MINIMUM("HR-COMPAT-003"),
    LINK_NO_HANDLER("HR-LINK-001"),
    LINK_NOT_OPENABLE("HR-LINK-002"),
    UNKNOWN("HR-UNKNOWN-001"),
    ;

    /**
     * Compact display form for tight inline surfaces (a bubble status line, a badge): the code
     * without its `HR-` prefix, e.g. `SESS-007`. Still unique and still names the area; every
     * other surface — toasts, pages, diagnostics, docs — keeps the full [value].
     */
    val compact: String get() = value.removePrefix("HR-")

    companion object {
        /**
         * The registered code with this [value], or null.
         *
         * For stable codes arriving from the server: when it names something this build knows, the
         * user gets that meaning and its explanation; when it does not — a newer Gateway, a code
         * added after this APK shipped — the caller falls back to its own, rather than inventing a
         * meaning for a string it cannot read. Never guess by prefix: `HR-CRON-*` is a family, not
         * a synonym.
         */
        fun fromValue(value: String?): AppErrorCode? =
            value?.let { code -> entries.firstOrNull { it.value == code } }
    }
}

/** Language-independent error data passed from a boundary to UI/notification renderers. */
data class AppError(
    val code: AppErrorCode,
    val retryable: Boolean,
    val technicalCause: String? = null,
    val stage: String? = null,
) {
    fun sanitizedDiagnostic(): String = buildString {
        append("code=").append(code.value)
        stage?.let { append("\nstage=").append(it.take(80)) }
        technicalCause?.let { append("\ncause=").append(redactDiagnostic(it)) }
    }
}

/**
 * Strips credential-shaped substrings. Split out from [redactDiagnostic] so the diagnostic log can
 * reuse the same rules without the 1,000-character cap, which only makes sense for a summary meant
 * to be copied into a chat. Anything leaving the app goes through here: MissionGo, like any
 * diagnostic sink, keeps host-supplied text verbatim, so redaction has to happen on our side.
 */
fun redactSecrets(value: String): String = value
    // The optional scheme word matters: `Authorization: Bearer <credential>` is the common shape,
    // and a value pattern that stops at the first space eats only the word "Bearer" and leaves the
    // credential in the clear.
    .replace(
        Regex("(?i)(token|authorization|cookie|password)\\s*[:=]\\s*(?:(?:bearer|basic|digest|token)\\s+)?[^\\s,;]+"),
        "$1=<redacted>",
    )
    .replace(Regex("(?i)([?&](?:token|ticket|key|signature)=)[^&\\s]+"), "$1<redacted>")

/** Defense-in-depth redaction for copyable diagnostic summaries. */
fun redactDiagnostic(value: String): String = redactSecrets(value).take(1_000)
