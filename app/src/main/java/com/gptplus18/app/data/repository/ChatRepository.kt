package com.gptplus18.app.data.repository

import com.gptplus18.app.data.api.ApiService
import com.gptplus18.app.data.api.StreamEvent
import com.gptplus18.app.data.api.StreamingClient
import com.gptplus18.app.data.api.MediaConfirmClient
import com.gptplus18.app.data.local.TokenStorage
import com.gptplus18.app.data.models.*
import com.gptplus18.app.util.Result
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ChatRepository @Inject constructor(
    private val api: ApiService,
    private val tokenStorage: TokenStorage,
) {
    private val streamingClient = StreamingClient()
    private val mediaConfirmClient = com.gptplus18.app.data.api.MediaConfirmClient()

    private suspend fun bearer(): String? {
        val t = tokenStorage.getToken() ?: return null
        return "Bearer $t"
    }

    // ⭐ v2.0: الرصيد
    suspend fun getCreditsBalance(): com.gptplus18.app.util.Result<com.gptplus18.app.data.models.CreditsBalanceResponse> {
        val t = tokenStorage.getToken() ?: return com.gptplus18.app.util.Result.Error("غير مصرح")
        return try {
            val r = api.getCreditsBalance("Bearer $t")
            if (r.isSuccessful) com.gptplus18.app.util.Result.Success(r.body()!!)
            else com.gptplus18.app.util.Result.Error("فشل التحميل (${r.code()})")
        } catch (e: Exception) {
            com.gptplus18.app.util.Result.Error(e.message ?: "خطأ شبكة")
        }
    }

    suspend fun listSessions(): Result<List<Session>> {
        val b = bearer() ?: return Result.Error("غير مصرح")
        return try {
            val r = api.listSessions(b)
            if (r.isSuccessful) Result.Success(r.body()!!.items)
            else Result.Error("فشل تحميل الجلسات (${r.code()})")
        } catch (e: Exception) {
            Result.Error(e.message ?: "خطأ")
        }
    }

    // 📋 جلسات موحّدة (Chat + Code)
    suspend fun listAllSessions(): Result<List<AllSession>> {
        return try {
            val token = tokenStorage.getToken() ?: return Result.Error("غير مصرح")
            val r = api.listAllSessions("Bearer $token")
            if (r.isSuccessful) {
                Result.Success(r.body()?.sessions ?: emptyList())
            } else {
                Result.Error("خطأ (${r.code()})")
            }
        } catch (e: Exception) {
            Result.Error(e.message ?: "خطأ شبكة")
        }
    }

    suspend fun getMessages(sid: Int): Result<List<Message>> {
        val b = bearer() ?: return Result.Error("غير مصرح")
        return try {
            val r = api.getMessages(b, sid)
            if (r.isSuccessful) Result.Success(r.body()!!.items)
            else Result.Error("فشل تحميل الرسائل")
        } catch (e: Exception) {
            Result.Error(e.message ?: "خطأ")
        }
    }

    suspend fun send(sid: Int?, text: String): Result<SendMessageResponse> {
        val b = bearer() ?: return Result.Error("غير مصرح")
        return try {
            val r = api.sendMessage(b, SendMessageRequest(sid, text))
            if (r.isSuccessful) Result.Success(r.body()!!)
            else if (r.code() == 402) Result.Error("انتهت تجربتك المجانية")
            else Result.Error("فشل الإرسال (${r.code()})")
        } catch (e: Exception) {
            Result.Error(e.message ?: "خطأ")
        }
    }

    suspend fun deleteSession(sid: Int): Result<Unit> {
        val b = bearer() ?: return Result.Error("غير مصرح")
        return try {
            val r = api.deleteSession(b, sid)
            if (r.isSuccessful) Result.Success(Unit) else Result.Error("فشل الحذف")
        } catch (e: Exception) {
            Result.Error(e.message ?: "خطأ")
        }
    }

    /**
     * Streaming — يرجّع Flow من events
     */
    fun streamMessage(
        sid: Int?,
        text: String,
        memory: Boolean = true,
    ): Flow<StreamEvent> {
        return kotlinx.coroutines.flow.flow {
            val token = tokenStorage.getToken()
            if (token.isNullOrBlank()) {
                emit(StreamEvent.Error("غير مصرح"))
                return@flow
            }
            val bd = try { tokenStorage.getBirthDate() } catch (_: Exception) { null }
            emitAll(streamingClient.streamMessage(token, sid, text, memory, bd))
        }
    }

    fun confirmMedia(
        sid: Int,
        type: String,
        prompt: String,
        style: String,
        targetUrl: String?,
    ): Flow<StreamEvent> {
        return kotlinx.coroutines.flow.flow {
            val token = tokenStorage.getToken()
            if (token.isNullOrBlank()) {
                emit(StreamEvent.Error("غير مصرح"))
                return@flow
            }
            emitAll(mediaConfirmClient.confirmMedia(token, sid, type, prompt, style, targetUrl))
        }
    }

    // ===== v5.4: Chat Detached Tasks =====

    /** يبدأ مهمة شات detached — يرجع taskId فوراً */
    suspend fun streamDetach(
        sid: Int?,
        text: String,
        imageUrl: String? = null,
        memory: Boolean = true,
    ): Result<ChatStreamDetachResponse> {
        val b = bearer() ?: return Result.Error("غير مصرح")
        return try {
            val r = api.chatStreamDetach(
                b,
                ChatStreamDetachRequest(
                    sessionId = sid,
                    message = text,
                    imageUrl = imageUrl,
                    memory = memory,
                )
            )
            if (r.isSuccessful) {
                val body = r.body()
                if (body != null) Result.Success(body)
                else Result.Error("رد فارغ من السيرفر")
            } else if (r.code() == 402) {
                Result.Error("انتهت تجربتك المجانية")
            } else {
                Result.Error("فشل بدء المهمة (${r.code()})")
            }
        } catch (e: Exception) {
            Result.Error(e.message ?: "خطأ شبكة")
        }
    }

    /** يشترك على SSE لمهمة شات — Flow من StreamEvent */
    fun streamChatTask(taskId: String): Flow<StreamEvent> {
        return kotlinx.coroutines.flow.flow {
            val token = tokenStorage.getToken()
            if (token.isNullOrBlank()) {
                emit(StreamEvent.Error("غير مصرح"))
                return@flow
            }
            emitAll(streamingClient.streamChatTask(token, taskId))
        }
    }

    /** يوقف مهمة شات من الجذور */
    suspend fun cancelChatTask(taskId: String): Result<Unit> {
        val b = bearer() ?: return Result.Error("غير مصرح")
        return try {
            val r = api.chatTaskStop(b, taskId)
            if (r.isSuccessful) Result.Success(Unit)
            else Result.Error("فشل الإيقاف (${r.code()})")
        } catch (e: Exception) {
            Result.Error(e.message ?: "خطأ شبكة")
        }
    }

    /** حالة مهمة شات */
    suspend fun getChatTaskStatus(taskId: String): Result<ChatTaskStatusResponse> {
        val b = bearer() ?: return Result.Error("غير مصرح")
        return try {
            val r = api.chatTaskStatus(b, taskId)
            if (r.isSuccessful) {
                val body = r.body()
                if (body != null) Result.Success(body)
                else Result.Error("رد فارغ")
            } else Result.Error("فشل (${r.code()})")
        } catch (e: Exception) {
            Result.Error(e.message ?: "خطأ شبكة")
        }
    }

    /** مهمة نشطة في الجلسة (للـ resume) */
    suspend fun getActiveChatTask(sessionId: Int): Result<ChatActiveTaskResponse> {
        val b = bearer() ?: return Result.Error("غير مصرح")
        return try {
            val r = api.chatSessionActiveTask(b, sessionId)
            if (r.isSuccessful) {
                val body = r.body()
                if (body != null) Result.Success(body)
                else Result.Error("رد فارغ")
            } else Result.Error("فشل (${r.code()})")
        } catch (e: Exception) {
            Result.Error(e.message ?: "خطأ شبكة")
        }
    }
}
