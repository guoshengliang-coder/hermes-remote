package com.hermes.client.ui.chat

import com.hermes.client.data.network.ServerEvent
import com.hermes.client.data.network.bool
import com.hermes.client.data.network.str
import com.hermes.client.data.network.strList
import com.hermes.client.data.repository.SubagentStatus
import com.hermes.client.data.repository.SUBAGENT_STATUS_EVENTS
import com.hermes.client.data.repository.foldSubagentEvent
import com.hermes.client.domain.ChatMessage
import com.hermes.client.domain.Role
import com.hermes.client.domain.ToolCall
import com.hermes.client.domain.ToolStatus
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

private val displayJson = Json { prettyPrint = true }
private val extraBlankLines = Regex("\\n[ \\t]*\\n(?:[ \\t]*\\n)+")

/**
 * Turns gateway payloads into human-readable text. Some Hermes tools wrap their actual output
 * as {"output":"...\\n..."}; showing that JSON verbatim leaves escaped newlines in chat.
 * Preserve genuinely structured results, but unwrap the common text containers first.
 */
internal fun normalizeDisplayPayload(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return raw
    if (!trimmed.startsWith("{") && !trimmed.startsWith("[") && !trimmed.startsWith("\"")) return raw
    val parsed = runCatching { Json.parseToJsonElement(trimmed) }.getOrNull() ?: return raw

    fun unwrap(element: JsonElement, depth: Int = 0): String? {
        if (depth > 2) return null
        if (element is JsonPrimitive && element.isString) return element.content
        if (element is JsonObject) {
            for (key in listOf("output", "result", "content", "text")) {
                val candidate = element[key] ?: continue
                unwrap(candidate, depth + 1)?.let { return it }
            }
        }
        return null
    }

    return unwrap(parsed) ?: runCatching {
        displayJson.encodeToString(JsonElement.serializer(), parsed)
    }.getOrDefault(raw)
}

private data class OrganizedAssistantContent(
    val text: String,
    val tools: List<ToolCall>,
)

/**
 * Hermes history can flatten terminal/tool payloads into the assistant's prose, for example:
 *
 *   Checking the process.
 *   {"status":"not_found", ...}
 *   {"output":"line 1\\nline 2"}
 *
 * Rendering that verbatim is both noisy and unreadable. Pull embedded JSON payloads back into
 * collapsed tool cards, hide expected polling misses, and keep only the actual answer as prose.
 */
private fun organizeAssistantContent(
    raw: String,
    existingTools: List<ToolCall> = emptyList(),
): OrganizedAssistantContent {
    val verifier = extractFileMutationVerifier(raw)
    // Hermes injects <untrusted_tool_result> blocks for the model's safety boundary. Those tags,
    // warnings, and raw payloads are protocol details. Consumer chat apps render only a compact
    // tool/source card, never the security wrapper as assistant prose.
    val untrusted = extractUntrustedToolResults(verifier.text)
    val displayRaw = untrusted.text
    val initialTools = existingTools.toMutableList().apply {
        verifier.tool?.let { extracted ->
            if (none { it.id == extracted.id || (it.name == extracted.name && it.output == extracted.output) }) add(extracted)
        }
        untrusted.tools.forEach { extracted ->
            if (none { it.output.trim() == extracted.output.trim() && it.name == extracted.name }) add(extracted)
        }
    }

    if (!displayRaw.contains('{')) {
        return OrganizedAssistantContent(normalizeDisplayPayload(displayRaw).trim(), initialTools)
    }

    val prose = StringBuilder()
    val tools = initialTools
    var cursor = 0
    var searchFrom = 0
    var extracted = 0
    val objectEnds = embeddedObjectEnds(displayRaw)
    // Invalid nested JSON must not turn repeated substring/parse attempts into another O(n²)
    // path. Unrecognized or over-budget fragments remain prose, without truncating any bytes.
    var parseBudget = displayRaw.length.toLong() * 4

    while (searchFrom < displayRaw.length) {
        val start = displayRaw.indexOf('{', searchFrom)
        if (start < 0) break
        val endExclusive = objectEnds[start]
        if (endExclusive == null || endExclusive - start > parseBudget) {
            searchFrom = start + 1
            continue
        }
        parseBudget -= endExclusive - start
        val obj = parseEmbeddedObject(displayRaw, start, endExclusive)
        if (obj == null) {
            searchFrom = start + 1
            continue
        }
        val embedded = classifyEmbeddedObject(obj)
        if (embedded == null) {
            searchFrom = endExclusive
            continue
        }

        val before = displayRaw.substring(cursor, start)
        val (keptProse, processLabel) = detachProcessNarration(before)
        prose.append(keptProse)

        if (!embedded.hidden && embedded.output.isNotBlank() &&
            tools.none { it.output.trim() == embedded.output.trim() }
        ) {
            val embeddedMeta = parseToolPayloadMeta(obj.toString())
            tools += ToolCall(
                id = "embedded-${displayRaw.hashCode()}-${extracted++}",
                name = processLabel ?: embedded.defaultLabel,
                status = ToolStatus.DONE,
                output = embedded.output,
                command = embeddedMeta?.command,
                exitCode = embeddedMeta?.exitCode,
                durationMs = embeddedMeta?.durationMs,
            )
        }
        cursor = endExclusive
        searchFrom = endExclusive
    }

    // No recognized embedded payload: preserve ordinary prose/code containing braces.
    if (cursor == 0) {
        return OrganizedAssistantContent(normalizeDisplayPayload(displayRaw).trim(), initialTools)
    }

    prose.append(displayRaw.substring(cursor))
    val cleanText = extraBlankLines.replace(prose.toString(), "\n\n").trim()
    return OrganizedAssistantContent(cleanText, tools)
}

private data class FileMutationVerifierExtraction(
    val text: String,
    val tool: ToolCall?,
)

private val fileMutationVerifierHeader = Regex(
    "(?im)^[ \\t]*File-mutation verifier[ \\t]*:[ \\t]*",
)
private val unixAbsolutePath = Regex("(?<![A-Za-z0-9_])/(?:[^\\s,;:()]+/)*[^\\s,;:()]+")
private val windowsAbsolutePath = Regex("(?i)\\b[A-Z]:\\\\(?:[^\\s,;:()]+\\\\)*[^\\s,;:()]+")

/**
 * Hermes can append its file-mutation verification report to otherwise normal prose. It is a
 * machine footer, not Markdown authored for the reader. Keep the operation/reason behind a tool
 * card, but strip local absolute paths before they can reach the UI or copy/export surfaces.
 */
private fun extractFileMutationVerifier(raw: String): FileMutationVerifierExtraction {
    val header = fileMutationVerifierHeader.find(raw) ?: return FileMutationVerifierExtraction(raw, null)
    val details = raw.substring(header.range.last + 1).trim()
    if (details.isBlank()) return FileMutationVerifierExtraction(raw.substring(0, header.range.first).trimEnd(), null)
    val redacted = windowsAbsolutePath.replace(
        unixAbsolutePath.replace(details, "<path>"),
        "<path>",
    )
    return FileMutationVerifierExtraction(
        text = raw.substring(0, header.range.first).trimEnd(),
        tool = ToolCall(
            id = "file-mutation-verifier-${raw.hashCode()}",
            name = "部分文件操作未完成",
            status = ToolStatus.DONE,
            output = redacted,
            exitCode = 1,
        ),
    )
}

private data class UntrustedExtraction(
    val text: String,
    val tools: List<ToolCall>,
)

private val untrustedOpenTag = Regex(
    "<untrusted_tool_result\\b([^>]*)>",
    setOf(RegexOption.IGNORE_CASE),
)
private val untrustedSource = Regex("source\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
private const val UNTRUSTED_CLOSE_TAG = "</untrusted_tool_result>"

private fun extractUntrustedToolResults(raw: String): UntrustedExtraction {
    if (!raw.contains("<untrusted_tool_result", ignoreCase = true)) {
        return UntrustedExtraction(raw, emptyList())
    }

    val clean = StringBuilder()
    val tools = mutableListOf<ToolCall>()
    var cursor = 0
    var index = 0
    while (cursor < raw.length) {
        val open = untrustedOpenTag.find(raw, cursor) ?: break
        clean.append(raw.substring(cursor, open.range.first))
        val bodyStart = open.range.last + 1
        val closeStart = raw.indexOf(UNTRUSTED_CLOSE_TAG, bodyStart, ignoreCase = true)
        val bodyEnd = if (closeStart >= 0) closeStart else raw.length
        val body = raw.substring(bodyStart, bodyEnd).trim()
        val source = untrustedSource.find(open.groupValues[1])?.groupValues?.getOrNull(1)
        val usefulStart = body.indexOfFirst { it == '{' || it == '[' }
        val useful = if (usefulStart >= 0) normalizeDisplayPayload(body.substring(usefulStart)) else ""
        tools += ToolCall(
            id = "untrusted-${raw.hashCode()}-${index++}",
            name = toolSourceLabel(source),
            status = ToolStatus.DONE,
            // Keep data available behind an explicit expand action, but discard the repetitive
            // English "treat as data" safety preamble that has no user-facing value.
            output = useful.trim(),
        )
        cursor = if (closeStart >= 0) closeStart + UNTRUSTED_CLOSE_TAG.length else raw.length
    }
    if (cursor < raw.length) clean.append(raw.substring(cursor))
    return UntrustedExtraction(
        text = extraBlankLines.replace(clean.toString(), "\n\n").trim(),
        tools = tools,
    )
}

private fun toolSourceLabel(source: String?): String = when (source?.lowercase()) {
    "web_search", "web-search", "search" -> "网页搜索"
    "browser", "web_browser" -> "浏览器结果"
    "terminal", "shell", "bash" -> "终端结果"
    else -> "工具结果"
}

private data class EmbeddedPayload(
    val output: String,
    val defaultLabel: String,
    val hidden: Boolean = false,
)

private fun classifyEmbeddedObject(obj: JsonObject): EmbeddedPayload? {
    val status = (obj["status"] as? JsonPrimitive)?.content?.lowercase()
    val error = (obj["error"] as? JsonPrimitive)?.content.orEmpty()
    val wrapped = listOf("output", "result", "content", "text")
        .firstNotNullOfOrNull { key -> obj[key]?.let { normalizeDisplayPayload(it.toString()) } }

    if (wrapped != null) {
        val label = if (wrapped.contains("github.com", ignoreCase = true) ||
            wrapped.contains("Token scopes", ignoreCase = true)
        ) "终端结果" else "工具结果"
        return EmbeddedPayload(wrapped.trim(), label)
    }

    // A background-process poll commonly returns not_found after the command has already ended.
    // It is an implementation detail, not an answer or a user-facing error.
    if (status == "not_found" || error.contains("No process with ID", ignoreCase = true)) {
        return EmbeddedPayload("", "后台检查", hidden = true)
    }

    if (status != null || error.isNotBlank()) {
        return EmbeddedPayload(
            displayJson.encodeToString(JsonElement.serializer(), obj),
            "执行详情",
        )
    }
    return null
}

/** One pass finds every balanced object, including complete objects inside an unfinished outer. */
private fun embeddedObjectEnds(raw: String): Map<Int, Int> {
    val starts = ArrayDeque<Int>()
    val ends = HashMap<Int, Int>()
    var inString = false
    var escaped = false
    for (i in raw.indices) {
        val ch = raw[i]
        if (inString) {
            when {
                // A literal newline is invalid in JSON strings. Recover scanning so a later
                // standalone tool object is still recognized after malformed prose/code.
                ch == '\n' || ch == '\r' -> { inString = false; escaped = false }
                escaped -> escaped = false
                ch == '\\' -> escaped = true
                ch == '"' -> inString = false
            }
            continue
        }
        when (ch) {
            '"' -> if (starts.isNotEmpty()) inString = true
            '{' -> starts.addLast(i)
            '}' -> if (starts.isNotEmpty()) ends[starts.removeLast()] = i + 1
        }
    }
    return ends
}

private fun parseEmbeddedObject(raw: String, start: Int, endExclusive: Int): JsonObject? =
    runCatching { Json.parseToJsonElement(raw.substring(start, endExclusive)) as? JsonObject }.getOrNull()

/**
 * A short paragraph immediately introducing a JSON payload is process narration, not the final
 * answer. Remove it from prose and reuse it as the collapsed card's label when concise.
 */
private fun detachProcessNarration(text: String): Pair<String, String?> {
    val trimmedEnd = text.trimEnd()
    if (trimmedEnd.isBlank()) return "" to null
    val split = trimmedEnd.lastIndexOf("\n\n")
    val paragraph = trimmedEnd.substring(split + 2).trim()
    val looksLikeNarration = paragraph.length in 2..80 &&
        !paragraph.contains("```") &&
        !paragraph.startsWith("#") &&
        !paragraph.startsWith("-") &&
        !paragraph.startsWith("•")
    if (!looksLikeNarration) return text to null

    val kept = if (split >= 0) trimmedEnd.substring(0, split).trimEnd() else ""
    val label = paragraph.trimEnd('。', '.', '：', ':').take(28)
    return kept to label
}

/** Inspect delivery provenance before the media parser removes references from raw history. */
internal fun assistantDeliveryText(raw: String): String = organizeAssistantContent(raw).text

internal fun ChatMessage.organizedForDisplay(): ChatMessage {
    if (isError) return this
    if (role == Role.USER) {
        // Hermes appends its context-compression snapshot to the trailing user turn, so a real
        // prompt can arrive with pages of scaffolding stapled to it (HG-16). Cut the scaffolding
        // and keep what the user typed. A turn that was scaffolding ALONE keeps its text: it is
        // about to become a timeline note, whose expanded body shows the original.
        //
        // Attachment context notes are cut the same way and for the same reason, except they can
        // land on either side of the person's own words (HG-24). An @-reference's fetched
        // content rides the same turn behind a "--- Attached Context ---" footer (HG-125).
        val visible = withoutCompressionScaffolding(withoutAttachedContextScaffolding(text))
        val stripped = withoutAttachmentScaffolding(visible)
        return if (stripped.isBlank() || stripped == text) this else copy(
            text = stripped,
            omitExcerptMedia = omitExcerptMedia || (visible != text && (images.isNotEmpty() || files.isNotEmpty())),
        )
    }
    // REST history preserves Hermes tool turns as role="tool"; the domain mapper represents
    // unknown/non-chat roles as SYSTEM. Those turns contain the same untrusted wrappers as live
    // assistant output and must be collapsed too. Leave ordinary system notices untouched.
    val isToolHistory = role == Role.SYSTEM &&
        text.contains("untrusted_tool_result", ignoreCase = true)
    if (role != Role.ASSISTANT && !isToolHistory) return this
    val organized = organizeAssistantContent(text, tools)
    val parsed = com.hermes.client.domain.parseMessageContent(organized.text)
    val parsedTools = organized.tools.map { tool ->
        val content = com.hermes.client.domain.parseMessageContent(tool.output)
        tool to content
    }
    val hasProcessMedia = parsedTools.any { it.second.images.isNotEmpty() || it.second.files.isNotEmpty() }
    return copy(
        text = parsed.text,
        deliveredImageIds = if (deliveredImageIds == null && !hasProcessMedia) null else
            (deliveredImageIds ?: images.map { it.id }.toSet()) + parsed.images.map { it.id },
        deliveredFileIds = if (deliveredFileIds == null && !hasProcessMedia) null else
            (deliveredFileIds ?: files.map { it.id }.toSet()) + parsed.files.map { it.id },
        images = (images + parsed.images + parsedTools.flatMap { it.second.images }).distinctBy { it.id },
        files = (files + parsed.files + parsedTools.flatMap { it.second.files }).distinctBy { it.id },
        tools = parsedTools.map { (tool, content) -> tool.copy(output = content.text) },
    )
}

// A hidden assistant can close an interrupted tool chain. Only its status is public.
// Sanitize again here because live-field inheritance can attach tools to a stored row.
private fun ChatMessage.presentationRow(): ChatMessage? {
    if (role != Role.ASSISTANT || displayKind != "hidden") return this
    if (!interrupted) return null
    return ChatMessage(id, Role.ASSISTANT, "", timestamp = timestamp, serverId = serverId,
        interrupted = true, finishReason = finishReason)
}

/**
 * Hermes may persist one user turn as several adjacent assistant records (typically one around
 * each tool call). Consumer chat UIs present those records as one answer: otherwise every small
 * fragment gets its own copy/feedback/read-aloud row and those actions only target a fragment.
 *
 * Keep user/system boundaries intact, but combine adjacent assistant records after sanitizing
 * them. The newest record supplies the stable id and streaming state, while copy/read-aloud sees
 * the complete text produced during that turn.
 */
internal fun List<ChatMessage>.organizedConversationTurns(): List<ChatMessage> {
    val turns = mutableListOf<ChatMessage>()
    for (raw in this) {
        val message = raw.presentationRow()?.organizedForDisplay() ?: continue
        val previous = turns.lastOrNull()
        if (message.role != Role.ASSISTANT || previous?.role != Role.ASSISTANT) {
            turns += message
            continue
        }

        turns[turns.lastIndex] = mergeAssistantTurns(previous, message)
    }
    return turns
}

/**
 * Raw Hermes history can split one answer into several assistant records around tool activity.
 * The streaming renderer needs one stable source for that whole answer: following only the last
 * raw record changes the source id and briefly replaces an already visible answer with its empty
 * typewriter placeholder. Everything after the latest user message belongs to the same response
 * turn; non-assistant rows remain available to the normal transcript organizer.
 */
internal fun List<ChatMessage>.latestAssistantTurnSource(): ChatMessage? {
    val latestUser = indexOfLast { it.role == Role.USER }
    return asSequence()
        .drop(latestUser + 1)
        .filter { it.role == Role.ASSISTANT }
        .mapNotNull { it.presentationRow() }
        .reduceOrNull(::mergeAssistantTurns)
}

/**
 * A partial Markdown/tool payload may sanitize to an empty display snapshot for one tick. Once a
 * stream has painted useful content, keep that content until the next non-empty snapshot (or the
 * authoritative completion) instead of collapsing the whole assistant turn for a frame.
 */
internal fun retainVisibleStreamingSnapshot(
    previous: ChatMessage?,
    candidate: ChatMessage,
): ChatMessage {
    if (!candidate.isStreaming || previous == null || previous.id != candidate.id) return candidate
    val previousVisible = previous.text.isNotBlank() || previous.thinking.isNotBlank() ||
        previous.tools.isNotEmpty() || previous.images.isNotEmpty() || previous.files.isNotEmpty()
    val candidateVisible = candidate.text.isNotBlank() || candidate.thinking.isNotBlank() ||
        candidate.tools.isNotEmpty() || candidate.images.isNotEmpty() || candidate.files.isNotEmpty()
    return if (previousVisible && !candidateVisible) previous.copy(isStreaming = true) else candidate
}


/**
 * A turn shows a time separator above it when it is the first stamped turn or when more than
 * [gapMinutes] passed since the previous stamped turn. Unstamped turns never show one.
 */
internal fun showsTimeSeparator(previousTs: Long?, ts: Long?, gapMinutes: Long = 20): Boolean {
    ts ?: return false
    previousTs ?: return true
    return ts - previousTs >= gapMinutes * 60_000
}

/**
 * How many leading rows of each list lie outside the other's window: `(history, current)`.
 *
 * Before HG-104 a history snapshot and the transcript on screen always began at the same row, so
 * position and per-role ordinal identified the same turn on both sides. A transcript held in pages
 * breaks that: the phone may hold older pages the snapshot does not carry, or (after a gap) the
 * snapshot may start with rows the phone never had. Both ends are measured by [ChatMessage.serverId];
 * IDs identify shared rows; their numeric values do not order a compacted display view. With no
 * shared ID, only the pending local tail can inherit history identities by role ordinal.
 */
internal fun windowSkips(history: List<ChatMessage>, current: List<ChatMessage>): Pair<Int, Int> {
    val positions = current.mapIndexedNotNull { i, message -> message.serverId?.let { it to i } }.toMap()
    history.forEachIndexed { i, message ->
        val shared = message.serverId?.let { positions[it] }
        if (shared != null) return i to shared
    }
    // Before REST has assigned IDs, retain the existing per-role live-tail alignment.
    // Otherwise there is no shared identity and no safe numeric ordering to infer.
    val pendingStart = current.indexOfFirst { it.serverId == null }
    return if (history.firstOrNull()?.serverId == null) 0 to 0
        else 0 to if (pendingStart >= 0) pendingStart else current.size
}

/**
 * History reconciliation replaces the live transcript wholesale. When the gateway's history rows
 * carry no created_at, inherit the live message's local stamp by position+role so time separators
 * survive the swap; a position mismatch simply yields no stamp, never a wrong one. Positions are
 * counted from where the two windows meet ([windowSkips]).
 */
internal fun inheritTimestamps(history: List<ChatMessage>, current: List<ChatMessage>): List<ChatMessage> {
    val (skipHistory, skipCurrent) = windowSkips(history, current)
    return history.mapIndexed { index, message ->
        if (message.timestamp != null || index < skipHistory) return@mapIndexed message
        val live = current.getOrNull(index - skipHistory + skipCurrent)
        if (live != null && live.role == message.role) message.copy(timestamp = live.timestamp) else message
    }
}

/**
 * Reuse existing message IDENTITY across a history swap. Reconciliation replaces locally
 * streamed messages (local u-/a- prefixed ids) with REST history (h- prefixed ids); if ids change, every list key
 * derived from them changes too, and the reader's viewport anchor is torn up mid-scroll.
 * Alignment is per-role ordinal: the k-th USER message of [history] takes the k-th USER id of
 * [current], and likewise per role. Acceptance already guarantees [history] covers every
 * locally observed turn, so matched prefixes are the same logical messages; genuinely new
 * tail messages keep their fresh history ids.
 *
 * Ordinals start where the two windows meet ([windowSkips], HG-104): rows only one side holds
 * are older than everything the other side has and keep their own ids. Counting them would hand
 * every turn the id of an older one — and [inheritStreamFields] matches by id.
 */
internal fun alignMessageIds(history: List<ChatMessage>, current: List<ChatMessage>): List<ChatMessage> {
    val (skipHistory, skipCurrent) = windowSkips(history, current)
    val idsByRole = current.drop(skipCurrent).groupBy { it.role }
        .mapValues { (_, msgs) -> msgs.map { it.id }.iterator() }
    return history.mapIndexed { index, message ->
        if (index < skipHistory) return@mapIndexed message
        val ids = idsByRole[message.role]
        if (ids != null && ids.hasNext()) message.copy(id = ids.next()) else message
    }
}

/**
 * [incoming] with the older rows of [current] it does not carry kept in front of it (HG-104).
 *
 * History arrives as the newest page merged into what the repository holds, which is normally the
 * same window the screen shows. When it is shorter — the repository's copy was evicted, or the
 * snapshot is a bare tail — the rows the reader already has, and may be looking at, must not
 * vanish. They are only grafted when [current] reaches into [incoming]; if every row on screen is
 * older than the snapshot there is an unknown gap between them, and the snapshot stands alone.
 */
internal fun graftOlderHead(incoming: List<ChatMessage>, current: List<ChatMessage>): List<ChatMessage> {
    val start = incoming.firstOrNull()?.serverId ?: return incoming
    val boundary = current.indexOfFirst { it.serverId == start }
    if (boundary <= 0) return incoming
    val incomingIds = incoming.mapNotNullTo(HashSet()) { it.serverId }
    val head = current.take(boundary).filterNot { it.serverId in incomingIds }
    return head + incoming
}

/**
 * The rows of [current] a snapshot starting at [snapshotStart] can speak for: everything except
 * held rows older than it. A null start (no ids) means all of them, as before paging.
 */
internal fun rowsFrom(current: List<ChatMessage>, snapshotStart: Long?): List<ChatMessage> {
    if (snapshotStart == null) return current
    val boundary = current.indexOfFirst { it.serverId == snapshotStart }
    return if (boundary >= 0) current.drop(boundary) else current.filter { it.serverId == null }
}

/**
 * Older rows to put in front of [current] from [merged], the whole transcript after an older page
 * was merged (HG-104): exactly those older than the first row [current] holds, and not already
 * on screen. With no server row on screen at all there is nothing to anchor them to, so nothing
 * is taken — the next history reconcile brings the transcript in whole.
 */
internal fun olderRowsFor(merged: List<ChatMessage>, current: List<ChatMessage>): List<ChatMessage> {
    val first = current.firstOrNull()?.serverId ?: return emptyList()
    val boundary = merged.indexOfFirst { it.serverId == first }
    if (boundary <= 0) return emptyList()
    val held = current.mapNotNullTo(HashSet()) { it.serverId }
    return merged.take(boundary).filter { it.serverId != null && it.serverId !in held }
}

/**
 * REST history models less than the live transcript: reasoning and tool results exist only as far
 * as the gateway sends them, and the in-flight bubble's streaming state never does. A reconcile
 * may correct and add, but must not delete what it does not model (HG-8, 2026-09-05). A blank
 * field on the aligned REST row inherits the live row's value by id; a persisted tool call whose
 * result REST cannot carry keeps the live result; and while the run is still active the tail
 * assistant keeps the live streaming state so the running indicator survives the swap.
 */
internal fun inheritStreamFields(
    history: List<ChatMessage>,
    current: List<ChatMessage>,
    runActive: Boolean,
    runStartedAt: Long? = null,
): List<ChatMessage> {
    val liveById = current.associateBy { it.id }
    val liveStreaming = runActive && current.any { it.role == Role.ASSISTANT && it.isStreaming }
    val tailAssistant = history.indexOfLast { it.role == Role.ASSISTANT }
    val lastUser = history.indexOfLast { it.role == Role.USER }
    return history.mapIndexed { index, message ->
        val live = liveById[message.id]?.takeIf { it.role == message.role }
        val merged = if (live == null) message else message.copy(
            thinking = message.thinking.ifBlank { live.thinking },
            thinkingSource = message.thinkingSource ?: live.thinkingSource,
            thinkingParts = message.thinkingParts.ifEmpty { live.thinkingParts },
            tools = when {
                message.tools.isEmpty() -> live.tools
                else -> {
                    val liveTools = live.tools.associateBy { it.id }
                    message.tools.map { tool ->
                        val known = liveTools[tool.id]
                        if (known == null || tool.output.isNotBlank()) tool else tool.copy(
                            output = known.output,
                            command = tool.command ?: known.command,
                            exitCode = tool.exitCode ?: known.exitCode,
                            durationMs = tool.durationMs ?: known.durationMs,
                            todos = tool.todos.ifEmpty { known.todos },
                        )
                    }
                }
            },
        )
        // A cold reopen can know the run is active before it has observed any live delta. REST
        // may already contain the in-progress assistant row; treat that tail as the live bubble
        // so the next delta continues it instead of appending a second assistant turn (HG-122).
        val activeTail = runActive && index == tailAssistant && tailAssistant > lastUser &&
            (runStartedAt == null || message.timestamp == null || message.timestamp >= runStartedAt - 1_000L)
        if ((liveStreaming || activeTail) && index == tailAssistant) merged.copy(isStreaming = true) else merged
    }
}

/** Merge two already display-ready assistant records without re-running content sanitization. */
internal fun mergeAssistantTurns(previous: ChatMessage, message: ChatMessage): ChatMessage {
    val toolsById = linkedMapOf<String, ToolCall>()
    (previous.tools + message.tools).forEach { tool -> toolsById[tool.id] = tool }
    return message.copy(
        // Earliest id: later records fold INTO this turn, so its identity must not move.
        id = previous.id,
        text = joinTurnParts(previous.text, message.text),
        thinking = joinTurnParts(previous.thinking, message.thinking),
        thinkingSource = message.thinkingSource ?: previous.thinkingSource,
        thinkingParts = previous.thinkingParts + message.thinkingParts,
        timestamp = previous.timestamp ?: message.timestamp,
        images = (previous.images + message.images).distinctBy { it.id },
        files = (previous.files + message.files).distinctBy { it.id },
        deliveredImageIds = if (previous.deliveredImageIds == null && message.deliveredImageIds == null) null else
            (previous.deliveredImageIds ?: previous.images.map { it.id }.toSet()) +
            (message.deliveredImageIds ?: message.images.map { it.id }.toSet()),
        deliveredFileIds = if (previous.deliveredFileIds == null && message.deliveredFileIds == null) null else
            (previous.deliveredFileIds ?: previous.files.map { it.id }.toSet()) +
            (message.deliveredFileIds ?: message.files.map { it.id }.toSet()),
        tools = toolsById.values.toList(),
        isError = previous.isError || message.isError,
        interrupted = previous.interrupted || message.interrupted,
    )
}

/**
 * Cheap per-snapshot stabilizer for RAW streaming markdown. Full sanitization stays deferred to
 * message.complete (regex passes per token would be O(n²)); these bounded passes remove only the
 * constructs that make the parse structure of already-rendered text flip between 64ms snapshots —
 * which, with the list pinned to the bottom edge, reads as violent content jumping:
 *
 * 1. An `<untrusted_tool_result>` wrapper whose close tag has not streamed in yet: everything
 *    after the opener is unfinished tool payload; hide it behind [toolDataPlaceholder].
 * 2. A trailing tool-payload JSON object that has not balanced yet: its `#`/`*`/backtick bytes
 *    stream straight into the markdown parser and restyle earlier lines on every snapshot.
 * 3. An odd number of code fences leaves the final fence open, so trailing prose renders as code
 *    until the closing fence arrives and then reflows; close the fence per snapshot instead.
 */
internal fun stabilizeStreamingMarkdown(raw: String, toolDataPlaceholder: String): String {
    val wrapperStart = raw.lastIndexOf("<untrusted_tool_result", ignoreCase = true)
    if (wrapperStart >= 0 && raw.indexOf(UNTRUSTED_CLOSE_TAG, wrapperStart, ignoreCase = true) < 0) {
        return closeOpenFence(raw.substring(0, wrapperStart)).withStreamingPlaceholder(toolDataPlaceholder)
    }
    val jsonStart = findTrailingUnbalancedJson(raw)
    if (jsonStart >= 0) {
        return closeOpenFence(raw.substring(0, jsonStart)).withStreamingPlaceholder(toolDataPlaceholder)
    }
    return closeOpenFence(raw)
}

/**
 * Render snapshot for a streaming tail: mask the unfinished trailing payload, then run the SAME
 * display organization the completion pass uses. A tool payload that balances mid-stream thereby
 * becomes a collapsed tool card in the very next snapshot — instead of first exploding into raw
 * markdown and then collapsing again at message.complete, the two largest visible jumps left.
 * Running this per token would approach O(n²); per 64ms snapshot on a background dispatcher it is
 * a few regex passes over one record.
 */
internal fun ChatMessage.stabilizedForStreaming(toolDataPlaceholder: String): ChatMessage =
    if (text.isBlank()) this
    else copy(text = stabilizeStreamingMarkdown(text, toolDataPlaceholder)).organizedForDisplay()

private val fenceLine = Regex("(?m)^\\s*```")
private val streamedJsonLineStart = Regex("(?m)^\\s*\\{\\s*\"")

private fun closeOpenFence(text: String): String =
    if (fenceLine.findAll(text).count() % 2 == 1) "$text\n```" else text

private fun String.withStreamingPlaceholder(placeholder: String): String =
    if (placeholder.isBlank()) this else trimEnd() + "\n\n*$placeholder*"

/**
 * Index of a trailing, still-unbalanced `{"…` object, or -1. Masking starts with the blob's very
 * first characters: showing raw payload and yanking it back later is itself a visible jump.
 *
 * The scan MUST be string-aware so its verdict stays monotone. An earlier naive brace count
 * treated braces inside JSON string values as structure; while a payload full of code streamed
 * in, the depth repeatedly crossed zero and the mask flipped on and off at snapshot cadence —
 * measured on a screen recording as the whole answer's rendered height oscillating thousands of
 * pixels at ~7Hz. With quotes and escapes tracked, "still open" holds continuously until the
 * real closing brace arrives, and "closed" holds forever after: one transition per blob.
 */
private fun findTrailingUnbalancedJson(text: String): Int {
    val start = streamedJsonLineStart.findAll(text).lastOrNull()?.range?.first ?: return -1
    var depth = 0
    var inString = false
    var escaped = false
    for (index in start until text.length) {
        val c = text[index]
        when {
            escaped -> escaped = false
            inString -> when (c) {
                '\\' -> escaped = true
                '"' -> inString = false
            }
            else -> when (c) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return -1
                }
            }
        }
    }
    return if (depth > 0) start else -1
}

private fun joinTurnParts(first: String, second: String): String = when {
    first.isBlank() -> second
    second.isBlank() -> first
    else -> first.trimEnd() + "\n\n" + second.trimStart()
}

private val markdownReferenceDefinition = Regex("(?m)^\\s*\\[[^]]+]:\\s*\\S+")
private val markdownListMarker = Regex("^\\s*(?:[-+*]|\\d+[.)])\\s+")

/**
 * Split an answer at completed blank-line boundaries while keeping fenced code as one block.
 * Streaming only mutates the final block; all earlier blocks retain both content and position, so
 * an unfinished heading/list/table at the tail cannot force the entire answer through a new
 * Markdown parse tree on every render tick.
 */
internal fun markdownRenderBlocks(text: String): List<String> {
    if (text.isBlank()) return emptyList()
    // Reference-style links/footnotes resolve document-wide; keep those answers in one parser so
    // a definition below a blank line still applies to prose above it.
    if (markdownReferenceDefinition.containsMatchIn(text)) return listOf(text)
    val blocks = mutableListOf<String>()
    val current = StringBuilder()
    var fence: String? = null
    val lines = text.split('\n')
    val nextNonBlank = arrayOfNulls<String>(lines.size)
    var following: String? = null
    for (index in lines.lastIndex downTo 0) {
        nextNonBlank[index] = following
        if (lines[index].isNotBlank()) following = lines[index]
    }
    var firstLine = ""
    lines.forEachIndexed { index, line ->
        current.append(line)
        if (index < lines.lastIndex) current.append('\n')
        val trimmed = line.trimStart()
        val marker = when {
            trimmed.startsWith("```") -> "```"
            trimmed.startsWith("~~~") -> "~~~"
            else -> null
        }
        if (marker != null) fence = if (fence == marker) null else if (fence == null) marker else fence
        if (line.isNotBlank()) {
            if (firstLine.isEmpty()) firstLine = line
            return@forEachIndexed
        }
        if (fence != null || firstLine.isEmpty()) return@forEachIndexed
        val nextLine = nextNonBlank[index].orEmpty()
        val compositeContinues = when {
            markdownListMarker.containsMatchIn(firstLine) ->
                markdownListMarker.containsMatchIn(nextLine) || nextLine.startsWith(" ") || nextLine.startsWith("\t")
            firstLine.trimStart().startsWith(">") -> nextLine.trimStart().startsWith(">")
            else -> false
        }
        if (!compositeContinues) {
            blocks += current.toString().trimEnd()
            current.clear()
            firstLine = ""
        }
    }
    if (current.isNotBlank()) blocks += current.toString().trimEnd()
    return blocks.flatMap(::boundedPlainTextBlocks)
}

internal const val MAX_PLAIN_TEXT_BLOCK_CHARS = 4096
private val plainTextCompositeStart = Regex("(?m)^(?: {4}|\\t|\\s*\\d+[.)]\\s+)")

/** Native line breaking can also be quadratic on a huge literal paragraph (HG-215).
 * Keep Markdown composites intact; only split standalone literal text, retaining every character.
 */
private fun boundedPlainTextBlocks(text: String): List<String> {
    if (text.length <= MAX_PLAIN_TEXT_BLOCK_CHARS ||
        text.any { it in "*_`~[]<>#|\\$-+&" } ||
        plainTextCompositeStart.containsMatchIn(text)
    ) return listOf(text)
    val chunks = mutableListOf<String>()
    var start = 0
    while (start < text.length) {
        var end = (start + MAX_PLAIN_TEXT_BLOCK_CHARS).coerceAtMost(text.length)
        if (end < text.length && text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end--
        chunks += text.substring(start, end)
        start = end
    }
    // A cut must not turn a mid-paragraph number/indent into a new Markdown list/code block.
    return if (chunks.any { plainTextCompositeStart.containsMatchIn(it) }) listOf(text) else chunks
}

data class ApprovalRequest(
    val command: String,
    val description: String,
    val patternKeys: List<String>,
    val allowPermanent: Boolean,
    val smartDenied: Boolean = false,
    /**
     * The server→client request this card answers (newer Hermes), or null when it came from an
     * `approval.request` event. Set, the answer goes to exactly this request; unset, it is the
     * older `approval.respond`, which resolves whatever approval is oldest. See ServerRequests.
     */
    val serverRequestId: String? = null,
)
/**
 * One structured question from the agent. Mirrors the upstream clarify tool's wire shape:
 * up to 4 predefined [choices] (choice 0 already carries the upstream "(Recommended)" label),
 * an always-available free-text "Other" path, and optional [multiSelect] (checkbox semantics —
 * the answer is submitted as a comma-separated selection the gateway parser accepts).
 */
data class ClarifyQuestion(
    val qid: String,
    val question: String,
    val choices: List<String> = emptyList(),
    val multiSelect: Boolean = false,
)

/**
 * A pending clarify.request. Single-question requests are normalized to a one-element
 * [questions] list (qid = ""), so the UI has exactly one shape to render. [lockedAnswers]
 * carries answers already accepted server-side (reconnect replay) keyed by qid.
 */
data class ClarifyRequest(
    val requestId: String,
    val questions: List<ClarifyQuestion>,
    val lockedAnswers: Map<String, String> = emptyMap(),
    /**
     * Raised by a server→client `clarify` request (newer Hermes), whose id is [requestId]. It is
     * answered with `clarify.lock` / a response frame instead of `clarify.respond`, which that
     * Hermes no longer has. See ServerRequests.
     */
    val serverRequest: Boolean = false,
) {
    val isBatch: Boolean get() = questions.size > 1

    /** First question not yet locked, or null when everything is answered. */
    val currentQuestion: ClarifyQuestion?
        get() = questions.firstOrNull { it.qid !in lockedAnswers }
}

/** Parse a clarify.request payload: batch `questions[]` wins over single question/choices. */
/**
 * User-visible notice for HR-CLARIFY-001: the answer landed on an expired clarify request.
 * Registered in docs/ERROR_HANDLING.md; the agent has already moved on without the answer,
 * so the honest copy tells the user to restate it in chat rather than implying delivery.
 */
fun clarifyExpiredNotice(language: com.hermes.client.ui.localization.AppLanguage): String =
    com.hermes.client.ui.localization.localized(
        language,
        "这个提问已失效，agent 没有收到这次回答（HR-CLARIFY-001）。它可能已超时或被继续运行，请直接在输入框把你的选择告诉它。",
        "This question expired before the answer arrived (HR-CLARIFY-001). The agent has moved on — tell it your choice directly in the composer.",
    )

/**
 * User-visible notice for HR-APPROVAL-001: the approve/deny landed on a request Hermes had already
 * timed out and decided for itself. `approval.respond` returns nothing, so this is inferred from
 * the run being over before the answer was sent; the copy therefore does not claim delivery.
 * Registered in docs/ERROR_HANDLING.md.
 */
fun approvalExpiredNotice(language: com.hermes.client.ui.localization.AppLanguage): String =
    com.hermes.client.ui.localization.localized(
        language,
        "这次审批没有送达，Hermes 已按超时自行处置了这条命令（HR-APPROVAL-001）。如果还需要执行，请在输入框重新说一次。",
        "This approval didn't reach the agent — Hermes had already timed out and decided on its own (HR-APPROVAL-001). If you still want it run, say so in the composer.",
    )

/**
 * User-visible notice for HR-APPROVAL-003: Hermes itself said the approval request was no longer open
 * (`request.answer` → `expired`). Registered in docs/ERROR_HANDLING.md.
 */
fun approvalNoLongerOpenNotice(language: com.hermes.client.ui.localization.AppLanguage): String =
    com.hermes.client.ui.localization.localized(
        language,
        "这次审批没有送达：这条审批已不再等待回答（可能已超时、运行已停止，或已在其他设备上处理）（HR-APPROVAL-003）。如仍需要，请在输入框重新说明。",
        "This approval didn't reach the agent: the request was no longer waiting — it may have timed out, the run stopped, or it was answered on another device (HR-APPROVAL-003). If you still want it, say so in the composer.",
    )

/**
 * User-visible notice for HR-APPROVAL-002: this conversation is waiting on an approval, but the
 * request itself did not survive the app restart. Unlike a clarify request, an approval carries no
 * id and `approval.respond` returns nothing, so a card rebuilt from a local snapshot could address
 * a command the user never saw. Saying so is the honest option; see SessionPhaseStore's KDoc.
 * Registered in docs/ERROR_HANDLING.md.
 */
fun approvalLostNotice(language: com.hermes.client.ui.localization.AppLanguage): String =
    com.hermes.client.ui.localization.localized(
        language,
        "这条会话在等你确认，但那次审批请求没能在 App 重启后保留下来（HR-APPROVAL-002），这里无法再批准它。请在输入框直接告诉它你的决定。",
        "This conversation is waiting for your approval, but the request itself didn't survive the app restart (HR-APPROVAL-002), so it can't be approved from here. Tell the agent your decision in the composer.",
    )

fun parseClarifyRequest(payload: kotlinx.serialization.json.JsonObject): ClarifyRequest {
    fun prim(e: kotlinx.serialization.json.JsonElement?): String? =
        (e as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.ifBlank { null }
    fun choicesOf(obj: kotlinx.serialization.json.JsonObject): List<String> =
        (obj["choices"] as? kotlinx.serialization.json.JsonArray)
            ?.mapNotNull { prim(it) }
            .orEmpty()
    // Field-name defensiveness: the TUI gateway sends request_id, but Hermes surfaces have
    // shipped clarify_id / requestId variants historically. An empty id makes clarify.respond
    // unroutable server-side, so log loudly when none resolves.
    val requestId = prim(payload["request_id"])
        ?: prim(payload["clarify_id"])
        ?: prim(payload["requestId"])
        ?: ""
    if (requestId.isEmpty()) {
        com.hermes.client.data.diagnostics.DebugLog.log(
            "clarify",
            "request WITHOUT id — keys=${payload.keys}",
        )
    }
    val batch = (payload["questions"] as? kotlinx.serialization.json.JsonArray)
        ?.mapNotNull { element ->
            val obj = element as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
            val question = prim(obj["question"]) ?: return@mapNotNull null
            ClarifyQuestion(
                qid = prim(obj["qid"]) ?: "",
                question = question,
                choices = choicesOf(obj),
                multiSelect = (obj["multi_select"] as? kotlinx.serialization.json.JsonPrimitive)
                    ?.contentOrNull?.toBooleanStrictOrNull() ?: false,
            )
        }
        .orEmpty()
    val questions = batch.ifEmpty {
        listOf(
            ClarifyQuestion(
                qid = "",
                question = prim(payload["question"]) ?: "",
                choices = choicesOf(payload),
                multiSelect = (payload["multi_select"] as? kotlinx.serialization.json.JsonPrimitive)
                    ?.contentOrNull?.toBooleanStrictOrNull() ?: false,
            ),
        )
    }
    val locked = (payload["answers"] as? kotlinx.serialization.json.JsonObject)
        ?.mapNotNull { (k, v) -> prim(v)?.let { k to it } }
        ?.toMap()
        .orEmpty()
    return ClarifyRequest(
        requestId = requestId,
        questions = questions,
        lockedAnswers = locked,
        serverRequest = com.hermes.client.data.network.ServerRequests.idOf(payload) != null,
    )
}

/** The current approval is settled (answered or withdrawn): the next queued one, if any, takes its place. */
fun ChatUiState.withApprovalAnswered(): ChatUiState =
    copy(pendingApproval = queuedApprovals.firstOrNull(), queuedApprovals = queuedApprovals.drop(1))

/**
 * An approval arrived. A server-request approval with an id already shown or queued is updated in
 * place (a resume re-delivers every open one); a new one queues behind the card on screen. Anything
 * else — an old-protocol event — replaces the card, as it always has.
 */
fun ChatUiState.withApprovalRequest(request: ApprovalRequest): ChatUiState {
    val id = request.serverRequestId
    val current = pendingApproval
    if (id == null || current?.serverRequestId == null) return copy(pendingApproval = request)
    return when {
        current.serverRequestId == id -> copy(pendingApproval = request)
        queuedApprovals.any { it.serverRequestId == id } ->
            copy(queuedApprovals = queuedApprovals.map { if (it.serverRequestId == id) request else it })
        else -> copy(queuedApprovals = queuedApprovals + request)
    }
}

/**
 * A `session.resume` on a server-request connection listed [openIds] as everything still open. A
 * server-request card not among them is stale — timed out while no socket was attached, restored from
 * disk, or answered on another surface, which sends no `request.cancel` — and goes. Old-protocol
 * cards have no id and are untouched.
 */
fun ChatUiState.withOnlyOpenServerRequests(openIds: Set<String>): ChatUiState {
    fun ApprovalRequest.open() = serverRequestId == null || serverRequestId in openIds
    val approvals = listOfNotNull(pendingApproval) + queuedApprovals
    val kept = approvals.filter { it.open() }
    return copy(
        pendingApproval = kept.firstOrNull(),
        queuedApprovals = kept.drop(1),
        pendingClarify = pendingClarify?.takeUnless { it.serverRequest && it.requestId !in openIds },
    )
}

/**
 * `request.cancel {id, method, reason}`: Hermes withdrew a server→client request — it timed out,
 * the run was interrupted, the session closed, or another surface answered it first. Only the card
 * raised by that exact request is torn down; an old-protocol card has no request id to match and is
 * never touched by it.
 */
fun ChatUiState.withServerRequestCancelled(requestId: String?): ChatUiState {
    if (requestId.isNullOrBlank()) return this
    val withoutQueued = copy(queuedApprovals = queuedApprovals.filterNot { it.serverRequestId == requestId })
    val approvalGone = if (pendingApproval?.serverRequestId == requestId) withoutQueued.withApprovalAnswered() else withoutQueued
    return approvalGone.copy(
        pendingClarify = pendingClarify?.takeUnless { it.serverRequest && it.requestId == requestId },
    )
}

enum class ReplySync { CHECKING, INCOMPLETE }

data class ChatUiState(
    val messages: List<ChatMessage> = emptyList(),
    val backgroundProcesses: List<com.hermes.client.data.repository.BackgroundProcess> = emptyList(),
    val subagents: List<SubagentStatus> = emptyList(),
    val pendingApproval: ApprovalRequest? = null,
    /**
     * Server-request approvals waiting behind [pendingApproval], oldest first. Newer Hermes can have
     * several open at once in one session, each with its own id; the one slot used to show only the
     * newest and leave the older ones to time out unanswered. Old-protocol approvals are never
     * queued: they carry no id, and `approval.respond` always resolves the oldest anyway.
     */
    val queuedApprovals: List<ApprovalRequest> = emptyList(),
    val pendingClarify: ClarifyRequest? = null,
    val isGenerating: Boolean = false,
    /**
     * When the active run started, mirrored from the runtime by `normalized()` the same way
     * [isGenerating] is. The transcript needs it to say how long a wait has lasted: before the first
     * token there is no assistant message to read a timestamp off, and HG-56 was four and a half
     * minutes of exactly that — a stop button and nothing else, which the user read as "it never
     * sent". Null whenever the run is not active.
     */
    val runStartedAt: Long? = null,
    val pendingAttachments: List<PendingAttachment> = emptyList(),
    // Loading history is not the same thing as a confirmed empty conversation. Keeping these
    // separate prevents the chat from flashing the new-chat empty state before REST returns.
    val historyLoading: Boolean = false,
    val historyLoaded: Boolean = false,
    // Observation only. Never used to enable stop, queue a prompt or publish notifications.
    val remoteRunning: Boolean = false,
    val historyError: String? = null,
    val replySync: ReplySync? = null,
) {
    companion object {
        // historyLoading = true: the pre-open frame of a freshly composed chat screen must show
        // the loading skeleton, never the "send a message to start" placeholder — a session with
        // history rendered that placeholder for one visible frame during the enter animation.
        fun empty() = ChatUiState(historyLoading = true)
    }
}

fun ChatUiState.withUserMessage(
    text: String,
    images: List<com.hermes.client.domain.ChatImage> = emptyList(),
    files: List<com.hermes.client.domain.ChatFile> = emptyList(),
    messageId: String = "u-${messages.size}",
): ChatUiState {
    val message = ChatMessage(
        id = messageId,
        role = Role.USER,
        text = text,
        // Optimistic insert: the bubble is "sending" until prompt.submit is acknowledged.
        delivery = com.hermes.client.domain.DeliveryState.SENDING,
        timestamp = System.currentTimeMillis(),
        images = images,
        files = files,
    )
    val position = messages.indexOfFirst { it.role == Role.USER && it.id == messageId }
    val updated = if (position < 0) messages + message else buildList {
        messages.forEachIndexed { index, current ->
            if (index == position) add(message.copy(timestamp = current.timestamp))
            else if (current.role != Role.USER || current.id != messageId) add(current)
        }
    }
    return copy(messages = updated, isGenerating = true)
}

/** A disk record may arrive after the live runtime has already published this turn. */
internal fun ChatUiState.withRestoredUserMessage(
    text: String,
    messageId: String,
    delivery: com.hermes.client.domain.DeliveryState,
): ChatUiState {
    if (messages.any { it.id == messageId }) return this
    return withUserMessage(text, messageId = messageId)
        .withDelivery(messageId, delivery)
        .copy(isGenerating = isGenerating)
}

/** Sets the delivery state of one user turn; other messages are untouched. */
fun ChatUiState.withDelivery(messageId: String, delivery: com.hermes.client.domain.DeliveryState): ChatUiState =
    copy(messages = messages.map { if (it.id == messageId) it.copy(delivery = delivery) else it })

/** Drops one user turn (a failed send being retried as a fresh message). */
fun ChatUiState.withoutMessage(messageId: String): ChatUiState =
    copy(messages = messages.filterNot { it.id == messageId })


/** Pure reducer: folds one server event into the chat state. */
fun ChatUiState.reduce(event: ServerEvent): ChatUiState {
    val state = this
    fun ChatUiState.ensureStreamingAssistant(): ChatUiState {
        val streamingIndex = messages.indexOfLast { it.role == Role.ASSISTANT && it.isStreaming }
        val lastUserIndex = messages.indexOfLast { it.role == Role.USER }
        if (streamingIndex > lastUserIndex) return this
        return copy(
            messages = messages + ChatMessage(
                id = "a-${messages.size}-${event.str("message_id") ?: "recovered"}",
                role = Role.ASSISTANT,
                text = "",
                timestamp = System.currentTimeMillis(),
                isStreaming = true,
            ),
            isGenerating = true,
        )
    }

    // Targets the last STREAMING assistant message.
    fun ChatUiState.mutateLastAssistant(block: (ChatMessage) -> ChatMessage): ChatUiState {
        val idx = messages.indexOfLast { it.role == Role.ASSISTANT && it.isStreaming }
        if (idx < 0) return this
        val updated = messages.toMutableList()
        updated[idx] = block(updated[idx])
        return copy(messages = updated)
    }

    // Targets the last assistant message regardless of streaming state.
    fun ChatUiState.mutateLastAssistantAny(block: (ChatMessage) -> ChatMessage): ChatUiState {
        val idx = messages.indexOfLast { it.role == Role.ASSISTANT }
        if (idx < 0) return this
        val updated = messages.toMutableList()
        updated[idx] = block(updated[idx])
        return copy(messages = updated)
    }

    return when (event.type) {
        // A reconnect can replay start after a recovered delta, so do not append a duplicate.
        "message.start" -> state.ensureStreamingAssistant()
        // Gateway streams text under payload.text (not "delta"/"content").
        // If start was lost during a reconnect, recover a streaming assistant instead of silently
        // discarding every delta until the user reopens the conversation.
        "message.delta" -> state.ensureStreamingAssistant()
            .mutateLastAssistant { it.copy(text = it.text + (event.str("text") ?: "")) }
            // The agent talking again means the pending clarify expired (upstream self-answers
            // after ~5min) — drop the stale card instead of letting the user answer a dead request.
            .copy(pendingClarify = null)
        // Real reasoning arrives as reasoning.delta/reasoning.available (payload.text).
        // thinking.delta is only a transient spinner status, so it's ignored (else branch).
        "reasoning.delta", "reasoning.available" ->
            state.ensureStreamingAssistant()
                .mutateLastAssistant { it.copy(thinking = it.thinking + (event.str("text") ?: "")) }
        // Complete normally contains the authoritative final text. Upsert a recovered assistant
        // when start/delta were missed so the most valuable terminal event is never thrown away.
        "message.complete" -> {
            val complete = event.str("text") ?: event.str("rendered")
            val prepared = if (state.messages.any { it.role == Role.ASSISTANT && it.isStreaming } || !complete.isNullOrBlank()) {
                state.ensureStreamingAssistant()
            } else state
            prepared.mutateLastAssistant {
                it.copy(text = complete ?: it.text, isStreaming = false).organizedForDisplay()
            }.copy(isGenerating = false)
        }
        "tool.start" -> state.ensureStreamingAssistant().mutateLastAssistant {
            it.copy(tools = it.tools + ToolCall(
                id = event.str("tool_id") ?: "t-${it.tools.size}",
                name = event.str("name") ?: "tool",
                status = ToolStatus.RUNNING,
            ))
        }
        "tool.complete" -> state.mutateLastAssistantAny { msg ->
            val tid = event.str("tool_id")
            // Parse semantic metadata (command/exit/duration) from the RAW payload; display
            // normalization below unwraps the JSON to readable text and would discard it.
            val raw = event.str("result")
            val meta = raw?.let(::parseToolPayloadMeta)
            msg.copy(tools = msg.tools.map {
                if (it.id == tid) it.copy(
                    status = ToolStatus.DONE,
                    output = raw?.let(::normalizeDisplayPayload) ?: "",
                    command = meta?.command,
                    exitCode = meta?.exitCode,
                    durationMs = meta?.durationMs,
                    todos = meta?.todos.orEmpty(),
                ) else it
            })
        }
        "approval.request" -> state.withApprovalRequest(
            ApprovalRequest(
                command = event.str("command") ?: "",
                description = event.str("description") ?: "",
                patternKeys = event.strList("pattern_keys")
                    .ifEmpty { event.str("pattern_key")?.let { listOf(it) } ?: emptyList() },
                allowPermanent = event.bool("allow_permanent") ?: false,
                smartDenied = event.bool("smart_denied") ?: false,
                serverRequestId = com.hermes.client.data.network.ServerRequests.idOf(event.payload),
            ),
        )
        "clarify.request" -> state.copy(
            pendingClarify = parseClarifyRequest(event.payload),
        )
        com.hermes.client.data.network.ServerRequests.CANCEL_EVENT ->
            state.withServerRequestCancelled(event.str("id"))
        com.hermes.client.data.network.ServerRequests.OPEN_SNAPSHOT_EVENT ->
            state.withOnlyOpenServerRequests(event.strList("ids").toSet())
        "error" -> state.copy(
            messages = state.messages + ChatMessage(
                id = "e-${state.messages.size}", role = Role.SYSTEM,
                text = event.str("message") ?: "error", isError = true,
            ),
            isGenerating = false,
        )
        else -> if (event.type in SUBAGENT_STATUS_EVENTS) {
            state.copy(subagents = foldSubagentEvent(state.subagents, event, System.currentTimeMillis()))
        } else state
    }
}

/**
 * Pure helper: marks the current generation as interrupted.
 * - Finds the last assistant message with isStreaming==true; if present, sets
 *   isStreaming=false and interrupted=true on it.
 * - Always sets isGenerating=false, whether or not a streaming message was found.
 */
fun ChatUiState.markInterrupted(): ChatUiState {
    val idx = messages.indexOfLast { it.role == Role.ASSISTANT && it.isStreaming }
    val newMessages = if (idx >= 0) {
        messages.toMutableList().also { list ->
            list[idx] = list[idx].copy(isStreaming = false, interrupted = true)
        }.toList()
    } else {
        messages
    }
    return copy(messages = newMessages, isGenerating = false)
}

fun ChatUiState.withAttachment(a: PendingAttachment): ChatUiState =
    copy(pendingAttachments = pendingAttachments.plusCapped(a))

fun ChatUiState.withoutAttachment(id: String): ChatUiState =
    copy(pendingAttachments = pendingAttachments.filterNot { it.id == id })

/**
 * Swap one pending attachment's content while keeping its id and its **position** in the strip.
 *
 * Position matters: attachments upload in list order, so removing and re-adding would silently
 * reorder what the user is about to send. A no-op when the id is gone, which is what happens if the
 * chip was removed while the editor was open.
 */
fun ChatUiState.withReplacedAttachment(
    id: String,
    bytes: ByteArray,
    mimeType: String,
    name: String,
): ChatUiState = copy(
    pendingAttachments = pendingAttachments.map {
        // The revision bump is load-bearing, not bookkeeping: without it the new state compares
        // equal to the old one and MutableStateFlow throws the assignment away.
        if (it.id == id) PendingAttachment(id, bytes, mimeType, name, revision = it.revision + 1) else it
    },
)
