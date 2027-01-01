package com.hermes.client.domain

import com.hermes.client.data.network.LaneDto
import com.hermes.client.data.network.MessageDto
import com.hermes.client.data.network.ProjectFolderDto
import com.hermes.client.data.network.ProjectNodeDto
import com.hermes.client.data.network.ProjectRowDto
import com.hermes.client.data.network.ProjectTreeDto
import com.hermes.client.data.network.RepoDto
import com.hermes.client.data.network.SessionDto
import com.hermes.client.ui.chat.normalizeDisplayPayload
import com.hermes.client.ui.chat.parseToolPayloadMeta
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.URI

fun SessionDto.toDomain() = Session(
    id = sessionId,
    title = title?.ifBlank { "Untitled" } ?: "Untitled",
    model = model,
    provider = provider,
    messageCount = messageCount,
    // Normalize the default profile to a stable "default" label: the gateway may report it as
    // null or blank with is_default_profile=true, but grouping/pin-tokens/switching need one key.
    profile = profile?.ifBlank { null } ?: if (isDefaultProfile) "default" else null,
    workspace = cwd?.trimEnd('/')?.substringAfterLast('/')?.ifBlank { null } ?: "No workspace",
    archived = archived,
    source = source,
    lastActive = com.hermes.client.ui.util.secondsToEpochMs(lastActive),
    cwd = cwd?.ifBlank { null },
    gitBranch = gitBranch?.ifBlank { null },
    gitRepoRoot = gitRepoRoot?.ifBlank { null },
    displayName = displayName?.ifBlank { null },
    chatType = chatType?.ifBlank { null },
    runtimeRevision = runtimeRevision,
    pinned = pinned,
    lineageRootId = lineageRootId,
)

private val IMAGE_DIRECTIVE = Regex(
    "(?m)^\\s*@image:(?:\\\"([^\\\"]+)\\\"|'([^']+)'|`([^`]+)`|(.+?))\\s*$",
)
private val ATTACHED_IMAGE_PLACEHOLDER = Regex(
    "(?m)^\\s*\\[User attached image:[^]]+]\\s*$",
    RegexOption.IGNORE_CASE,
)
private val HISTORY_ATTACHED_IMAGE = Regex(
    "(?m)^\\s*\\[Image attached at:\\s*(/[^]\\r\\n]+\\.(?:png|jpe?g|gif|webp))]\\s*$",
    RegexOption.IGNORE_CASE,
)
private val FILE_DIRECTIVE = Regex(
    "(?m)^\\s*@file:(?:\\\"([^\\\"]+)\\\"|'([^']+)'|`([^`]+)`|(.+?))\\s*$",
)
private val ATTACHED_FILE_PLACEHOLDER = Regex(
    "(?m)^\\s*\\[User attached (?:file|PDF):[^]]+]\\s*$",
    RegexOption.IGNORE_CASE,
)

internal val MEDIA_DELIVERY_EXTENSIONS = listOf(
    // Keep this aligned with Hermes gateway.platforms.base.MEDIA_DELIVERY_EXTS. Android previews
    // the four formats supported by ChatImage; every other format remains downloadable.
    "png", "jpg", "jpeg", "gif", "webp", "bmp", "tiff", "svg",
    "mp4", "mov", "avi", "mkv", "webm", "3gp",
    "mp3", "m2a", "wav", "ogg", "opus", "m4a", "flac",
    "pdf", "docx", "doc", "odt", "rtf", "txt", "md", "epub",
    "xlsx", "xls", "ods", "csv", "tsv", "json", "xml", "yaml", "yml",
    "kmz", "kml", "geojson", "gpx",
    "pptx", "ppt", "odp", "key",
    "zip", "tar", "gz", "tgz", "bz2", "xz", "7z", "rar", "apk", "ipa",
    "html", "htm",
)
private val MEDIA_DELIVERY_EXTENSION_PATTERN = MEDIA_DELIVERY_EXTENSIONS
    .sortedByDescending(String::length)
    .joinToString("|") { Regex.escape(it) }
private val MEDIA_TAG = Regex(
    """[`\"'*_]{0,3}MEDIA:\s*(?:`((?:file://)?/[^`\r\n]+?\.(?:$MEDIA_DELIVERY_EXTENSION_PATTERN))`|\"((?:file://)?/[^\"\r\n]+?\.(?:$MEDIA_DELIVERY_EXTENSION_PATTERN))\"|'((?:file://)?/[^'\r\n]+?\.(?:$MEDIA_DELIVERY_EXTENSION_PATTERN))'|((?:file://)?/\S+?(?:[^\S\r\n]+\S+?)*?\.(?:$MEDIA_DELIVERY_EXTENSION_PATTERN)))(?=[\s`\"'*_,;:)\]}\[（）〈〉《》：，。；！？、“”‘’【】]|MEDIA:|\.(?:\s|$)|$)[`\"'*_]{0,3}\.?""",
    RegexOption.IGNORE_CASE,
)
private val MEDIA_GLOBAL_DIRECTIVE = Regex("\\[\\[(?:as_document|audio_as_voice)]]", RegexOption.IGNORE_CASE)
private val FILE_SIZE_AT_START = Regex(
    "^\\s*[（(]\\s*([0-9]+(?:\\.[0-9]+)?)\\s*(B|KB|MB|GB|KIB|MIB|GIB)\\s*[）)]",
    RegexOption.IGNORE_CASE,
)
/**
 * A link destination naming a file on the Mac, as opposed to somewhere on the web. Told apart by
 * the destination alone now that the AST supplies it — each rule used to carry its own copy of the
 * bracket syntax, and the copies disagreed about escaping and about whether an image counted.
 */
private val LOCAL_MEDIA_PATH = Regex(
    "^<?(?:file://)?/.*\\.(?:$MEDIA_DELIVERY_EXTENSION_PATTERN)>?$",
    RegexOption.IGNORE_CASE,
)

private val LOCAL_IMAGE_PATH = Regex(
    "^<?(?:file://)?/.*\\.(?:png|jpe?g|gif|webp)>?$",
    RegexOption.IGNORE_CASE,
)

private fun String.matchesLocalMediaPath(): Boolean = LOCAL_MEDIA_PATH.matches(trim())

/** Either kind of local target: the prose collapses to the label for both. */
private fun String.looksLocal(): Boolean =
    LOCAL_MEDIA_PATH.matches(trim()) || LOCAL_IMAGE_PATH.matches(trim())
private val LABELED_IMAGE_PATH = Regex(
    "^\\s*(?:图片(?:的)?保存(?:路径|位置)|图片路径|图片(?:已)?保存(?:到|至|在)|生成(?:的)?图片(?:保存)?(?:路径|位置)|image\\s+(?:saved|written|stored)(?:\\s+(?:to|at))?|generated\\s+image\\s+(?:path|location)|已生成|generated)\\s*[：:]?\\s*(.*)$",
    RegexOption.IGNORE_CASE,
)
private val LABELED_FILE_PATH = Regex(
    "^\\s*(?:文件(?:的)?保存(?:路径|位置)|文件路径|文件(?:已)?保存(?:到|至|在)|生成(?:的)?文件(?:保存)?(?:路径|位置)|输出(?:文件)?(?:路径|位置)|file\\s+(?:saved|written|stored)(?:\\s+(?:to|at))?|generated\\s+file(?:\\s+(?:path|location))?|output\\s+file(?:\\s+(?:path|location))?|已生成|generated)\\s*[：:]?\\s*(.*)$",
    RegexOption.IGNORE_CASE,
)
private val IMAGE_PATH_EXTENSION = Regex(
    "\\.(?:png|jpe?g|gif|webp)(?=$|[\\s`\"'<>，。；;）)\\]])",
    RegexOption.IGNORE_CASE,
)
private val FILE_PATH_EXTENSION = Regex(
    "\\.([A-Za-z][A-Za-z0-9]{0,11})(?=$|[\\s`\"'<>，。；;）)\\]])",
    RegexOption.IGNORE_CASE,
)
private val FILE_SIZE_SUFFIX = Regex(
    "[（(]\\s*([0-9]+(?:\\.[0-9]+)?)\\s*(B|KB|MB|GB|KIB|MIB|GIB)\\s*[）)]",
    RegexOption.IGNORE_CASE,
)
private val NEXT_FIELD_LABEL = Regex("^[^/\\\\]{1,40}[：:].*$")

internal data class ParsedMessageContent(
    val text: String,
    val images: List<ChatImage>,
    val files: List<ChatFile>,
)

private data class LabeledImageExtraction(
    val text: String,
    val paths: List<String>,
)

private data class LabeledFileReference(
    val path: String,
    val sizeBytes: Long?,
)

private data class LabeledFileExtraction(
    val text: String,
    val references: List<LabeledFileReference>,
)

private data class ExplicitMediaExtraction(
    val text: String,
    val paths: List<String>,
)

/** Hermes persists attachments as `@image:/absolute/path`; keep the path out of visible chat. */
internal fun parseMessageContent(raw: String, userHistory: Boolean = false): ParsedMessageContent {
    val historyImage = if (userHistory) extractHistoryAttachedImages(raw) else LabeledImageExtraction(raw, emptyList())
    val explicitMedia = extractExplicitMediaReferences(historyImage.text)
    val labeled = extractLabeledImagePaths(explicitMedia.text)
    val labeledFiles = extractLabeledFilePaths(labeled.text)
    val pathImages = IMAGE_DIRECTIVE.findAll(labeledFiles.text).mapNotNull { match ->
        match.groupValues.drop(1).firstOrNull { it.isNotBlank() }
            ?.let(::normalizeLocalImagePath)
            ?.let(::remoteImage)
    }.toList()
    val labeledImages = labeled.paths.map(::remoteImage)
    val explicitImages = explicitMedia.paths.mapNotNull { path ->
        path.takeIf { imageMimeTypeForPath(it) != null }?.let(::remoteImage)
    }
    // Directives and placeholders are stripped first so every question below is asked of the text
    // the reader will actually see, and asked once — the answers decide both what becomes a card
    // and what survives in the prose, and those two must never disagree.
    val withoutDirectives = labeledFiles.text
        .replace(IMAGE_DIRECTIVE, "")
        .replace(ATTACHED_IMAGE_PLACEHOLDER, "")
        .replace(FILE_DIRECTIVE, "")
        .replace(ATTACHED_FILE_PLACEHOLDER, "")
    // One parse, and every Markdown rule below reads off it. These used to be four regex passes
    // over the whole message, which is why an assistant explaining Markdown had its own fenced
    // example rewritten underneath it and the message grew a phantom image card and a phantom
    // downloadable file: a regex cannot see that it is standing inside a code fence.
    val spans = markdownAttachmentSpans(withoutDirectives)
    val actionable = spans.filter { it.context != MarkdownSpanContext.CODE }
    val localMarkdownImages = actionable
        .filter { it.isImage && LOCAL_IMAGE_PATH.matches(it.destination.trim()) }
        .mapNotNull { normalizeLocalImagePath(it.destination)?.takeIf(::looksLikeMacAbsolutePath)?.let(::remoteImage) }
    val webImages = actionable
        .filter { it.isImage && it.context == MarkdownSpanContext.STANDALONE && it.destination.startsWith("https://") }
        .mapIndexed { index, span -> ChatImage(id = "web-${span.destination.hashCode()}-$index", sourceUrl = span.destination) }
    val historyImages = historyImage.paths.map(::remoteImage)
    val images = (historyImages + explicitImages + pathImages + labeledImages + localMarkdownImages + webImages)
        .distinctBy { it.remotePath ?: it.sourceUrl ?: it.id }
    val directiveFiles = FILE_DIRECTIVE.findAll(labeledFiles.text).mapIndexed { index, match ->
        val path = match.groupValues.drop(1).firstOrNull { it.isNotBlank() }.orEmpty()
        val name = path.substringAfterLast('/').substringAfterLast('\\').ifBlank { "attachment" }
        ChatFile(
            id = "file-${path.hashCode()}-$index",
            name = name,
            mimeType = mimeTypeForName(name),
            remotePath = path,
        )
    }.toList()
    val naturalFiles = labeledFiles.references.map { reference ->
        val name = reference.path.substringAfterLast('/').substringAfterLast('\\').ifBlank { "attachment" }
        ChatFile(
            id = "file-${reference.path.hashCode()}",
            name = name,
            mimeType = mimeTypeForName(name),
            sizeBytes = reference.sizeBytes,
            remotePath = reference.path,
        )
    }
    val explicitFiles = explicitMedia.paths
        .filter { imageMimeTypeForPath(it) == null }
        .map(::remoteFile)
    val localMarkdownFiles = actionable
        .filter { !it.isImage && it.destination.matchesLocalMediaPath() }
        .mapNotNull { normalizeExplicitMediaPath(it.destination).takeIf(::looksLikeMacAbsolutePath)?.let(::remoteFile) }
    val files = (explicitFiles + directiveFiles + naturalFiles + localMarkdownFiles)
        .distinctBy { it.remotePath ?: it.localPath ?: it.id }
    val visible = withoutDirectives
        .rewriteSpans(spans) { span ->
            when {
                // Inside a fence the author is showing markup, not using it. Untouched — including
                // the destination, which four separate regexes each used to help themselves to.
                span.context == MarkdownSpanContext.CODE -> null
                // A local path cannot resolve in this transcript, so the reader gets the label
                // whether or not the target became a card. Only the card is withheld — that is the
                // part that promised a downloadable file (HG-23).
                span.destination.looksLocal() -> span.label.takeIf(String::isNotBlank).orEmpty()
                // Not an image, and not a local file: an ordinary link, which stays a link.
                !span.isImage -> null
                // Only https is fetchable, by design, so that an assistant-supplied URL can never
                // be talked into a cleartext or private-address request. Anything else would reach
                // the renderer as an image guaranteed to fail and draw an empty box; the label is
                // what a reader can actually use.
                !span.destination.startsWith("https://") -> span.label.takeIf(String::isNotBlank).orEmpty()
                // Hoisted to the image grid, so its markup has already left the prose.
                span.context == MarkdownSpanContext.STANDALONE -> span.label.takeIf(String::isNotBlank).orEmpty()
                // Inline: stays exactly where the author put it, rendered in place (HG-25).
                else -> null
            }
        }
        .lines()
        .dropWhile { it.isBlank() }
        .dropLastWhile { it.isBlank() }
        .joinToString("\n")
    return ParsedMessageContent(visible, images, files)
}

/**
 * Parse Hermes' canonical outbound attachment grammar: `MEDIA:/absolute/path.ext`.
 *
 * This deliberately runs before natural-language compatibility rules. One protocol parser therefore
 * covers images, documents, archives, audio/video and multiple attachments without depending on the
 * model's surrounding Chinese/English wording. Like Hermes itself, fenced examples and blockquotes
 * are protected so documentation containing a sample MEDIA tag does not create a broken card.
 * Unknown extensions stay visible rather than being silently removed.
 */
private fun extractExplicitMediaReferences(raw: String): ExplicitMediaExtraction {
    if (!raw.contains("MEDIA:", ignoreCase = true)) {
        return ExplicitMediaExtraction(raw.replace(MEDIA_GLOBAL_DIRECTIVE, ""), emptyList())
    }

    val masked = maskProtectedMediaExamples(raw)
    val matches = MEDIA_TAG.findAll(masked).toList()
    if (matches.isEmpty()) {
        return ExplicitMediaExtraction(raw.replace(MEDIA_GLOBAL_DIRECTIVE, ""), emptyList())
    }

    val paths = mutableListOf<String>()
    val removalRanges = mutableListOf<IntRange>()
    matches.forEach { match ->
        val rawPath = match.groupValues.drop(1).firstOrNull { it.isNotBlank() } ?: return@forEach
        val path = normalizeExplicitMediaPath(rawPath)
        if (!path.startsWith('/') || path.substringAfterLast('/').isBlank()) return@forEach
        paths += path

        var endInclusive = match.range.last
        FILE_SIZE_AT_START.find(raw.substring(endInclusive + 1))?.let { suffix ->
            endInclusive += suffix.value.length
        }
        removalRanges += match.range.first..endInclusive
    }

    val cleaned = buildString(raw.length) {
        var cursor = 0
        removalRanges.sortedBy { it.first }.forEach { range ->
            if (range.first > cursor) append(raw, cursor, range.first)
            cursor = maxOf(cursor, range.last + 1)
        }
        if (cursor < raw.length) append(raw, cursor, raw.length)
    }
        .replace(MEDIA_GLOBAL_DIRECTIVE, "")
        .replace(Regex("\\n{3,}"), "\n\n")
        .trim()

    return ExplicitMediaExtraction(cleaned, paths.distinct())
}

/** Offset-preserving mask used only to locate real MEDIA tags in the original string. */
private fun maskProtectedMediaExamples(raw: String): String {
    val chars = raw.toCharArray()
    val protected = mutableListOf<IntRange>()
    Regex("```[^\\n]*\\n.*?```", setOf(RegexOption.DOT_MATCHES_ALL)).findAll(raw).forEach {
        protected += it.range
    }
    Regex("^\\s*>.*$", setOf(RegexOption.MULTILINE)).findAll(raw).forEach {
        protected += it.range
    }
    protected.forEach { range ->
        range.forEach { index -> if (chars[index] != '\n') chars[index] = ' ' }
    }
    return chars.concatToString()
}

/** Hermes can persist a user upload as this path marker instead of an @image directive. */
private fun extractHistoryAttachedImages(raw: String): LabeledImageExtraction {
    val matches = HISTORY_ATTACHED_IMAGE.findAll(maskProtectedMediaExamples(raw)).toList()
    if (matches.isEmpty()) return LabeledImageExtraction(raw, emptyList())
    val paths = matches.mapNotNull { match ->
        val path = match.groupValues[1]
        normalizeLocalImagePath(path)?.takeIf { it == path }?.let { match.range to it }
    }
    var visible = raw
    paths.asReversed().forEach { (range, _) -> visible = visible.removeRange(range) }
    return LabeledImageExtraction(visible, paths.map { it.second })
}

private fun normalizeExplicitMediaPath(raw: String): String {
    val reference = raw.trim().trim('<', '>')
    return runCatching { URI(reference.replace(" ", "%20")).path }
        .getOrNull()
        ?.takeIf { it.isNotBlank() }
        ?: reference.removePrefix("file://")
}

/**
 * Top-level directories that exist on macOS. Anything else at the root of an absolute path came
 * from somewhere other than the Mac's filesystem.
 *
 * `home` and `net` are the automounter's; `cores` holds crash dumps. All are listed because a
 * Hermes-delivered path may legitimately sit in any of them, and a false negative here costs a
 * real attachment its card.
 */
private val MAC_ABSOLUTE_PATH_ROOTS = setOf(
    "users", "tmp", "private", "var", "opt", "volumes", "applications",
    "system", "library", "etc", "usr", "bin", "sbin", "cores", "home", "net", "dev",
)

/**
 * True when [path] can be a path on the Mac, as opposed to a root-relative URL that merely starts
 * with a slash.
 *
 * Markdown link syntax cannot distinguish the two on its own, and the app used to treat every
 * `/…` target with a delivery extension as a Mac path. A page quoted into the transcript —
 * `[![Hermes Agent](/docs/img/logo.png)` out of a scraped documentation site — therefore became
 * an attachment card, and opening it asked the Connector for `/docs/img/logo.png`, which is
 * outside `FILES_ROOT` and refused with 403. The user saw "this file is not inside the directory
 * the Mac allows" for a file that was never on the Mac at all (HG-23).
 *
 * The first path segment is the one signal that separates the two reliably: a real delivery lands
 * under `/Users`, `/tmp`, `/private/var/folders`, `/Volumes` or a sibling, while a website's own
 * paths (`/docs`, `/assets`, `/blog`, `/img`) never do.
 *
 * This deliberately does NOT apply to `MEDIA:`, `@file:`/`@image:` or the "文件已保存到 …" labels.
 * Those grammars are explicit delivery instructions, not prose that happens to contain a link, so
 * a path arriving through them is taken at its word — the Connector remains the authority on
 * whether it is readable.
 */
private fun looksLikeMacAbsolutePath(path: String): Boolean {
    if (!path.startsWith('/')) return false
    val root = path.drop(1).substringBefore('/')
    return root.lowercase() in MAC_ABSOLUTE_PATH_ROOTS
}

/** Natural-language compatibility for generated non-image artifacts such as markdown reports. */
private fun extractLabeledFilePaths(raw: String): LabeledFileExtraction {
    val lines = raw.lines()
    val visible = mutableListOf<String>()
    val references = mutableListOf<LabeledFileReference>()
    var index = 0
    while (index < lines.size) {
        val match = LABELED_FILE_PATH.matchEntire(lines[index])
        if (match == null) {
            visible += lines[index++]
            continue
        }

        var candidate = match.groupValues[1].trim()
        var end = index
        var reference = normalizeLocalFileReference(candidate)
        var fenced = false
        while (reference == null && end + 1 < lines.size && end - index < 6 &&
            (candidate.isBlank() || looksLikeLocalPathStart(candidate))
        ) {
            val continuation = lines[end + 1].trim()
            if (continuation.isBlank()) {
                end += 1
                continue
            }
            if (candidate.isBlank() && continuation.startsWith("```")) {
                fenced = true
                end += 1
                continue
            }
            if (NEXT_FIELD_LABEL.matches(continuation)) break
            candidate += continuation
            end += 1
            reference = normalizeLocalFileReference(candidate)
        }
        if (reference == null) {
            visible += lines[index++]
        } else {
            references += reference
            if (fenced && end + 1 < lines.size && lines[end + 1].trim().startsWith("```")) {
                end += 1
            }
            while (end + 1 < lines.size && lines[end + 1].isBlank()) end += 1
            index = end + 1
        }
    }
    return LabeledFileExtraction(visible.joinToString("\n"), references)
}

/**
 * Compatibility for tool/model prose such as `图片保存路径： /Users/me/output.png`. The path may
 * have real line breaks inserted by an upstream formatter, and Hermes commonly emits the label as
 * a Markdown hard break followed by an inline-code path on the next line. Join a small bounded
 * number of continuation lines until a raster-image extension appears. Requiring an explicit
 * image-path label avoids turning arbitrary filesystem examples in ordinary assistant prose into
 * downloadable attachments.
 */
private fun extractLabeledImagePaths(raw: String): LabeledImageExtraction {
    val lines = raw.lines()
    val visible = mutableListOf<String>()
    val paths = mutableListOf<String>()
    var index = 0
    while (index < lines.size) {
        val match = LABELED_IMAGE_PATH.matchEntire(lines[index])
        if (match == null) {
            visible += lines[index++]
            continue
        }

        var candidate = match.groupValues[1].trim()
        var end = index
        var path = normalizeLocalImagePath(candidate)
        var fenced = false
        while (path == null && end + 1 < lines.size && end - index < 6 &&
            (candidate.isBlank() || looksLikeLocalPathStart(candidate))
        ) {
            val continuation = lines[end + 1].trim()
            if (continuation.isBlank()) {
                // Permit one or two presentation-only gaps after an otherwise empty label without
                // scanning arbitrarily far into the following answer.
                end += 1
                continue
            }
            if (candidate.isBlank() && continuation.startsWith("```")) {
                fenced = true
                end += 1
                continue
            }
            if (NEXT_FIELD_LABEL.matches(continuation)) break
            candidate += continuation
            end += 1
            path = normalizeLocalImagePath(candidate)
        }
        if (path == null) {
            visible += lines[index++]
        } else {
            paths += path
            if (fenced && end + 1 < lines.size && lines[end + 1].trim().startsWith("```")) {
                end += 1
            }
            // The path block is normally followed by a presentation-only blank line. Consume it
            // with the hidden block so removing the path does not leave a three-line visual gap.
            while (end + 1 < lines.size && lines[end + 1].isBlank()) end += 1
            index = end + 1
        }
    }
    return LabeledImageExtraction(visible.joinToString("\n"), paths)
}

private fun looksLikeLocalPathStart(raw: String): Boolean {
    val value = raw.trim().trimStart('`', '"', '\'', '<')
    return value.startsWith("/") || value.startsWith("file://", ignoreCase = true)
}

private fun normalizeLocalImagePath(raw: String): String? {
    val unwrapped = raw.trim().trimStart('`', '"', '\'', '<')
    val extension = IMAGE_PATH_EXTENSION.find(unwrapped) ?: return null
    val reference = unwrapped.substring(0, extension.range.last + 1)
    val path = runCatching {
        URI(reference.replace(" ", "%20")).path
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: reference.removePrefix("file://")
    return path.takeIf { it.startsWith('/') && imageMimeTypeForPath(it) != null }
}

private fun normalizeLocalFileReference(raw: String): LabeledFileReference? {
    val unwrapped = raw.trim().trimStart('`', '"', '\'', '<')
    val extension = FILE_PATH_EXTENSION.findAll(unwrapped).lastOrNull() ?: return null
    val extensionName = extension.groupValues[1]
    if (imageMimeTypeForPath("attachment.$extensionName") != null) return null
    val reference = unwrapped.substring(0, extension.range.last + 1)
    val path = runCatching {
        URI(reference.replace(" ", "%20")).path
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: reference.removePrefix("file://")
    if (!path.startsWith('/') || path.substringAfterLast('/').isBlank()) return null
    return LabeledFileReference(path, parseFileSizeBytes(unwrapped.substring(extension.range.last + 1)))
}

private fun parseFileSizeBytes(raw: String): Long? {
    val match = FILE_SIZE_SUFFIX.find(raw) ?: return null
    val value = match.groupValues[1].toDoubleOrNull() ?: return null
    val multiplier = when (match.groupValues[2].uppercase()) {
        "B" -> 1L
        "KB", "KIB" -> 1024L
        "MB", "MIB" -> 1024L * 1024L
        "GB", "GIB" -> 1024L * 1024L * 1024L
        else -> return null
    }
    return (value * multiplier).toLong().takeIf { it >= 0 }
}

private fun remoteImage(path: String) = ChatImage(
    id = "remote-${path.hashCode()}",
    mimeType = imageMimeTypeForPath(path),
    remotePath = path,
)

private fun remoteFile(path: String): ChatFile {
    val name = path.substringAfterLast('/').substringAfterLast('\\').ifBlank { "attachment" }
    return ChatFile(
        id = "file-${path.hashCode()}",
        name = name,
        mimeType = mimeTypeForName(name),
        remotePath = path,
    )
}

private fun imageMimeTypeForPath(path: String): String? = when (path.substringAfterLast('.', "").lowercase()) {
    "jpg", "jpeg" -> "image/jpeg"
    "png" -> "image/png"
    "gif" -> "image/gif"
    "webp" -> "image/webp"
    else -> null
}

private fun mimeTypeForName(name: String): String? = when (name.substringAfterLast('.', "").lowercase()) {
    "pdf" -> "application/pdf"
    "txt", "log" -> "text/plain"
    "md" -> "text/markdown"
    "json" -> "application/json"
    "csv" -> "text/csv"
    "doc" -> "application/msword"
    "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    "xls" -> "application/vnd.ms-excel"
    "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    "ppt" -> "application/vnd.ms-powerpoint"
    "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
    "odt" -> "application/vnd.oasis.opendocument.text"
    "ods" -> "application/vnd.oasis.opendocument.spreadsheet"
    "odp" -> "application/vnd.oasis.opendocument.presentation"
    "rtf" -> "application/rtf"
    "epub" -> "application/epub+zip"
    "tsv" -> "text/tab-separated-values"
    "xml" -> "application/xml"
    "yaml", "yml" -> "application/yaml"
    "html", "htm" -> "text/html"
    "svg" -> "image/svg+xml"
    "bmp" -> "image/bmp"
    "tiff" -> "image/tiff"
    "mp3" -> "audio/mpeg"
    "m4a" -> "audio/mp4"
    "wav" -> "audio/wav"
    "ogg", "opus" -> "audio/ogg"
    "flac" -> "audio/flac"
    "mp4" -> "video/mp4"
    "mov" -> "video/quicktime"
    "webm" -> "video/webm"
    "mkv" -> "video/x-matroska"
    "zip" -> "application/zip"
    "gz", "tgz" -> "application/gzip"
    "7z" -> "application/x-7z-compressed"
    "rar" -> "application/vnd.rar"
    "apk" -> "application/vnd.android.package-archive"
    else -> null
}

/** Lenient ISO-8601 parse: with or without offset; null on anything unexpected. */
/**
 * The message's wall-clock time in epoch millis, or null when neither source carried one.
 * Hermes' own `timestamp` (Unix seconds, float) wins; the ISO `created_at` is a fallback that no
 * current Hermes emits. Non-positive values are treated as absent — a 0.0 would render as 1970.
 */
internal fun messageTimestampMillis(seconds: Double?, isoCreatedAt: String?): Long? =
    seconds?.takeIf { it > 0.0 }?.let { (it * 1000).toLong() }
        ?: isoCreatedAt?.let(::parseIsoTimestampMillis)

internal fun parseIsoTimestampMillis(raw: String): Long? = runCatching {
    java.time.OffsetDateTime.parse(raw).toInstant().toEpochMilli()
}.getOrNull() ?: runCatching {
    java.time.LocalDateTime.parse(raw).atZone(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
}.getOrNull()

/**
 * [toolResults] maps a tool_call_id to the role="tool" row that answered it, so a persisted call
 * comes back with the same output, exit code and duration the live tool.complete event carried.
 */
fun MessageDto.toDomain(toolResults: Map<String, MessageDto> = emptyMap()): ChatMessage {
    val assistant = role.equals("assistant", ignoreCase = true)
    val stopped = assistant && (finishReason == "interrupted" ||
        displayMetadata?.get("interrupted") == JsonPrimitive(true))
    // Preserve the row identity for pagination, never the hidden payload.
    if (assistant && displayKind == "hidden") return ChatMessage(
        id = id?.toString() ?: "m-${hashCode()}", role = Role.ASSISTANT, text = "",
        serverId = id?.toLong(), timestamp = messageTimestampMillis(timestamp, createdAt),
        displayKind = displayKind, interrupted = stopped, finishReason = finishReason,
    )
    val parsed = parseMessageContent((displayContent ?: content).orEmpty(), userHistory = role.equals("user", ignoreCase = true))
    val direct = if (role.equals("assistant", ignoreCase = true) && (parsed.images.isNotEmpty() || parsed.files.isNotEmpty()))
        parseMessageContent(com.hermes.client.ui.chat.assistantDeliveryText((displayContent ?: content).orEmpty())) else null
    // Compaction handoffs ride the user-role channel. Project them the way upstream projects a
    // transcript for display, keeping any real content merged into the carrier; a turn left with
    // nothing is dropped by [isRenderable].
    val projected = CompactionCarrier.project(parsed.text)
    val thinkingText = if (role.equals("assistant", ignoreCase = true)) {
        reasoningContent?.takeIf { it.isNotBlank() } ?: reasoning?.takeIf { it.isNotBlank() } ?: ""
    } else ""
    val thinkingSource = if (historyPreview?.fields?.any { it == "reasoning" || it == "reasoning_content" } == true) historyLocator() else null
    return ChatMessage(
        id = id?.toString() ?: "m-${hashCode()}",
        role = when (role.lowercase()) {
            "user" -> Role.USER
            "assistant" -> Role.ASSISTANT
            else -> Role.SYSTEM
        },
        text = projected.orEmpty(),
        omitExcerptMedia = projected != parsed.text && (parsed.images.isNotEmpty() || parsed.files.isNotEmpty()),
        // A pure handoff carries no images or files of its own; keeping them would resurrect the
        // turn that [isRenderable] is about to drop.
        images = if (projected == null) emptyList() else parsed.images,
        files = if (projected == null) emptyList() else parsed.files,
        deliveredImageIds = direct?.images?.map { it.id }?.toSet()?.takeIf { ids -> ids != parsed.images.map { it.id }.toSet() },
        deliveredFileIds = direct?.files?.map { it.id }?.toSet()?.takeIf { ids -> ids != parsed.files.map { it.id }.toSet() },
        timestamp = messageTimestampMillis(timestamp, createdAt),
        // Hermes persists reasoning and tool calls on every assistant row and the gateway passes
        // them through; until 2026-09-05 the DTO simply did not model them, so every history
        // load or reconcile came back without the reasoning card or tool timeline (HG-8).
        thinking = thinkingText,
        thinkingSource = thinkingSource,
        thinkingParts = if (thinkingText.isNotBlank()) listOf(HistoryThinkingPart(thinkingText, thinkingSource)) else emptyList(),
        tools = if (role.equals("assistant", ignoreCase = true)) historyToolCalls(toolResults) else emptyList(),
        interrupted = stopped,
        finishReason = finishReason,
        displayKind = displayKind?.ifBlank { null },
        displayTaskCount = displayMetadata?.intOrNull("task_count"),
        displayFailedCount = displayMetadata?.intOrNull("failed_count"),
        serverId = id?.toLong(),
    )
}

private fun MessageDto.historyLocator(): HistoryLocator? {
    val preview = historyPreview ?: return null
    val rowId = id ?: return null
    if (rowId <= 0 || preview.offset < 0 || preview.sessionId.isBlank()) return null
    return HistoryLocator(preview.sessionId, preview.profile, rowId, preview.offset)
}

/**
 * Rebuilds the turn's tool cards from the persisted call list, joined with the role="tool" result
 * rows by tool_call_id. The result row's content is the same payload a live tool.complete event
 * carries, so it goes through the same normalization and metadata parsing as the live path
 * (ChatUiState.reduce); a call whose result row is missing still maps to a completed card.
 */
private fun MessageDto.historyToolCalls(toolResults: Map<String, MessageDto>): List<ToolCall> {
    val array: JsonArray = when (val raw: JsonElement? = toolCalls) {
        is JsonArray -> raw
        is JsonPrimitive -> raw.contentOrNull
            ?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() } as? JsonArray
        else -> null
    } ?: return emptyList()
    return array.mapIndexedNotNull { index, element ->
        val call = element as? JsonObject ?: return@mapIndexedNotNull null
        val function = call["function"] as? JsonObject
        val wrapperName = (function?.get("name") as? JsonPrimitive)?.contentOrNull?.ifBlank { null }
            ?: return@mapIndexedNotNull null
        val id = (call["id"] as? JsonPrimitive)?.contentOrNull?.ifBlank { null } ?: "h-tool-$index"
        val arguments = (function["arguments"] as? JsonPrimitive)?.contentOrNull
        val argumentsObject = arguments?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() } as? JsonObject
        val result = toolResults[id]?.takeUnless { it.displayKind == "hidden" }
        val rawResult = result?.content?.takeIf { it.isNotBlank() }
        val resultMeta = rawResult?.let(::parseToolPayloadMeta)
        ToolCall(
            id = id,
            name = historyToolLabel(wrapperName, argumentsObject),
            status = ToolStatus.DONE,
            output = rawResult?.let(::normalizeDisplayPayload).orEmpty(),
            command = resultMeta?.command ?: arguments?.let { parseToolPayloadMeta(it) }?.command,
            exitCode = resultMeta?.exitCode,
            durationMs = resultMeta?.durationMs,
            todos = resultMeta?.todos.orEmpty(),
            historySource = result?.takeIf { "content" in it.historyPreview?.fields.orEmpty() }?.historyLocator(),
        )
    }
}

/**
 * Hermes invokes dynamic (MCP) tools through a `tool_call` wrapper whose real target sits in
 * `arguments.name`. Live `tool.start` events already report that target, so the persisted record
 * must resolve it too or a completed turn reads as a column of bare `tool_call` rows.
 */
internal fun historyToolLabel(wrapperName: String, arguments: JsonObject?): String {
    if (wrapperName != "tool_call") return wrapperName
    return (arguments?.get("name") as? JsonPrimitive)?.contentOrNull?.ifBlank { null } ?: wrapperName
}

private fun kotlinx.serialization.json.JsonObject.intOrNull(key: String): Int? =
    (get(key) as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()

fun ProjectTreeDto.toDomain() = ProjectTree(
    projects = projects.map { it.toDomain() },
    activeId = activeId,
)

fun ProjectNodeDto.toDomain() = Project(
    id = id,
    label = label,
    path = path,
    color = color?.ifBlank { null },
    icon = icon?.ifBlank { null },
    isAuto = isAuto,
    isNoProject = isNoProject,
    sessionCount = sessionCount,
    lastActive = com.hermes.client.ui.util.secondsToEpochMs(lastActive),
    repos = repos.map { it.toDomain() },
    previewSessions = previewSessions.map { it.toDomain() },
)

fun RepoDto.toDomain() = ProjectRepo(
    id = id,
    label = label,
    path = path,
    sessionCount = sessionCount,
    lanes = groups.map { it.toDomain() },
)

fun LaneDto.toDomain() = ProjectLane(
    id = id,
    label = label,
    path = path,
    isMain = isMain,
    sessions = sessions.map { it.toDomain() },
)


/**
 * Whether a mapped history turn has anything left to show. A compaction carrier projected down to
 * nothing (see [CompactionCarrier]) is machine scaffolding, not a turn someone took.
 */
fun ChatMessage.isRenderable(): Boolean =
    text.isNotBlank() || images.isNotEmpty() || files.isNotEmpty() ||
        tools.isNotEmpty() || thinking.isNotBlank() || displayKind != null || interrupted

fun ProjectRowDto.toDomain() = ProjectRecord(
    id = id,
    name = name,
    slug = slug,
    description = description?.ifBlank { null },
    icon = icon?.ifBlank { null },
    color = color?.ifBlank { null },
    primaryPath = primaryPath?.ifBlank { null },
    folders = folders.map { it.toDomain() },
)

fun ProjectFolderDto.toDomain() = ProjectFolder(
    path = path,
    label = label?.ifBlank { null },
    isPrimary = isPrimary,
)
