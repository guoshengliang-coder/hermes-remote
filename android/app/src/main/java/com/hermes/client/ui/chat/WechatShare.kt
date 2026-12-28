package com.hermes.client.ui.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ThumbnailUtils
import android.util.Base64
import androidx.core.graphics.drawable.toBitmap
import com.hermes.client.BuildConfig
import com.hermes.client.data.network.TranscriptLinkDto
import com.tencent.mm.opensdk.modelmsg.SendMessageToWX
import com.tencent.mm.opensdk.modelmsg.WXMediaMessage
import com.tencent.mm.opensdk.modelmsg.WXWebpageObject
import com.tencent.mm.opensdk.openapi.WXAPIFactory
import java.io.ByteArrayOutputStream

internal val wechatConfigured get() = BuildConfig.WECHAT_APP_ID.isNotBlank()

internal fun wechatThumbnail(context: Context, draft: LinkDraft): ByteArray {
    val first = draft.messages.firstNotNullOfOrNull { it.images.firstOrNull() }
    val source = first?.let {
        val data = Base64.decode(it, Base64.NO_WRAP)
        BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = 2 })
    } ?: context.applicationInfo.loadIcon(context.packageManager).toBitmap(160, 160)
    val bitmap = ThumbnailUtils.extractThumbnail(source, 144, 144)
    val bytes = ByteArrayOutputStream()
    check(bitmap.compress(Bitmap.CompressFormat.JPEG, 78, bytes))
    return bytes.toByteArray().also { require(it.size in 1..32768) }
}

internal fun sendWechat(context: Context, record: TranscriptLinkDto, thumb: ByteArray): Boolean = runCatching {
    val appId = BuildConfig.WECHAT_APP_ID
    if (!wechatConfigured) return false
    val api = WXAPIFactory.createWXAPI(context.applicationContext, appId, true)
    if (!api.isWXAppInstalled || !api.registerApp(appId)) return false
    val page = WXWebpageObject().apply { webpageUrl = record.url }
    val card = WXMediaMessage(page).apply {
        title = record.title.ifBlank { "对话分享" }
        description = "${record.count} 条消息"
        thumbData = thumb
    }
    api.sendReq(SendMessageToWX.Req().apply {
        transaction = java.util.UUID.randomUUID().toString()
        message = card
        scene = SendMessageToWX.Req.WXSceneSession
    })
}.getOrDefault(false)
