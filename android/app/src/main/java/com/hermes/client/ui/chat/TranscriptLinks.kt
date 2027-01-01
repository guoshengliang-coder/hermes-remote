package com.hermes.client.ui.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hermes.client.data.auth.AccountSessionManager
import com.hermes.client.data.error.AppError
import com.hermes.client.data.error.AppErrorCode
import com.hermes.client.data.error.redactSecrets
import com.hermes.client.data.network.*
import com.hermes.client.data.repository.SessionRepository
import com.hermes.client.domain.*
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

private val secrets = Regex(
    """(?i)\b(?:bearer|basic)\s+[\w.+/=-]{8,}|\bsk-[\w-]{12,}|\b(?:password|api[_-]?key|token|secret)\s*[:=]\s*["']?[^\s,;]+|(?:file://|/Users/|/home/)[^\s]+|https?://(?:localhost|127\.|10\.|192\.168\.|172\.(?:1[6-9]|2\d|3[01])\.)[^\s]*""",
)
private val privateBlock = Regex("""(?is)-----BEGIN [^\n]*PRIVATE KEY-----.*?(?:-----END [^\n]*PRIVATE KEY-----|$)|<think>.*?(?:</think>|$)""")
private val quotedSecret = Regex("""(?i)["']?(?:[\w.-]{0,64}token|authorization|cookie|password|api[_-]?key|secret|密码|密钥)["']?\s*[:=]\s*(?:"[^"\n]*"|'[^'\n]*'|[^\n]+)""")
private val embeddedCredentials = Regex("""(?i)https?://[^/\s]+@[^\s]+|\b(?:gh[pousr]_|github_pat_|xox[baprs]-)[\w-]{10,}""")
internal fun publicText(text: String): String {
    val body = privateBlock.replace(text, "[…]")
    val filtered = embeddedCredentials.replace(quotedSecret.replace(body, "[…]"), "[…]")
    return redactSecrets(secrets.replace(filtered, "[…]"))
}

internal fun publicLinkTitle(title: String): String =
    publicText(title).take(300).dropLastWhile { it.isHighSurrogate() }

@Serializable
internal data class PublicTurn(val role: String, val text: String, val images: List<String>, val chartOffsets: List<Int> = emptyList(),
    val chartHtml: List<String?> = emptyList(), val timestampMs: Long? = null)

internal fun publicMinute(ms: Long?): Long? =
    ms?.takeIf { it in 0L until 253402300800000L }?.let { it - it % 60000L }

// Whole-message redaction must precede attachment discovery and directive segmentation.
// A hidden block may span several paragraphs, images and preview directives.
internal fun publicSource(raw: ChatMessage): ChatMessage =
    raw.copy(text = privateBlock.replace(raw.text, "[…]")).organizedForDisplay()

internal fun publicTurn(raw: ChatMessage): ChatMessage? {
    if (raw.role == Role.SYSTEM || raw.delivery != DeliveryState.SENT || raw.isStreaming || raw.isError ||
        raw.interrupted || isHiddenTimelineMessage(raw) || timelineNoteFor(raw) != null) return null
    val m = publicSource(raw)
    val body = if (m.role == Role.USER) withoutAttachmentScaffolding(
        withoutCompressionScaffolding(withoutAttachedContextScaffolding(m.text)),
    ) else m.text
    val files = m.files.filter { m.deliveredFileIds?.contains(it.id) != false }
    val inline = markdownAttachmentSpans(body).filter {
        it.isImage && it.context != MarkdownSpanContext.CODE && it.destination.startsWith("https://")
    }
    val pictures = m.images.filter { m.deliveredImageIds?.contains(it.id) != false } +
        inline.mapIndexed { i, span -> ChatImage("inline-$i", sourceUrl = span.destination) }
    return m.copy(
        text = publicText(body.rewriteSpans(inline) { it.label }), tools = emptyList(), thinking = "", thinkingParts = emptyList(), thinkingSource = null,
        images = pictures.distinctBy { it.sourceUrl ?: it.id }, files = files,
    ).takeIf { it.text.isNotBlank() || it.images.isNotEmpty() || it.files.isNotEmpty() }
}

internal data class LinkDraft(
    val title: String, val device: String, val messages: List<PublicTurn>,
    val agent: String = "Agent",
    val operation: String = UUID.randomUUID().toString(),
) {
    val hasHtml get() = messages.any { it.chartHtml.isNotEmpty() }

    fun forSharing(interactive: Boolean): LinkDraft {
        if (interactive || !hasHtml) return this
        return copy(messages = messages.map { it.copy(chartHtml = emptyList()) },
            operation = UUID.nameUUIDFromBytes("static-$operation".toByteArray()).toString())
    }

    fun withoutImages(label: String) = LinkDraft(title, device, messages.map { turn ->
        if (turn.images.isEmpty()) turn else turn.copy(
            text = (listOf(turn.text).filter { it.isNotBlank() } + List(turn.images.size) { label }).joinToString("\n\n"),
            images = emptyList(), chartOffsets = emptyList(), chartHtml = emptyList(),
        )
    }, agent)

    fun payload() = buildJsonObject {
        put("deviceId", device)
        put("title", title)
        put("agent", agent)
        put("messages", Json.encodeToJsonElement(messages))
    }
}

internal data class LinkState(
    val visible: Boolean = false, val busy: Boolean = false,
    val draft: LinkDraft? = null, val records: List<TranscriptLinkDto>? = null,
    val includeImages: Boolean = true,
    val wechatThumb: ByteArray? = null, val send: String? = null, val error: AppError? = null,
)

internal fun linkError(code: AppErrorCode) = AppError(code, retryable = code in setOf(
    AppErrorCode.LINK_FAILED, AppErrorCode.LINK_HISTORY, AppErrorCode.LINK_IMAGE,
))

internal fun encodePicture(file: File): String {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, options)
    require(options.outWidth in 1..32768 && options.outHeight in 1..32768)
    options.inJustDecodeBounds = false
    while (maxOf(options.outWidth, options.outHeight) > 2048 * options.inSampleSize.coerceAtLeast(1)) {
        options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
    }
    val bitmap = requireNotNull(BitmapFactory.decodeFile(file.path, options))
    return try {
        val output = ByteArrayOutputStream()
        check(bitmap.compress(Bitmap.CompressFormat.JPEG, 85, output))
        require(output.size() <= 3 * 1024 * 1024)
        Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
    } finally { bitmap.recycle() }
}

@HiltViewModel
internal class TranscriptLinksViewModel @Inject constructor(
    private val manager: AccountSessionManager,
    private val api: AccountApi,
    private val sessions: SessionRepository,
    private val rest: HermesRestApi,
    private val files: com.hermes.client.data.repository.ChatFileRepository,
    private val media: com.hermes.client.data.repository.ChatMediaRepository,
    @param:ApplicationContext private val context: Context,
) : ViewModel() {
    val account = manager.session
    private val current = MutableStateFlow(LinkState())
    val state = current.asStateFlow()
    private var job: Job? = null
    private var login: String? = null
    private var origin: String? = null

    fun close() {
        job?.cancel()
        current.value = LinkState()
    }

    fun matchesLogin() = login?.let(manager::isRequestLoginCurrent) == true

    fun changeMode() {
        if (!current.value.busy && current.value.draft != null)
            current.value = current.value.copy(error = null)
    }

    fun consumed() { current.value = current.value.copy(send = null, wechatThumb = null) }

    suspend fun available(device: String?): Boolean {
        val a = account.value ?: return false
        return try {
            checkAccess(a.baseUrl, a.modelSyncGeneration, device)
            true
        } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
    }

    private suspend fun checkAccess(base: String, generation: String, device: String?): Boolean {
        val capabilities = api.capabilities(base)
        val host = capabilities.transcriptLinks
        if (host == null || !host.matches(Regex("https://[a-z0-9.-]+"))) throw PreparationError(AppErrorCode.LINK_OWNER)
        if (device != null) {
            val bearer = manager.accessToken(generation) ?: throw PreparationError(AppErrorCode.LINK_OWNER)
            if (device.isBlank() || api.devices(base, bearer).items.none { it.deviceId == device && it.access == "owner" })
                throw PreparationError(AppErrorCode.LINK_OWNER)
        }
        check(manager.isRequestLoginCurrent(generation))
        origin = host
        return capabilities.transcriptCharts
    }

    private fun runAction(fallback: AppErrorCode, block: suspend (String, String) -> LinkState) {
        if (current.value.busy) return
        val a = account.value ?: return
        if (current.value.visible && login != a.modelSyncGeneration) return close()
        login = a.modelSyncGeneration
        current.value = current.value.copy(visible = true, busy = true, error = null, send = null)
        job = viewModelScope.launch {
            try {
                val token = requireNotNull(manager.accessToken(a.modelSyncGeneration))
                val result = withContext(Dispatchers.IO) { block(a.baseUrl, token) }
                current.value = if (manager.isRequestLoginCurrent(a.modelSyncGeneration)) result else LinkState()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                ensureActive()
                val code = when (e) {
                    is PreparationError -> e.code
                    is AccountApiException -> AppErrorCode.entries.firstOrNull {
                        it.value.startsWith("HR-SNAPSHOT-") && it.value == e.errorCode
                    } ?: fallback
                    else -> fallback
                }
                current.value = current.value.copy(busy = false, error = linkError(code))
            }
        }
    }

    private class PreparationError(val code: AppErrorCode) : Exception()

    fun prepare(key: List<String>, title: String, agent: String, cwd: String?, running: Boolean, include: Boolean, fileLabel: String, imageLabel: String,
                selection: TranscriptSelection? = null, stillCurrent: () -> Boolean) {
        if (current.value.busy) return
        if (account.value == null || account.value?.accountId != key[1] || account.value?.baseUrl != key[0]) {
            current.value = LinkState(visible = true, error = linkError(AppErrorCode.LINK_OWNER))
            return
        }
        val frozen = current.value.draft
        if (!include && frozen != null) {
            current.value = LinkState(visible = true, includeImages = false, draft = frozen.withoutImages(imageLabel))
            return
        }
        current.value = LinkState(includeImages = include)
        runAction(AppErrorCode.LINK_HISTORY) { _, _ ->
            val device = key[2]
            val generation = requireNotNull(login)
            val allowHtml = try { checkAccess(key[0], generation, device) }
            catch (e: CancellationException) { throw e }
            catch (e: PreparationError) { throw e }
            catch (_: Exception) { throw PreparationError(AppErrorCode.LINK_FAILED) }
            fun checkOwner() {
                check(manager.isRequestLoginCurrent(generation) && account.value?.accountId == key[1] &&
                    account.value?.baseUrl == key[0] && device.isNotBlank())
            }
            checkOwner()
            val history = sessions.linkHistory(key[4], key[3].ifBlank { null }, device, freezeTail = running) {
                throw PreparationError(AppErrorCode.LINK_LIMIT)
            }
            checkOwner()
            var slots = 32
            var sourceBudget = 4 * 1024 * 1024
            var size = 0L
            fun reserve(bytes: Long) {
                size += bytes
                if (size > 16L * 1024 * 1024) throw PreparationError(AppErrorCode.LINK_LIMIT)
            }
            val source = if (selection == null) history else selection.linkRows(history, running)
                ?: throw PreparationError(AppErrorCode.LINK_HISTORY)
            val turns = source.mapNotNull { row ->
                val safe = publicTurn(row) ?: return@mapNotNull null
                val sources = mutableListOf<String?>()
                val charts = mutableListOf<String>()
                val offsets = mutableListOf<Int>()
                val segments = if (row.role == Role.ASSISTANT) segmentPreviewDirectives(publicSource(row).text) else null
                val m = if (segments == null) safe else {
                    val prose = StringBuilder()
                    for (part in segments) when (part) {
                        is PreviewSegment.Prose -> {
                            if (prose.isNotEmpty()) prose.append("\n\n")
                            prose.append(publicTurn(row.copy(text = part.text))?.text.orEmpty())
                        }
                        is PreviewSegment.Preview -> {
                            val target = resolvePreviewTarget(part.directive.file, cwd)
                            if (target is PreviewTarget.File && target.isHtml && include) {
                                checkOwner()
                                if (charts.size >= 32) throw PreparationError(AppErrorCode.LINK_LIMIT)
                                val chart = try {
                                    val html = files.previewDocument(target.path, device, INLINE_PREVIEW_MAX_BYTES)
                                    val length = html.toByteArray().size
                                    sources.add(html.takeIf {
                                        allowHtml && slots > 0 && length <= minOf(sourceBudget, 1024 * 1024) &&
                                            it.isNotBlank() && !it.contains('\u0000') && publicText(it) == it
                                    }?.also { sourceBudget -= length; slots-- })
                                    captureShareChart(context, html)
                                } catch (e: CancellationException) { throw e }
                                catch (_: Exception) { throw PreparationError(AppErrorCode.LINK_IMAGE) }
                                reserve(chart.length.toLong())
                                offsets.add(prose.length)
                                charts.add(chart)
                            } else {
                                prose.append("\n\n").append(if (target is PreviewTarget.File && target.isHtml) imageLabel else fileLabel)
                            }
                        }
                    }
                    safe.copy(text = prose.toString())
                }
                val images = if (include) m.images.map { image ->
                    checkOwner()
                    val temp = File.createTempFile("share-", ".img", context.noBackupFilesDir)
                    val bytes = try {
                        // Always use the originating device, never fetch arbitrary external URLs.
                        val file = if (image.remotePath != null) {
                            rest.downloadArtifact(image.remotePath, temp, 32L * 1024 * 1024, deviceId = device)
                        } else if (image.sourceUrl != null) {
                            requireNotNull(media.cachedShareImage(image.sourceUrl, key[3], image.id.startsWith("inline-")))
                        } else media.requireLocalImage(image)
                        encodePicture(file)
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { throw PreparationError(AppErrorCode.LINK_IMAGE) }
                    finally { temp.delete() }
                    reserve(bytes.length.toLong())
                    bytes
                } else emptyList()
                val text = buildList {
                    if (m.text.isNotBlank()) add(m.text)
                    repeat(m.files.size) { add(fileLabel) }
                    if (!include) repeat(m.images.size) { add(imageLabel) }
                }.joinToString("\n\n")
                reserve(text.toByteArray().size.toLong())
                PublicTurn(if (m.role == Role.USER) "user" else "assistant", text, charts + images, offsets,
                    sources.takeIf { list -> list.any { it != null } }.orEmpty(), publicMinute(row.timestamp))
            }
            checkOwner()
            check(selection == null || turns.size == source.size)
            check(turns.isNotEmpty() && withContext(Dispatchers.Main) { stillCurrent() })
            val draft = LinkDraft(publicLinkTitle(title), device, turns, publicText(agent).trim().take(100).ifBlank { "Agent" })
            val fits = !draft.hasHtml || draft.payload().toString().toByteArray().size <= 16 * 1024 * 1024
            LinkState(visible = true, includeImages = include, draft = draft.forSharing(fits))
        }
    }

    private fun verified(record: TranscriptLinkDto): TranscriptLinkDto {
        val host = requireNotNull(origin)
        check(record.id.matches(Regex("[a-f0-9]{64}")))
        val prefix = "$host/s/${record.id}."
        check(record.url.startsWith(prefix) && record.url.removePrefix(prefix).matches(Regex("[A-Za-z0-9_-]{32}")))
        return record
    }

    fun publish(original: LinkDraft, interactive: Boolean = false, wechat: Boolean = false) {
        if (current.value.draft !== original) return
        val draft = original.forSharing(interactive)
        runAction(AppErrorCode.LINK_FAILED) { base, token ->
            val thumb = if (wechat) wechatThumbnail(context, draft) else null
            val result = verified(api.publishTranscript(base, token, draft.payload(), draft.operation))
            check(result.count == draft.messages.size)
            LinkState(visible = true, records = listOf(result), wechatThumb = thumb, send = result.url)
        }
    }

    fun list() = runAction(AppErrorCode.LINK_FAILED) { base, token ->
        LinkState(visible = true, records = api.transcriptLinks(base, token).items.map(::verified))
    }

    fun revoke(id: String) = runAction(AppErrorCode.LINK_FAILED) { base, token ->
        api.revokeTranscript(base, token, id)
        LinkState(visible = true, records = api.transcriptLinks(base, token).items.map(::verified))
    }
}
