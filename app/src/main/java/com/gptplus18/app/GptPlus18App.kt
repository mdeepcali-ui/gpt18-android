package com.gptplus18.app

import android.app.Application
import android.util.Log
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.google.firebase.FirebaseApp
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.crashlytics.FirebaseCrashlytics
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class GptPlus18App : Application(), ImageLoaderFactory {

    companion object {
        private const val TAG = "GptPlus18App"

        @JvmStatic
        lateinit var appContext: android.content.Context
            private set
    }

    override fun onCreate() {
        super.onCreate()
        appContext = applicationContext

        // ⭐ CrashReporter — يرسل الـ stack trace للسيرفر عند أي انهيار
        val _defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val t = Thread {
                    try {
                        val sw = java.io.StringWriter()
                        throwable.printStackTrace(java.io.PrintWriter(sw))
                        val trace = sw.toString().take(15000)
                        try {
                            val f = java.io.File(getExternalFilesDir(null), "crash_last.txt")
                            f.writeText(trace)
                        } catch (_: Throwable) { }
                        val version = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
                        val device = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} / Android ${android.os.Build.VERSION.RELEASE}"
                        val body = org.json.JSONObject().apply {
                            put("version", version)
                            put("device", device)
                            put("trace", trace)
                        }.toString()
                        val url = java.net.URL("https://gptplus18.com/api/crash/report")
                        val conn = url.openConnection() as java.net.HttpURLConnection
                        conn.requestMethod = "POST"
                        conn.doOutput = true
                        conn.connectTimeout = 4000
                        conn.readTimeout = 4000
                        conn.setRequestProperty("Content-Type", "application/json")
                        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                        conn.responseCode
                        conn.disconnect()
                    } catch (_: Throwable) { }
                }
                t.start()
                t.join(3500)
            } catch (_: Throwable) { }
            _defaultHandler?.uncaughtException(thread, throwable)
        }
// ═══ Firebase Init ═══
        try {
            FirebaseApp.initializeApp(this)

            // Crashlytics — تفعيل تتبع الأخطاء
            FirebaseCrashlytics.getInstance().apply {
                setCrashlyticsCollectionEnabled(!BuildConfig.DEBUG)
            }

            // Analytics — تتبع استخدام التطبيق
            FirebaseAnalytics.getInstance(this).apply {
                setAnalyticsCollectionEnabled(true)
            }

            Log.d(TAG, "✅ Firebase جاهز (Crashlytics + Analytics)")
        } catch (e: Exception) {
            Log.e(TAG, "❌ فشل تهيئة Firebase: ${e.message}")
        }
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .components {
                // دعم GIF على Android P+
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                    add(ImageDecoderDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
            }
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.25)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(100L * 1024 * 1024)
                    .build()
            }
            // ❌ لا crossfade — يكسر تشغيل GIF
            .crossfade(false)
            // ⚠️ مهم للـ GIF: Bitmap عادي بدل Hardware
            .allowHardware(false)
            .build()
    }
}
