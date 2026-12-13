package com.gptplus18.app.data.repository

import com.gptplus18.app.data.api.ApiService
import com.gptplus18.app.data.local.TokenStorage
import com.gptplus18.app.data.models.*
import com.gptplus18.app.util.Result
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PromptsRepository @Inject constructor(
    private val api: ApiService,
    private val tokenStorage: TokenStorage,
) {
    private suspend fun bearer(): String? {
        val t = tokenStorage.getToken() ?: return null
        return "Bearer $t"
    }

    suspend fun listPrompts(): Result<List<PromptItem>> {
        val b = bearer() ?: return Result.Error("غير مصرح")
        return try {
            val r = api.promptsList(b)
            if (r.isSuccessful) Result.Success(r.body()?.prompts ?: emptyList())
            else Result.Error("فشل التحميل (${r.code()})")
        } catch (e: Exception) {
            Result.Error(e.message ?: "خطأ")
        }
    }

    suspend fun getPrompt(key: String): Result<PromptFull> {
        val b = bearer() ?: return Result.Error("غير مصرح")
        return try {
            val r = api.promptGet(b, key)
            val body = r.body()
            if (r.isSuccessful && body != null) Result.Success(body)
            else Result.Error("فشل التحميل (${r.code()})")
        } catch (e: Exception) {
            Result.Error(e.message ?: "خطأ")
        }
    }

    suspend fun updatePrompt(key: String, value: String): Result<Unit> {
        val b = bearer() ?: return Result.Error("غير مصرح")
        return try {
            val r = api.promptUpdate(b, key, PromptUpdateRequest(value))
            if (r.isSuccessful) Result.Success(Unit)
            else Result.Error("فشل الحفظ (${r.code()})")
        } catch (e: Exception) {
            Result.Error(e.message ?: "خطأ")
        }
    }

    suspend fun resetPrompt(key: String): Result<PromptFull> {
        val b = bearer() ?: return Result.Error("غير مصرح")
        return try {
            val r = api.promptReset(b, key)
            val body = r.body()
            if (r.isSuccessful && body != null) Result.Success(body)
            else Result.Error("فشل الاسترجاع (${r.code()})")
        } catch (e: Exception) {
            Result.Error(e.message ?: "خطأ")
        }
    }
}
