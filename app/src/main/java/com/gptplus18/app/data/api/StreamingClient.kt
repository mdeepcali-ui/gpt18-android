package com.gptplus18.app.data.api

import java.util.TimeZone
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

import com.gptplus18.app.BuildConfig
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * SSE Streaming Client — يستقبل الرد حرف حرف
 */
class StreamingClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        // ⭐ 15 دقيقة — يكفي لتوليد فيديو Seedance 2.5
        .readTimeout(900, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        // ⭐ ping كل 20 ثانية للتأكد من الاتصال
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    /**
     * يبعت رسالة ويرجّع Flow من chunks
     */
    fun streamMessage(
        token: String,
        sessionId: Int?,
        message: String,
        memory: Boolean = true,
        birthDate: String? = null,
    ): Flow<StreamEvent> = callbackFlow {

        val jsonBody = JSONObject().apply {
            put("message", message)
            put("memory", memory)
            if (sessionId != null) put("session_id", sessionId)
        }.toString()

        val request = Request.Builder()
            .url("${BuildConfig.BASE_URL}api/chat/stream")
            .addHeader("Authorization", "Bearer $token")
            .addHeader("Accept", "text/event-stream")
            .addHeader("Cache-Control", "no-cache")
            .addHeader("X-Device-TZ", TimeZone.getDefault().getOffset(System.currentTimeMillis()).div(60000).toString())
            .addHeader("X-Device-Time", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(Date()))
            .addHeader("X-Birth-Date", birthDate ?: "")
            .post(jsonBody.toRequestBody("application/json".toMediaType()))
            .build()

        var doneEmitted = false

        val listener = object : EventSourceListener() {
            override fun onEvent(
                eventSource: EventSource,
                id: String?,
                type: String?,
                data: String,
            ) {
                try {
                    val obj = JSONObject(data)
                    when {
                        // ⭐ v2.0: ملفات الكود جاهزة
                        obj.has("code_files") || obj.has("code_zip_url") -> {
                            val arr = obj.optJSONArray("code_files")
                            val filesList = mutableListOf<CodeFileItem>()
                            if (arr != null) {
                                for (i in 0 until arr.length()) {
                                    val o = arr.getJSONObject(i)
                                    filesList.add(
                                        CodeFileItem(
                                            name = o.optString("name", ""),
                                            url = o.optString("url", ""),
                                            size = o.optLong("size", 0L),
                                        )
                                    )
                                }
                            }
                            val zip = if (obj.has("code_zip_url") && !obj.isNull("code_zip_url"))
                                obj.optString("code_zip_url") else null
                            trySend(StreamEvent.CodeFiles(filesList, zip))
                        }
                        // ⭐ حالة الإنشاء (مثل: جاري إنشاء الصورة)
                        obj.has("status") -> {
                            val st = obj.optString("status", "")
                            val mt = obj.optString("media_type", "")
                            if (st.isNotEmpty()) {
                                trySend(StreamEvent.Status(st, mt))
                            }
                        }
                        // ⭐ رابط صورة جديدة من Backend
                        obj.has("image_url") -> {
                            val url = obj.optString("image_url", "")
                            val prompt = obj.optString("image_prompt", "")
                            if (url.isNotEmpty()) {
                                trySend(StreamEvent.ImageUrl(url, prompt))
                            }
                        }
                        obj.has("audio_url") -> {
                            val url = obj.optString("audio_url", "")
                            val title = obj.optString("title", "")
                            if (url.isNotEmpty()) {
                                trySend(StreamEvent.AudioUrl(url, title))
                            }
                        }
                        // 🔒 v2.5: حدث الاشتراك المطلوب
                        obj.optBoolean("subscription_required", false) -> {
                            trySend(StreamEvent.SubscriptionRequired(
                                kind = obj.optString("kind", ""),
                                reason = obj.optString("reason", ""),
                                message = obj.optString("message", ""),
                                plan = obj.optString("plan", "free"),
                            ))
                        }
                        // ⭐ v2.0: حدث "اشحن رصيد" للميزات المدفوعة
                        obj.optBoolean("topup_required", false) -> {
                            trySend(StreamEvent.TopupRequired(
                                action = obj.optString("action", ""),
                            ))
                        }
                        // ⭐ التفكير (يُعرض في سحابة التفكير)
                        obj.has("thinking_delta") -> {
                            val td = obj.optString("thinking_delta", "")
                            if (td.isNotEmpty()) {
                                trySend(StreamEvent.ThinkingDelta(td))
                            }
                        }
                        // ⭐ media_action — زر تأكيد (بدل التنفيذ الفوري)
                        obj.has("media_action") -> {
                            try {
                                val ma = obj.getJSONObject("media_action")
                                trySend(StreamEvent.MediaAction(
                                    type = ma.optString("type", "image_create"),
                                    prompt = ma.optString("prompt", ""),
                                    style = ma.optString("style", "realistic"),
                                    targetUrl = if (ma.has("target_url") && !ma.isNull("target_url")) ma.optString("target_url") else null,
                                    label = ma.optString("label", "🎨 إنشاء صورة"),
                                ))
                            } catch (_: Exception) { }
                        }
                        // ⭐ الرد الفعلي (يُضاف حرف بحرف)
                        obj.has("final_content") -> {
                            // ⭐ v5.0.2: الرد كامل دفعة وحدة
                            val fc = obj.optString("final_content", "")
                            if (fc.isNotEmpty()) {
                                trySend(StreamEvent.FinalContent(fc))
                            }
                        }
                        obj.optString("type", "") == "tool_call" -> {
                            trySend(StreamEvent.ToolCall(
                                obj.optString("name", ""),
                                obj.optString("args", "")
                            ))
                        }
                        obj.optString("type", "") == "tool_result" -> {
                            trySend(StreamEvent.ToolResult(
                                obj.optString("name", ""),
                                obj.optBoolean("ok", true),
                                obj.optString("preview", "")
                            ))
                        }
                        obj.has("delta") -> {
                            val delta = obj.optString("delta", "")
                            if (delta.isNotEmpty()) {
                                trySend(StreamEvent.Delta(delta))
                            }
                        }
                        obj.optBoolean("done", false) -> {
                            val sid = obj.optInt("session_id", -1)
                            val thinking = obj.optString("thinking", "")
                            val finalText = obj.optString("text", "")
                            val videoUrl = if (obj.has("video_url")) obj.optString("video_url", "") else null
                            val imageUrl = if (obj.has("image_url")) obj.optString("image_url", "") else null
                            doneEmitted = true
                            trySend(StreamEvent.Done(
                                sessionId = sid,
                                thinking = thinking,
                                text = finalText,
                                videoUrl = videoUrl,
                                imageUrl = imageUrl,
                            ))
                            close()
                        }
                        obj.has("save_request") -> {
                            // ⭐ v10.0: المساعد يريد يحفظ ملفات على الموبايل
                            try {
                                val sr = obj.getJSONObject("save_request")
                                val folder = sr.optString("folder_name", "project")
                                val count = sr.optInt("count", 0)
                                val totalBytes = sr.optLong("total_bytes", 0L)
                                val filesObj = sr.optJSONObject("files")
                                val filesMap = mutableMapOf<String, String>()
                                val binariesMap = mutableMapOf<String, StreamEvent.BinaryFile>()
                                if (filesObj != null) {
                                    val keys = filesObj.keys()
                                    while (keys.hasNext()) {
                                        val k = keys.next()
                                        val v = filesObj.opt(k)
                                        if (v is String) {
                                            filesMap[k] = v
                                        } else if (v is org.json.JSONObject) {
                                            val b64 = v.optString("__base64__", "")
                                            val mime = v.optString("__content_type__", "application/octet-stream")
                                            if (b64.isNotEmpty()) {
                                                binariesMap[k] = StreamEvent.BinaryFile(b64, mime)
                                            }
                                        }
                                    }
                                }
                                if (count > 0 && (filesMap.isNotEmpty() || binariesMap.isNotEmpty())) {
                                    trySend(
                                        StreamEvent.SaveRequest(
                                            folderName = folder,
                                            files = filesMap,
                                            binaries = binariesMap,
                                            count = count,
                                            totalBytes = totalBytes,
                                        )
                                    )
                                }
                            } catch (e: Exception) {
                                trySend(StreamEvent.Error("save_request parse: ${e.message}"))
                            }
                        }
                        obj.has("error") -> {
                            doneEmitted = true
                            trySend(StreamEvent.Error(obj.optString("error", "خطأ")))
                            close()
                        }
                    }
                } catch (e: Exception) {
                    trySend(StreamEvent.Error(e.message ?: "خطأ parse"))
                }
            }

            override fun onFailure(
                eventSource: EventSource,
                t: Throwable?,
                response: Response?,
            ) {
                doneEmitted = true
                trySend(StreamEvent.Error(t?.message ?: "فشل الاتصال"))
                close()
            }

            override fun onClosed(eventSource: EventSource) {
                // ⭐ إذا SSE سكر بدون ما يبعث Done → نبعث Done يدوياً
                if (!doneEmitted) {
                    doneEmitted = true
                    trySend(StreamEvent.Done(sessionId = -1, thinking = ""))
                }
                close()
            }
        }

        val eventSource = EventSources.createFactory(client)
            .newEventSource(request, listener)

        awaitClose {
            eventSource.cancel()
        }
    }

    /**
     * v5.4: subscribe على مهمة شات detached (GET /api/chat/task/{taskId})
     * نفس منطق streamMessage، بس URL مختلف (SSE subscribe، بدون بدء مهمة).
     */
    fun streamChatTask(
        token: String,
        taskId: String,
    ): Flow<StreamEvent> = callbackFlow {

        val req = Request.Builder()
            .url("${BuildConfig.BASE_URL}api/chat/task/$taskId")
            .addHeader("Authorization", "Bearer $token")
            .addHeader("Accept", "text/event-stream")
            .addHeader("Cache-Control", "no-cache")
            .get()
            .build()

        var doneEmitted = false

        val listener = object : EventSourceListener() {
            override fun onEvent(
                eventSource: EventSource,
                id: String?,
                type: String?,
                data: String,
            ) {
                try {
                    val obj = JSONObject(data)
                    when {
                        obj.has("thinking_delta") -> {
                            val td = obj.optString("thinking_delta", "")
                            if (td.isNotEmpty()) trySend(StreamEvent.ThinkingDelta(td))
                        }
                        obj.has("status") -> {
                            val st = obj.optString("status", "")
                            if (st.isNotEmpty()) trySend(StreamEvent.Status(st))
                        }
                        obj.has("delta") -> {
                            val delta = obj.optString("delta", "")
                            if (delta.isNotEmpty()) trySend(StreamEvent.Delta(delta))
                        }
                        obj.has("image_url") -> {
                            val url = obj.optString("image_url", "")
                            val prompt = obj.optString("image_prompt", "")
                            if (url.isNotEmpty()) trySend(StreamEvent.ImageUrl(url, prompt))
                        }
                        obj.has("audio_url") -> {
                            val url = obj.optString("audio_url", "")
                            val title = obj.optString("title", "")
                            if (url.isNotEmpty()) trySend(StreamEvent.AudioUrl(url, title))
                        }
                        obj.optBoolean("done", false) -> {
                            val sid = obj.optInt("session_id", -1)
                            doneEmitted = true
                            trySend(StreamEvent.Done(sessionId = sid, thinking = ""))
                            close()
                        }
                        obj.has("error") -> {
                            doneEmitted = true
                            trySend(StreamEvent.Error(obj.optString("error", "خطأ")))
                            close()
                        }
                    }
                } catch (e: Exception) {
                    trySend(StreamEvent.Error(e.message ?: "خطأ parse"))
                }
            }

            override fun onFailure(
                eventSource: EventSource,
                t: Throwable?,
                response: Response?,
            ) {
                doneEmitted = true
                trySend(StreamEvent.Error(t?.message ?: "فشل الاتصال"))
                close()
            }

            override fun onClosed(eventSource: EventSource) {
                if (!doneEmitted) {
                    doneEmitted = true
                    trySend(StreamEvent.Done(sessionId = -1, thinking = ""))
                }
                close()
            }
        }

        val eventSource = EventSources.createFactory(client)
            .newEventSource(req, listener)

        awaitClose {
            eventSource.cancel()
        }
    }

    /**
     * يبعت طلب برمجة ويرجّع Flow من chunks
     */
    fun streamCode(
        token: String,
        sessionId: Int?,
        request: String,
        model: String? = null,
        useTeam: Boolean = true,
        fileIds: List<String> = emptyList(),
    ): Flow<StreamEvent> = callbackFlow {

        val jsonBody = JSONObject().apply {
            put("request", request)
            put("use_team", useTeam)
            if (sessionId != null) put("session_id", sessionId)
            if (model != null) put("model", model)
            if (fileIds.isNotEmpty()) {
                val arr = org.json.JSONArray()
                fileIds.forEach { arr.put(it) }
                put("file_ids", arr)
            }
        }.toString()

        val req = Request.Builder()
            .url("${BuildConfig.BASE_URL}api/code/stream")
            .addHeader("Authorization", "Bearer $token")
            .addHeader("Accept", "text/event-stream")
            .addHeader("Cache-Control", "no-cache")
            .post(jsonBody.toRequestBody("application/json".toMediaType()))
            .build()

        var doneEmitted = false

        val listener = object : EventSourceListener() {
            override fun onEvent(
                eventSource: EventSource,
                id: String?,
                type: String?,
                data: String,
            ) {
                try {
                    val obj = JSONObject(data)
                    when {
                        obj.has("status") || obj.has("thinking_delta") -> {
                            // ⭐ status + thinking_delta معاً
                            if (obj.has("thinking_delta")) {
                                val td = obj.optString("thinking_delta", "")
                                if (td.isNotEmpty()) {
                                    trySend(StreamEvent.ThinkingDelta(td))
                                }
                            }
                            if (obj.has("status")) {
                                val st = obj.optString("status", "")
                                if (st.isNotEmpty()) {
                                    trySend(StreamEvent.Status(st))
                                }
                            }
                        }
                        obj.has("final_content") -> {
                            // ⭐ v5.0.2: الرد كامل دفعة وحدة
                            val fc = obj.optString("final_content", "")
                            if (fc.isNotEmpty()) {
                                trySend(StreamEvent.FinalContent(fc))
                            }
                        }
                        obj.optString("type", "") == "tool_call" -> {
                            trySend(StreamEvent.ToolCall(
                                obj.optString("name", ""),
                                obj.optString("args", "")
                            ))
                        }
                        obj.optString("type", "") == "tool_result" -> {
                            trySend(StreamEvent.ToolResult(
                                obj.optString("name", ""),
                                obj.optBoolean("ok", true),
                                obj.optString("preview", "")
                            ))
                        }
                        obj.has("delta") -> {
                            val delta = obj.optString("delta", "")
                            if (delta.isNotEmpty()) {
                                trySend(StreamEvent.Delta(delta))
                            }
                        }
                        obj.optBoolean("done", false) -> {
                            val sid = obj.optInt("session_id", -1)
                            doneEmitted = true
                            trySend(StreamEvent.Done(sessionId = sid, thinking = ""))
                            close()
                        }
                        obj.has("error") -> {
                            doneEmitted = true
                            trySend(StreamEvent.Error(obj.optString("error", "خطأ")))
                            close()
                        }
                    }
                } catch (e: Exception) {
                    trySend(StreamEvent.Error(e.message ?: "خطأ parse"))
                }
            }

            override fun onFailure(
                eventSource: EventSource,
                t: Throwable?,
                response: Response?,
            ) {
                doneEmitted = true
                trySend(StreamEvent.Error(t?.message ?: "فشل الاتصال"))
                close()
            }

            override fun onClosed(eventSource: EventSource) {
                if (!doneEmitted) {
                    doneEmitted = true
                    trySend(StreamEvent.Done(sessionId = -1, thinking = ""))
                }
                close()
            }
        }

        val eventSource = EventSources.createFactory(client)
            .newEventSource(req, listener)

        awaitClose {
            eventSource.cancel()
        }
    }
}

    fun confirmMedia(
        token: String,
        sid: Int,
        type: String,
        prompt: String,
        style: String,
        targetUrl: String?,
    ): Flow<StreamEvent> = callbackFlow {

        val jsonBody = JSONObject().apply {
            put("sid", sid)
            put("type", type)
            put("prompt", prompt)
            put("style", style)
            if (targetUrl != null) put("target_url", targetUrl)
        }.toString()

        val request = Request.Builder()
            .url("${BuildConfig.BASE_URL}api/chat/confirm-media")
            .addHeader("Authorization", "Bearer $token")
            .addHeader("Accept", "text/event-stream")
            .addHeader("Cache-Control", "no-cache")
            .post(jsonBody.toRequestBody("application/json".toMediaType()))
            .build()

        var doneEmitted = false
        val listener = object : EventSourceListener() {
            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                try {
                    val obj = JSONObject(data)
                    when {
                        obj.has("status") -> {
                            val st = obj.optString("status", "")
                            val mt = obj.optString("media_type", "")
                            if (st.isNotEmpty()) trySend(StreamEvent.Status(st, mt))
                        }
                        obj.has("image_url") -> {
                            val url = obj.optString("image_url", "")
                            val pr = obj.optString("image_prompt", "")
                            if (url.isNotEmpty()) trySend(StreamEvent.ImageUrl(url, pr))
                        }
                        obj.has("audio_url") -> {
                            val url = obj.optString("audio_url", "")
                            val title = obj.optString("title", "")
                            if (url.isNotEmpty()) trySend(StreamEvent.AudioUrl(url, title))
                        }
                        obj.has("delta") -> {
                            val delta = obj.optString("delta", "")
                            if (delta.isNotEmpty()) trySend(StreamEvent.Delta(delta))
                        }
                        obj.optBoolean("topup_required", false) -> {
                            trySend(StreamEvent.TopupRequired(obj.optString("action", "")))
                        }
                        obj.optBoolean("done", false) -> {
                            if (!doneEmitted) {
                                doneEmitted = true
                                trySend(StreamEvent.Done(
                                    sessionId = obj.optInt("session_id", 0),
                                    thinking = "",
                                    text = "",
                                ))
                                close()
                            }
                        }
                    }
                } catch (_: Exception) { }
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                if (!doneEmitted) {
                    trySend(StreamEvent.Error(t?.message ?: "network"))
                    close()
                }
            }

            override fun onClosed(eventSource: EventSource) {
                if (!doneEmitted) { doneEmitted = true; close() }
            }
        }

        val eventSource = EventSources.createFactory(client).newEventSource(request, listener)
        awaitClose { eventSource.cancel() }
    }

/**
 * أحداث Streaming
 */
sealed class StreamEvent {
    data class ThinkingDelta(val text: String) : StreamEvent()
    data class ToolCall(val name: String, val args: String) : StreamEvent()
    data class ToolResult(val name: String, val ok: Boolean, val preview: String) : StreamEvent()
    data class Delta(val text: String) : StreamEvent()
    data class FinalContent(val text: String) : StreamEvent()
    data class Status(val text: String, val mediaType: String = "") : StreamEvent()
    data class ImageUrl(val url: String, val prompt: String = "") : StreamEvent()
    data class AudioUrl(val url: String, val title: String? = null) : StreamEvent()
    data class MediaAction(
        val type: String,
        val prompt: String,
        val style: String,
        val targetUrl: String?,
        val label: String,
    ) : StreamEvent()
    data class Done(
        val sessionId: Int,
        val thinking: String,
        val text: String = "",
        val videoUrl: String? = null,
        val imageUrl: String? = null,
    ) : StreamEvent()
    data class Error(val message: String) : StreamEvent()
    data class CodeFiles(val files: List<CodeFileItem>, val zipUrl: String?) : StreamEvent()
    // ⭐ v10.0: save_to_phone request
    data class SaveRequest(
        val folderName: String,
        val files: Map<String, String>,          // ملفات نصية
        val binaries: Map<String, BinaryFile>,   // ملفات ثنائية
        val count: Int,
        val totalBytes: Long,
    ) : StreamEvent()

    // ⭐ v10.1: ملف ثنائي base64
    data class BinaryFile(
        val base64: String,
        val mimeType: String,
    ) : StreamEvent()
    data class SubscriptionRequired(
        val kind: String,
        val reason: String,
        val message: String,
        val plan: String,
    ) : StreamEvent()

        // ⭐ v2.0: اشحن رصيد
        data class TopupRequired(val action: String) : StreamEvent()
}

data class CodeFileItem(
    val name: String,
    val url: String,
    val size: Long = 0,
)
