package com.gptplus18.app.data.models

import com.google.gson.annotations.SerializedName

data class Session(
    @SerializedName("id") val id: Int,
    @SerializedName("title") val title: String,
    @SerializedName("created_at") val createdAt: Double,
    @SerializedName("updated_at") val updatedAt: Double,
    @SerializedName("msg_count") val msgCount: Int = 0,
    @SerializedName("last_msg") val lastMsg: String? = null,
)

data class LocalAttachment(
    val name: String,
    val mime: String,
    val isImage: Boolean = false,
    val localUri: String? = null,  // للصور — URI محلي
)

data class Message(
    @SerializedName("id") val id: Int,
    @SerializedName("role") val role: String,  // "user" | "assistant"
    @SerializedName("content") val content: String,
    @SerializedName("ts") val ts: Double,
    // ⭐ محلي فقط — لا يُرسل للسيرفر
    val localImageUri: String? = null,          // للتوافق الخلفي
    val localImageUris: List<String>? = null,   // ⭐ متعدد — كل الصور المرفقة
    val isAnalyzing: Boolean = false,
    val imageStatus: String = "NONE", // NONE, PENDING, READY, ERROR
    val imageUrl: String? = null,
    val imageAspect: Float = 1f,
    val imageStartedAt: Long = 0L,
    val localKey: String? = null,
    val localAttachments: List<LocalAttachment>? = null,
    val audioUrl: String? = null,  // ⭐ v9.1: كل المرفقات (صور + ملفات)
)

data class SessionsList(
    @SerializedName("items") val items: List<Session> = emptyList(),
)

data class MessagesList(
    @SerializedName("items") val items: List<Message> = emptyList(),
)

data class SendMessageRequest(
    @SerializedName("session_id") val sessionId: Int?,
    @SerializedName("message") val message: String,
    @SerializedName("memory") val memory: Boolean = true,
)

data class SendMessageResponse(
    @SerializedName("session_id") val sessionId: Int,
    @SerializedName("reply") val reply: String,
    @SerializedName("thinking") val thinking: String? = null,
    @SerializedName("limited") val limited: Boolean = false,
)

// ═══════════════════════════════════════════════
// 📋 All Sessions — Chat + Code (موحّد)
// ═══════════════════════════════════════════════
data class AllSession(
    @SerializedName("id") val id: Int,
    @SerializedName("type") val type: String,       // "chat" | "code"
    @SerializedName("title") val title: String,
    @SerializedName("last_msg") val lastMsg: String? = null,
    @SerializedName("msg_count") val msgCount: Int = 0,
    @SerializedName("created_at") val createdAt: Double,
    @SerializedName("updated_at") val updatedAt: Double,
)

data class AllSessionsList(
    @SerializedName("sessions") val sessions: List<AllSession> = emptyList(),
)

// ===== v5.4: Chat Detached Tasks =====
data class ChatStreamDetachRequest(
    @SerializedName("session_id") val sessionId: Int?,
    @SerializedName("message") val message: String,
    @SerializedName("image_url") val imageUrl: String? = null,
    @SerializedName("memory") val memory: Boolean = true,
)

data class ChatStreamDetachResponse(
    @SerializedName("task_id") val taskId: String,
    @SerializedName("session_id") val sessionId: Int,
    @SerializedName("status") val status: String,
)

data class ChatTaskStatusResponse(
    @SerializedName("task_id") val taskId: String,
    @SerializedName("status") val status: String,
)

data class ChatActiveTaskResponse(
    @SerializedName("active") val active: Boolean,
    @SerializedName("task_id") val taskId: String? = null,
    @SerializedName("status") val status: String? = null,
)
