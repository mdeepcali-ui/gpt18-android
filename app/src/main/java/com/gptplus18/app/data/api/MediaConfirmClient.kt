package com.gptplus18.app.data.api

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

class MediaConfirmClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(900, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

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
                if (BuildConfig.DEBUG) { android.util.Log.d("IMG_DBG", "RAW len=${data.length}") }
                try {
                    val obj = JSONObject(data)
                    when {
                        obj.has("status") -> {
                            val st = obj.optString("status", "")
                            val mt = obj.optString("media_type", "")
                            if (st.isNotEmpty()) trySend(StreamEvent.Status(st, mt))
                        }
                        obj.has("image_pending") -> {
        val p = obj.getJSONObject("image_pending")
        trySend(StreamEvent.ImagePending(p.optString("id"), p.optInt("width", 1024), p.optInt("height", 1024), p.optString("label")))
    }
    obj.has("image_ready") -> {
        val r = obj.getJSONObject("image_ready")
        trySend(StreamEvent.ImageReady(r.optString("id"), r.optString("url"), r.optInt("width", 0), r.optInt("height", 0)))
    }
    obj.has("image_error") -> {
        val e = obj.getJSONObject("image_error")
        trySend(StreamEvent.ImageError(e.optString("id"), e.optString("message")))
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
                } catch (e: Exception) { if (BuildConfig.DEBUG) { android.util.Log.e("IMG_DBG", "SSE Error: ${e.message}") } }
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
}
