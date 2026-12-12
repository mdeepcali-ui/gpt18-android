package com.gptplus18.app.data.repository

import android.content.Context
import android.net.Uri
import com.gptplus18.app.data.api.ApiService
import com.gptplus18.app.data.local.TokenStorage
import com.gptplus18.app.data.models.ProcessUploadRequest
import com.gptplus18.app.data.models.ProcessUploadResponse
import com.gptplus18.app.data.models.UploadTempResponse
import com.gptplus18.app.util.Result
import com.gptplus18.app.util.CountingRequestBody
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UploadRepository @Inject constructor(
    private val api: ApiService,
    private val tokenStorage: TokenStorage,
    @ApplicationContext private val context: Context,
) {
    private suspend fun bearer(): String? {
        val t = tokenStorage.getToken() ?: return null
        return "Bearer $t"
    }

    /**
     * رفع ملف مع تتبع التقدم الحقيقي
     * @param onProgress callback(progress 0f..1f)
     */
    suspend fun uploadFile(
        uri: Uri,
        mimeType: String,
        fileName: String,
        onProgress: ((Float) -> Unit)? = null,
    ): Result<UploadTempResponse> {
        val b = bearer() ?: return Result.Error("غير مصرح")
        return withContext(Dispatchers.IO) {
            try {
                val inputStream: InputStream = context.contentResolver.openInputStream(uri)
                    ?: return@withContext Result.Error("تعذر فتح الملف")
                // ⭐ نحسب الحجم من contentResolver (بدون تحميل الملف في الذاكرة)
                val totalBytes = try {
                    context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
                        ?: -1L
                } catch (_: Exception) { -1L }
                if (totalBytes > 100L * 1024 * 1024) {
                    inputStream.close()
                    return@withContext Result.Error("الملف أكبر من 100MB")
                }
                val contentLen = if (totalBytes > 0) totalBytes else 1L
                val rawBody = object : okhttp3.RequestBody() {
                    override fun contentType() = mimeType.toMediaTypeOrNull()
                    override fun contentLength(): Long = contentLen
                    override fun writeTo(sink: okio.BufferedSink) {
                        val buffer = ByteArray(8192)
                        var read: Int
                        while (inputStream.read(buffer).also { read = it } != -1) {
                            sink.write(buffer, 0, read)
                        }
                        inputStream.close()
                    }
                }
                val countingBody = CountingRequestBody(rawBody) { written, total ->
                    val p = if (total > 0) (written.toFloat() / total.toFloat()) else 0f
                    onProgress?.invoke(p.coerceIn(0f, 1f))
                }
                val part = MultipartBody.Part.createFormData("file", fileName, countingBody)

                val r = api.uploadTemp(b, part)
                if (r.isSuccessful) {
                    onProgress?.invoke(1f)
                    Result.Success(r.body()!!)
                } else Result.Error("فشل الرفع (${r.code()})")
            } catch (e: Exception) {
                Result.Error(e.message ?: "خطأ رفع")
            }
        }
    }

    suspend fun uploadFilesMulti(
        files: List<Triple<Uri, String, String>>,
        onProgress: ((Float) -> Unit)? = null,
    ): Result<List<String>> {
        val b = bearer() ?: return Result.Error("غير مصرح")
        if (files.isEmpty()) return Result.Error("لا ملفات")
        if (files.size > 10) return Result.Error("الحد الأقصى 10 ملفات")

        return withContext(Dispatchers.IO) {
            try {
                val parts = mutableListOf<MultipartBody.Part>()
                for ((uri, mime, name) in files) {
                    val inputStream: InputStream = context.contentResolver.openInputStream(uri)
                        ?: return@withContext Result.Error("تعذر فتح: " + name)
                    val bytes = inputStream.readBytes()
                    inputStream.close()
                    if (bytes.size > 100 * 1024 * 1024) {
                        return@withContext Result.Error("الملف >100MB: " + name)
                    }
                    val reqBody = bytes.toRequestBody(mime.toMediaTypeOrNull())
                    parts.add(MultipartBody.Part.createFormData("files", name, reqBody))
                }
                onProgress?.invoke(0.1f)
                val r = api.uploadTempMulti(b, parts)
                if (!r.isSuccessful) {
                    return@withContext Result.Error("فشل الرفع (" + r.code() + ")")
                }
                onProgress?.invoke(1f)
                val body = r.body()
                val ids = body?.files?.mapNotNull { it.fileId } ?: emptyList()
                if (ids.isEmpty()) {
                    val errs = body?.files?.mapNotNull { it.error }?.joinToString("; ") ?: "فشل غير معروف"
                    return@withContext Result.Error(errs)
                }
                Result.Success(ids)
            } catch (e: Exception) {
                Result.Error(e.message ?: "خطأ رفع")
            }
        }
    }

    suspend fun processUploaded(fileId: String, caption: String, sessionId: Int?): Result<ProcessUploadResponse> {
        val b = bearer() ?: return Result.Error("غير مصرح")
        return try {
            val r = api.processUploaded(b, ProcessUploadRequest(fileId = fileId, caption = caption, sessionId = sessionId))
            if (r.isSuccessful) Result.Success(r.body()!!)
            else Result.Error("فشل المعالجة (${r.code()})")
        } catch (e: Exception) {
            Result.Error(e.message ?: "خطأ")
        }
    }

    // ⭐ جديد — مرفقات متعددة (عدد مفتوح)
    suspend fun processUploadedMulti(fileIds: List<String>, caption: String, sessionId: Int?): Result<ProcessUploadResponse> {
        val b = bearer() ?: return Result.Error("غير مصرح")
        return try {
            val req = if (fileIds.size == 1) {
                ProcessUploadRequest(fileId = fileIds.first(), caption = caption, sessionId = sessionId)
            } else {
                ProcessUploadRequest(fileIds = fileIds, caption = caption, sessionId = sessionId)
            }
            val r = api.processUploaded(b, req)
            if (r.isSuccessful) Result.Success(r.body()!!)
            else Result.Error("فشل المعالجة (${r.code()})")
        } catch (e: Exception) {
            Result.Error(e.message ?: "خطأ")
        }
    }
}
