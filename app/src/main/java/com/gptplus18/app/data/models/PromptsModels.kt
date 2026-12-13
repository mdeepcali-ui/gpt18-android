package com.gptplus18.app.data.models

import com.google.gson.annotations.SerializedName

data class PromptItem(
    @SerializedName("key") val key: String,
    @SerializedName("category") val category: String,
    @SerializedName("title") val title: String,
    @SerializedName("description") val description: String = "",
    @SerializedName("length") val length: Int = 0,
    @SerializedName("is_modified") val isModified: Boolean = false,
    @SerializedName("updated_at") val updatedAt: Long = 0,
)

data class PromptsList(
    @SerializedName("prompts") val prompts: List<PromptItem> = emptyList(),
)

data class PromptFull(
    @SerializedName("key") val key: String,
    @SerializedName("category") val category: String,
    @SerializedName("title") val title: String,
    @SerializedName("description") val description: String = "",
    @SerializedName("current_value") val currentValue: String = "",
    @SerializedName("default_value") val defaultValue: String = "",
    @SerializedName("is_modified") val isModified: Boolean = false,
)

data class PromptUpdateRequest(
    @SerializedName("value") val value: String,
)
