package com.gptplus18.app.data.models

import com.google.gson.annotations.SerializedName

data class UploadTempResponse(
    @SerializedName("ok") val ok: Boolean = false,
    @SerializedName("file_id") val fileId: String? = null,
    @SerializedName("name") val name: String? = null,
    @SerializedName("size") val size: Long = 0,
    @SerializedName("mime") val mime: String? = null,
    @SerializedName("is_image") val isImage: Boolean = false,
)

data class ProcessUploadRequest(
    @SerializedName("file_id") val fileId: String? = null,
    @SerializedName("file_ids") val fileIds: List<String>? = null,
    @SerializedName("caption") val caption: String = "",
    @SerializedName("session_id") val sessionId: Int? = null,
)

data class ProcessUploadMediaAction(
    @SerializedName("type") val type: String? = null,
    @SerializedName("prompt") val prompt: String? = null,
    @SerializedName("style") val style: String? = null,
    @SerializedName("target_url") val targetUrl: String? = null,
    @SerializedName("label") val label: String? = null,
)

data class ProcessUploadResponse(
    @SerializedName("session_id") val sessionId: Int? = null,
    @SerializedName("reply") val reply: String? = null,
    @SerializedName("action") val action: String? = null,
    @SerializedName("media_action") val mediaAction: ProcessUploadMediaAction? = null,
) val sessionId: Int? = null,
    @SerializedName("reply") val reply: String? = null,
    @SerializedName("action") val action: String? = null,
)

data class UploadTempMultiResponse(
    @SerializedName("ok") val ok: Boolean = false,
    @SerializedName("count") val count: Int = 0,
    @SerializedName("files") val files: List<UploadTempItem> = emptyList(),
)

data class UploadTempItem(
    @SerializedName("file_id") val fileId: String? = null,
    @SerializedName("size_mb") val sizeMb: Double? = null,
    @SerializedName("mime") val mime: String? = null,
    @SerializedName("name") val name: String? = null,
    @SerializedName("error") val error: String? = null,
)
