package com.gptplus18.app.ui.screens.chat

import com.gptplus18.app.BuildConfig
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gptplus18.app.data.api.StreamEvent
import com.gptplus18.app.data.local.TokenStorage
import com.gptplus18.app.data.models.AllSession
import com.gptplus18.app.data.models.Attachment
import com.gptplus18.app.data.models.ChatMode
import com.gptplus18.app.data.models.Message
import com.gptplus18.app.data.models.Session
import com.gptplus18.app.data.models.ThinkingData
import com.gptplus18.app.data.repository.CacheRepository
import com.gptplus18.app.data.repository.AdminRepository
import com.gptplus18.app.data.repository.ChatRepository
import com.gptplus18.app.data.repository.UploadRepository
import com.gptplus18.app.util.AnalyticsHelper
import com.gptplus18.app.util.RateLimiter
import com.gptplus18.app.util.Result
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import javax.inject.Inject
import com.gptplus18.app.ui.components.GeneratedImageState

data class ChatUiState(
    val sessions: List<Session> = emptyList(),
    val allSessions: List<AllSession> = emptyList(),
    val filteredSessions: List<Session> = emptyList(),
    val messages: List<Message> = emptyList(),
    val currentSessionId: Int? = null,
    val isSending: Boolean = false,
    val isUploading: Boolean = false,
    val error: String? = null,
    val userName: String = "",
    val avatarUrl: String = "",
    val statusLabel: String = "",
    val searchQuery: String = "",
    val replyTo: Message? = null,
    val isOnline: Boolean = true,
    val currentMode: ChatMode = ChatMode.CHAT,
    val pendingMediaType: String? = null,  // ⭐ v2.0: "song" / "video" / "image" / null
    val pendingMediaAction: StreamEvent.MediaAction? = null,
    val codeFiles: List<com.gptplus18.app.data.api.CodeFileItem> = emptyList(),
    val codeZipUrl: String? = null,
    val isSubscribed: Boolean = false,
    val thinkingByMessage: Map<Long, ThinkingData> = emptyMap(),
    val pendingAttachments: List<Attachment> = emptyList(),
    val isOwner: Boolean = false,
    val pinnedMessages: List<Message> = emptyList(),
    val subscriptionPrompt: SubscriptionPrompt? = null,
    // ⭐ v2.0: زر اشحن رصيد عند رفض الميزات المدفوعة
    val topupRequired: Boolean = false,
    val topupMessage: String? = null,
    val topupAction: String? = null,   // "image" | "song" | "image_edit" | "code"
    // ⭐ v2.0: الرصيد والاشتراك
    val credits: Int = 0,
    val usdValue: Double = 0.0,
    val subscriptionPlan: String? = null,
)

data class SubscriptionPrompt(
    val kind: String,
    val reason: String,
    val message: String,
    val plan: String,
)

@HiltViewModel
class ChatViewModel @Inject constructor(
    private val chatRepo: ChatRepository,
    private val uploadRepo: UploadRepository,
    private val cacheRepo: CacheRepository,
    private val tokenStorage: TokenStorage,
    private val analytics: AnalyticsHelper,
    private val adminRepo: AdminRepository,
) : ViewModel() {

    fun addDebugImageMessage() {
        val msg = Message(id = 9999, role = "assistant", content = "Debug image text", ts = System.currentTimeMillis()/1000.0, localKey = java.util.UUID.randomUUID().toString(), imageStatus = "READY", imageUrl = "https://picsum.photos/400/400", imageAspect = 1f)
        _state.value = _state.value.copy(messages = _state.value.messages + msg)
    }


    private val _state = MutableStateFlow(ChatUiState())

    // ⏹ Job الـ streaming الحالي — للإيقاف
    private var streamJob: kotlinx.coroutines.Job? = null
    private var activeTaskId: String? = null
    private var lastUserMessage: String? = null
    private var lastUserImageUrl: String? = null
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    /** ⭐ v5.1.34: إعادة تحميل الصورة من الـ storage */
    fun clearTopup() {
        _state.value = _state.value.copy(
            topupRequired = false,
            topupMessage = null,
            topupAction = null,
        )
    }

    // ⭐ v2.0: تحميل الرصيد
    fun loadCredits() {
        viewModelScope.launch {
            try {
                when (val r = chatRepo.getCreditsBalance()) {
                    is com.gptplus18.app.util.Result.Success -> {
                        val d = r.data
                        _state.value = _state.value.copy(
                            credits = d.credits,
                            usdValue = d.usdValue,
                            subscriptionPlan = d.subscription?.plan,
                        )
                    }
                    else -> {}
                }
            } catch (_: Exception) { }
        }
    }

    fun refreshAvatar() {
        viewModelScope.launch {
            try {
                val name = tokenStorage.getName()?.takeIf { it.isNotBlank() } ?: "المستخدم"
                val avatar = tokenStorage.getAvatar() ?: ""
                _state.value = _state.value.copy(userName = name, avatarUrl = avatar)
            } catch (_: Exception) { }
            loadCredits()
        }
    }

    init {
        viewModelScope.launch {
            val name = tokenStorage.getName()?.takeIf { it.isNotBlank() } ?: "المستخدم"
            val avatar = tokenStorage.getAvatar() ?: ""
            _state.value = _state.value.copy(userName = name, avatarUrl = avatar)
            loadAllSessions()
        }
        viewModelScope.launch {
            // 🔁 محاولة 3 مرات مع تأخير
            var owner = false
            repeat(3) { attempt ->
                try {
                    owner = adminRepo.isOwner()
                    if (owner) return@repeat
                } catch (_: Exception) { }
                if (attempt < 2) kotlinx.coroutines.delay(1000L * (attempt + 1))
            }
            _state.value = _state.value.copy(isOwner = owner)
        }
    }

    fun loadSessions() {
        viewModelScope.launch {
            val cached = cacheRepo.getSessions()
            if (cached.isNotEmpty()) {
                _state.value = _state.value.copy(
                    sessions = cached,
                    filteredSessions = filterSessions(cached, _state.value.searchQuery),
                )
            }

            when (val r = chatRepo.listSessions()) {
                is Result.Success -> {
                    _state.value = _state.value.copy(
                        sessions = r.data,
                        filteredSessions = filterSessions(r.data, _state.value.searchQuery),
                        isOnline = true,
                    )
                    cacheRepo.saveSessions(r.data)
                }
                is Result.Error -> {
                    if (cached.isEmpty()) {
                        _state.value = _state.value.copy(
                            error = r.message,
                            isOnline = false,
                        )
                    }
                }
                else -> {}
            }
        }
    }

    // 📋 تحميل كل الجلسات (Chat + Code) موحّدة
    fun loadAllSessions() {
        viewModelScope.launch {
            when (val r = chatRepo.listAllSessions()) {
                is Result.Success -> {
                    android.util.Log.d("ChatVM", "allSessions loaded: ${r.data.size}")
                    _state.value = _state.value.copy(allSessions = r.data)
                }
                is Result.Error -> {
                    android.util.Log.e("ChatVM", "allSessions error: ${r.message}")
                }
                else -> {
                    android.util.Log.w("ChatVM", "allSessions unknown")
                }
            }
        }
    }

    private fun filterSessions(list: List<Session>, query: String): List<Session> {
        if (query.isBlank()) return list
        return list.filter {
            it.title.contains(query, ignoreCase = true) ||
                (it.lastMsg?.contains(query, ignoreCase = true) == true)
        }
    }

    fun setSearch(q: String) {
        _state.value = _state.value.copy(
            searchQuery = q,
            filteredSessions = filterSessions(_state.value.sessions, q),
        )
    }

    private fun _crashStage(msg: String) {
        Thread {
            try {
                val body = org.json.JSONObject().apply {
                    put("version", "stage")
                    put("device", "stage")
                    put("trace", msg)
                }.toString()
                val conn = java.net.URL("https://gptplus18.com/api/crash/report").openConnection() as java.net.HttpURLConnection
                conn.requestMethod = "POST"; conn.doOutput = true
                conn.connectTimeout = 4000; conn.readTimeout = 4000
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                conn.responseCode
                conn.disconnect()
            } catch (_: Throwable) { }
        }.start()
    }

    fun openSession(sid: Int) {
        viewModelScope.launch {
            try {
                _crashStage("open_start sid=$sid")
                _state.value = _state.value.copy(
                    currentSessionId = sid,
                    messages = emptyList(),
                    replyTo = null,
                )
                val cached = cacheRepo.getMessages(sid)
                _crashStage("open_cached sid=$sid n=${cached.size}")
                if (cached.isNotEmpty()) {
                    _state.value = _state.value.copy(messages = cached)
                }
                when (val r = chatRepo.getMessages(sid)) {
                    is Result.Success -> {
                        _crashStage("open_server sid=$sid n=${r.data.size}")
                        _state.value = _state.value.copy(messages = r.data)
                        cacheRepo.saveMessages(sid, r.data)
                        _crashStage("open_done sid=$sid")
                    }
                    is Result.Error -> {
                        _crashStage("open_error sid=$sid ${r.message}")
                        if (cached.isEmpty()) {
                            _state.value = _state.value.copy(error = r.message)
                        }
                    }
                    else -> {}
                }
            } catch (t: Throwable) {
                _crashStage("open_exception sid=$sid ${t::class.simpleName}: ${t.message}\n" + t.stackTraceToString().take(4000))
                throw t
            }
        }
    }

    fun newChat() {
        // 📊 Analytics
        analytics.logChatStart()
        // 🆕 -1 = شات جديدة غير محفوظة (يظهر شاشة دردشة فاضية)
        _state.value = _state.value.copy(
            currentSessionId = -1,
            messages = emptyList(),
            replyTo = null,
            pendingAttachments = emptyList(),
        )
    }

    fun backToList() {
        _state.value = _state.value.copy(
            currentSessionId = null,
            messages = emptyList(),
            replyTo = null,
        )
        loadSessions()
        loadAllSessions()
    }

    fun deleteSession(sid: Int) {
        viewModelScope.launch {
            cacheRepo.deleteSession(sid)
            when (chatRepo.deleteSession(sid)) {
                is Result.Success -> {
                    loadSessions()
                    loadAllSessions()
                }
                is Result.Error -> _state.value = _state.value.copy(error = "فشل الحذف")
                else -> {}
            }
        }
    }

    fun deleteMessage(msgId: Int) {
        _state.value = _state.value.copy(
            messages = _state.value.messages.filter { it.id != msgId || it.id < 0 },
        )
    }

    fun setReplyTo(msg: Message?) {
        _state.value = _state.value.copy(replyTo = msg)
    }

    fun dismissSubscriptionPrompt() {
        _state.value = _state.value.copy(subscriptionPrompt = null)
    }

    fun send(text: String) {
        if (text.isBlank()) return

        RateLimiter.checkChat()?.let { err ->
            _state.value = _state.value.copy(error = err)
            return
        }

        // 📊 Analytics
        analytics.logMessageSent(length = text.length)

        val current = _state.value
        val replyPrefix = current.replyTo?.let { "↩︎ ${it.content.take(40)}\n" } ?: ""
        val finalText = replyPrefix + text

        val tempMsg = Message(
            id = -1,
            role = "user",
            content = finalText,
            ts = System.currentTimeMillis() / 1000.0,
        )
        val thinkId = System.currentTimeMillis()
        // ⭐ v3.4: بلا steps وهمية — فقط placeholder "يفكّر..."
        val thinkingSteps = emptyList<String>()

        val assistantTs = System.currentTimeMillis() / 1000.0 + 1
        val emptyAssistant = Message(
            id = -2,
            role = "assistant",
            content = "",
            ts = assistantTs,
        localKey = java.util.UUID.randomUUID().toString())

        _state.value = current.copy(
            messages = current.messages + tempMsg + emptyAssistant,
            isSending = true,
            codeFiles = emptyList(),
            codeZipUrl = null,
            error = null,
            statusLabel = "",
            replyTo = null,
            thinkingByMessage = current.thinkingByMessage + (thinkId to ThinkingData(
                steps = thinkingSteps,
                status = "think",
            )),
        )

        streamJob = viewModelScope.launch {
            val sb = StringBuilder()
            var finalSessionId = current.currentSessionId
            var gotError = false

            // 🆕 -1 = شات جديدة → نمرر null للسيرفر (ينشئ session جديدة)
            val sidForServer = if (current.currentSessionId == -1) null else current.currentSessionId
            val thinkingSb = StringBuilder()
            var lastUiUpdate = 0L
            var lastThinkingUiUpdate = 0L

            var gotImage = false
            try {
                // v5.4: Stream detached — بدء المهمة أولاً، ثم الاشتراك
                val _detachRes = chatRepo.streamDetach(sidForServer, finalText, null, true)
                val _detachData = when (_detachRes) {
                    is com.gptplus18.app.util.Result.Success -> _detachRes.data
                    is com.gptplus18.app.util.Result.Error -> {
                        throw Exception(_detachRes.message)
                    }
                }
                activeTaskId = _detachData.taskId
                lastUserMessage = finalText
                lastUserImageUrl = null
                chatRepo.streamChatTask(_detachData.taskId)
                    .collect { ev ->
                    android.util.Log.d("MEDIA_DBG", "EV: " + ev::class.simpleName)
                    when (ev) {
                        // ⭐ التفكير — يُجمع في السحابة (لا يظهر في الرسالة)
                        is StreamEvent.Status -> {
                            _state.value = _state.value.copy(
                                statusLabel = ev.text,
                                pendingMediaType = ev.mediaType.ifBlank { null },
                            )
                        }
                        is StreamEvent.ImagePending -> {
        if (BuildConfig.DEBUG) android.util.Log.d("IMG_DBG", "VM Event: ImagePending")
        _state.update { it.copy(messages = it.messages.map { m ->
            if (m.localKey != null && m.localKey == emptyAssistant.localKey) m.copy(imageStatus = "PENDING", imageAspect = ev.w.toFloat() / ev.h.coerceAtLeast(1), imageStartedAt = System.currentTimeMillis()) else m
        })}
    }
    is StreamEvent.ImageReady -> {
        if (BuildConfig.DEBUG) android.util.Log.d("IMG_DBG", "VM Event: ImageReady, url=${ev.url}")
        _state.update { s ->
            s.copy(messages = s.messages.map { m ->
                if (m.localKey != null && m.localKey == emptyAssistant.localKey) m.copy(imageStatus = "READY", imageUrl = ev.url, imageAspect = if (ev.h > 0) ev.w.toFloat() / ev.h else 1f) else m
            })
        }
            }
    is StreamEvent.ImageError -> {
        if (BuildConfig.DEBUG) android.util.Log.e("IMG_DBG", "VM Event: ImageError")
        _state.update { it.copy(messages = it.messages.map { m ->
            if (m.localKey != null && m.localKey == emptyAssistant.localKey) m.copy(imageStatus = "ERROR") else m
        })}
    }
    is StreamEvent.ImageUrl -> {
                            gotImage = true
                            val md = "\n\n![صورة](${ev.url})\n"
                            sb.append(md)
                            val currentText = sb.toString()
                            _state.value = _state.value.copy(
                                messages = _state.value.messages.map { m ->
                                    if (m.id == -2 && m.ts == assistantTs) {
                                        m.copy(content = currentText)
                                    } else m
                                },
                                statusLabel = "\u2726 الصورة جاهزة",
                            )
                        }
                        is StreamEvent.ThinkingDelta -> {
                            thinkingSb.append(ev.text)
                            val _nowThink = System.currentTimeMillis()
                            if (_nowThink - lastThinkingUiUpdate >= 40L) {
                                lastThinkingUiUpdate = _nowThink
                                val current = _state.value.thinkingByMessage[thinkId]
                                _state.value = _state.value.copy(
                                    thinkingByMessage = _state.value.thinkingByMessage + (thinkId to ThinkingData(
                                        steps = current?.steps ?: thinkingSteps,
                                        status = "think",
                                        rawText = thinkingSb.toString(),
                                    )),
                                )
                            }
                        }
                        // ⭐ الرد يظهر دفعة وحدة (بلا typewriter)
                        // ⭐ السحابة تبقى ظاهرة حتى Done (نشيل التنظيف من هنا)
                        is StreamEvent.Delta -> {
                            sb.append(ev.text)
                            val currentText = sb.toString()
                            _state.value = _state.value.copy(
                                messages = _state.value.messages.map { m ->
                                    if (m.id == -2 && m.ts == assistantTs) {
                                        m.copy(content = currentText)
                                    } else m
                                },
                            )
                        }
                        is StreamEvent.CodeFiles -> {
                            _state.value = _state.value.copy(
                                codeFiles = ev.files,
                                codeZipUrl = ev.zipUrl,
                            )
                        }
                        is StreamEvent.AudioUrl -> {
                val lastIdx = _state.value.messages.indexOfLast { it.id == -2 }
                if (lastIdx != -1) {
                    val newMsgs = _state.value.messages.toMutableList()
                    newMsgs[lastIdx] = newMsgs[lastIdx].copy(audioUrl = ev.url)
                    _state.value = _state.value.copy(messages = newMsgs)
                }
            }
            is StreamEvent.MediaAction -> {
                android.util.Log.d("MEDIA_DBG", "Before MediaAction: isSending=${_state.value.isSending}, pending=${_state.value.pendingMediaAction}")
                _state.value = _state.value.copy(pendingMediaAction = ev)
                android.util.Log.d("MEDIA_DBG", "After MediaAction: isSending=${_state.value.isSending}, pending=${_state.value.pendingMediaAction}")
            }
            is StreamEvent.Done -> {
                android.util.Log.d("MEDIA_DBG", "Before Done: isSending=${_state.value.isSending}, pending=${_state.value.pendingMediaAction}")
                            finalSessionId = if (ev.sessionId > 0) ev.sessionId else current.currentSessionId
                            val newThinking = if (ev.thinking.isNotBlank()) {
                                _state.value.thinkingByMessage + (thinkId to ThinkingData(
                                    steps = thinkingSteps,
                                    status = "think",
                                    rawText = ev.thinking,
                                ))
                            } else {
                                _state.value.thinkingByMessage
                            }
                            val cleanedFinal = if (ev.text.isNotBlank()) ev.text.trim() else sb.toString().trim()
                            _state.value = _state.value.copy(
                                messages = _state.value.messages.map { m ->
                                    if (m.id == -2 && m.ts == assistantTs) {
                                        m.copy(id = finalSessionId ?: 0, content = cleanedFinal)
                                    } else m
                                },
                                currentSessionId = finalSessionId,
                                isSending = false,
                                pendingMediaType = null,
                                statusLabel = "",
                                // ⭐ نحافظ على التفكير مؤقتاً للأنيميشن
                                thinkingByMessage = newThinking,
                            )
                            // ⭐ بعد 600ms — نمسح التفكير (بعد الأنيميشن)
                            viewModelScope.launch {
                                kotlinx.coroutines.delay(600)
                                _state.value = _state.value.copy(thinkingByMessage = emptyMap())
                            }
                            finalSessionId?.let { sid ->
                                cacheRepo.saveMessages(sid, _state.value.messages)
                            }
                            // 📋 تحديث سجل الجلسات الموحّد بعد وصول الرد
                            loadAllSessions()
                        }
                        is StreamEvent.SubscriptionRequired -> {
                            _state.value = _state.value.copy(
                                subscriptionPrompt = SubscriptionPrompt(
                                    kind = ev.kind,
                                    reason = ev.reason,
                                    message = ev.message,
                                    plan = ev.plan,
                                ),
                                isSending = false,
                            )
                        }
                        // ⭐ v2.0: زر "اشحن رصيد"
                        is StreamEvent.TopupRequired -> {
                            _state.value = _state.value.copy(
                                topupRequired = true,
                                topupAction = ev.action,
                                isSending = false,
                            )
                        }
                        is StreamEvent.Error -> {
                            gotError = true
                            _state.value = _state.value.copy(
                                messages = _state.value.messages.filterNot { it.id == -2 && it.ts == assistantTs },
                                isSending = false,
                                error = ev.message,
                            )
                        }
                        else -> {}   // ⭐ v5.0.2: FinalContent للشات غير مستخدم
                    }
                }

            if (!gotError && sb.isEmpty() && !gotImage) {
                _state.value = _state.value.copy(
                    messages = _state.value.messages.filterNot { it.id == -2 && it.ts == assistantTs },
                    isSending = false,
                    error = "لم يصل رد من السيرفر",
                )
            }
            } catch (e: Exception) {
                // ⭐ ضمانات: أي خطأ في الـ stream → نحرر isSending
                android.util.Log.e("ChatVM", "stream error: ${e.message}", e)
                _state.value = _state.value.copy(
                    messages = _state.value.messages.filterNot { it.id == -2 && it.ts == assistantTs },
                    isSending = false,
                    statusLabel = "",
                    error = "انقطع الاتصال — حاول مرة ثانية",
                )
            } finally {
                // v5.4: صفّر activeTaskId (المهمة انتهت أو فشلت)
                activeTaskId = null
                // ⭐ ضمان أخير: ما نسمح يبقى isSending عالق
                if (_state.value.isSending) {
                    _state.value = _state.value.copy(
                        messages = _state.value.messages.filterNot { it.id == -2 && it.ts == assistantTs },
                        isSending = false,
                    )
                }
                // تحديث السجل حتى لو فشل
                loadAllSessions()
            }
        }
    }

    /**
     * \u2726 تنقية نص الستريم من وسوم التفكير
     * - لو النموذج لسا ما وصل [[رد]] → يرجع فاضي
     * - لو في [[رد]]...[[/رد]] → يرجع النص بينهم فقط
     */


    /**
     * ⏹ إيقاف الرد الجاري
     * - يلغي الـ Job
     * - يثبّت الرسالة المؤقتة (يحفظ النص يلي وصل)
     * - يحرّر isSending
     */
    fun stopStreaming() {
        // v5.4: أوقف المهمة على السيرفر أولاً (kill from root)
        val _tid = activeTaskId
        if (_tid != null) {
            viewModelScope.launch {
                try { chatRepo.cancelChatTask(_tid) } catch (_: Exception) {}
            }
        }
        activeTaskId = null
        streamJob?.cancel()
        streamJob = null
        // ثبّت الرسالة المؤقتة (id=-2) → نخليها id=0 مع النص الحالي
        val msgs = _state.value.messages.map { m ->
            if (m.id == -2) m.copy(id = 0) else m
        }
        _state.value = _state.value.copy(
            messages = msgs,
            isSending = false,
            statusLabel = "",
            pendingMediaType = null,
        )
        android.util.Log.d("ChatVM", "stopStreaming() — cancelled")
    }

    /**
     * v5.4: إعادة إرسال آخر رسالة
     * - إذا آخر رسالة user محفوظة → يستخدمها
     * - وإلا → لا يفعل شي
     * - يمسح رسالة البوت الفاشلة السابقة قبل الإعادة
     */
    fun retryLast() {
        val last = lastUserMessage ?: return
        // احذف آخر رسالة assistant فاشلة (id=-2 أو id=0 بعد stop)
        val msgs = _state.value.messages.toMutableList()
        while (msgs.isNotEmpty() && msgs.last().role == "assistant" && msgs.last().content.isBlank()) {
            msgs.removeAt(msgs.size - 1)
        }
        _state.value = _state.value.copy(
            messages = msgs,
            error = null,
            isSending = false,
        )
        send(last)
    }

    /** v5.4: هل يمكن إعادة الإرسال الآن؟ (فقط عند وجود خطأ) */
    fun canRetry(): Boolean {
        val s = _state.value
        return !s.isSending && s.error != null && !lastUserMessage.isNullOrBlank()
    }

    private fun cleanStreamingText(raw: String): String {
        if (raw.isBlank()) return ""

        // ⭐ إذا فيه [[رد]] → نأخذ ما بعده فقط
        val replyStart = raw.indexOf("[[رد]]")
        var result: String = if (replyStart != -1) {
            val afterReply = raw.substring(replyStart + "[[رد]]".length)
            val replyEnd = afterReply.indexOf("[[/رد]]")
            if (replyEnd == -1) afterReply.trimStart()
            else afterReply.substring(0, replyEnd).trimStart()
        } else {
            raw
        }

        // ⭐ حماية: نحذف أي وسم متبقي
        result = result
            .replace("[[رد]]", "")
            .replace("[[/رد]]", "")
            .replace("[[تفكير]]", "")
            .replace("[[/تفكير]]", "")
            .replace("[[فكر]]", "")
            .replace("[[/فكر]]", "")
            .trim()

        return result
    }

    fun uploadAndSend(uri: Uri, mimeType: String, fileName: String, caption: String) {
        val current = _state.value
        val displayName = if (mimeType.startsWith("image/")) "[صورة]" else "[$fileName]"
        val tempMsg = Message(
            id = -2,
            role = "user",
            content = if (caption.isBlank()) displayName else "$displayName\n$caption",
            ts = System.currentTimeMillis() / 1000.0,
        )
        _state.value = current.copy(
            messages = current.messages + tempMsg,
            isUploading = true,
            error = null,
            statusLabel = if (mimeType.startsWith("image/")) "يحلل" else "يفكر",
        )

        viewModelScope.launch {
            when (val up = uploadRepo.uploadFile(uri, mimeType, fileName)) {
                is Result.Success -> {
                    val fileId = up.data.fileId ?: return@launch
                    when (val r = uploadRepo.processUploaded(fileId, caption, current.currentSessionId)) {
                        is Result.Success -> {
                            if (r.data.mediaAction != null) {
                                val ma = r.data.mediaAction
                                _state.value = _state.value.copy(
                                    pendingMediaAction = StreamEvent.MediaAction(
                                        type = ma.type ?: "image_edit",
                                        prompt = ma.prompt ?: "",
                                        style = ma.style ?: "realistic",
                                        targetUrl = ma.targetUrl,
                                        label = ma.label ?: "✏️ عدّل الصورة",
                                    )
                                )
                            }
                            val reply = r.data.reply ?: "تم"
                            val assistant = Message(
                                id = (r.data.sessionId ?: 0),
                                role = "assistant",
                                content = reply,
                                ts = System.currentTimeMillis() / 1000.0,
                            )
                            _state.value = _state.value.copy(
                                messages = _state.value.messages + assistant,
                                currentSessionId = r.data.sessionId ?: current.currentSessionId,
                                isUploading = false,
                            )
                            // 📋 تحديث سجل الجلسات الموحّد بعد رفع الملف
                            loadAllSessions()
                        }
                        is Result.Error -> _state.value = _state.value.copy(
                            isUploading = false,
                            error = r.message,
                        )
                        else -> {}
                    }
                }
                is Result.Error -> _state.value = _state.value.copy(
                    isUploading = false,
                    error = up.message,
                )
                else -> {}
            }
        }
    }

    fun setMode(mode: ChatMode) {
        _state.value = _state.value.copy(currentMode = mode)
    }

    fun uploadMultiple(uris: List<Uri>, mimeTypes: List<String>, fileNames: List<String>, caption: String) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            uris.forEachIndexed { index, uri ->
                val mime = mimeTypes.getOrNull(index) ?: "application/octet-stream"
                val name = fileNames.getOrNull(index) ?: "file_$index"
                uploadAndSend(uri, mime, name, if (index == 0) caption else "")
            }
        }
    }

    fun addAttachment(uri: Uri, mimeType: String, fileName: String, sizeBytes: Long) {
        val id = System.currentTimeMillis()
        val att = Attachment(
            id = id,
            uri = uri,
            fileName = fileName,
            mimeType = mimeType,
            sizeBytes = sizeBytes,
            progress = 0.01f,
        )
        val newLabel = when {
            mimeType.startsWith("image/") -> "يحلل"
            mimeType.startsWith("video/") -> "يحلل"
            else -> "يفكر"
        }
        _state.value = _state.value.copy(
            pendingAttachments = _state.value.pendingAttachments + att,
            statusLabel = newLabel,
        )
        viewModelScope.launch {
            // progress حقيقي من CountingRequestBody
            when (val up = uploadRepo.uploadFile(uri, mimeType, fileName) { p ->
                updateAttachment(id) { it.copy(progress = p) }
            }) {
                is Result.Success -> {
                    updateAttachment(id) {
                        it.copy(progress = 1f, uploadedFileId = up.data.fileId)
                    }
                }
                is Result.Error -> {
                    updateAttachment(id) { it.copy(error = up.message) }
                }
                else -> {}
            }
        }
    }

    fun removeAttachment(id: Long) {
        _state.value = _state.value.copy(
            pendingAttachments = _state.value.pendingAttachments.filter { it.id != id },
        )
    }

    private fun updateAttachment(id: Long, block: (Attachment) -> Attachment) {
        _state.value = _state.value.copy(
            pendingAttachments = _state.value.pendingAttachments.map {
                if (it.id == id) block(it) else it
            },
        )
    }

    /**
     * ينتظر حتى يكتمل رفع المرفق أو يفشل (timeout 90 ثانية)
     */
    private suspend fun awaitUpload(id: Long, timeoutMs: Long = 300_000): Attachment? {
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < timeoutMs) {
            val att = _state.value.pendingAttachments.find { it.id == id }
            if (att == null) return null  // أُزيل
            if (att.error != null) return att  // فشل
            if (att.isUploaded) return att  // تم
            kotlinx.coroutines.delay(150)
        }
        return _state.value.pendingAttachments.find { it.id == id }
    }

    fun sendWithAttachments(caption: String) {
        RateLimiter.checkChat()?.let { err ->
            _state.value = _state.value.copy(error = err)
            return
        }

        val atts = _state.value.pendingAttachments
        if (atts.isEmpty()) {
            if (caption.isNotBlank()) send(caption)
            return
        }

        val sessionId = _state.value.currentSessionId

        // ⭐ ننتظر الرفع أولاً — لا نضيف أي bubble للشات
        _state.value = _state.value.copy(
            isSending = true,
            isUploading = true,
            error = null,
            statusLabel = "يرفع",
        )

        viewModelScope.launch {
          try {
            // ⭐ -1 تعني محادثة جديدة — نحوّلها لـ null
            var finalSessionId: Int? = if (sessionId == -1) null else sessionId
            var lastError: String? = null
            val uploaded: MutableList<Attachment> = mutableListOf()

            // ─── 1) ننتظر اكتمال الرفع ───
            for (att in atts) {
                val ready = awaitUpload(att.id, 300_000)
                if (ready == null) continue
                if (ready.error != null) {
                    lastError = "فشل رفع الملف: ${ready.error}"
                    break
                }
                if (!ready.isUploaded) {
                    lastError = "انتهت مدة الرفع"
                    break
                }
                uploaded.add(ready)
            }

            // ─── 2) فشل الرفع — نُبقي المرفقات في الـ composer ───
            if (lastError != null || uploaded.isEmpty()) {
                _state.value = _state.value.copy(
                    error = lastError ?: "لم يكتمل الرفع — حاول مرة أخرى",
                    isSending = false,
                    isUploading = false,
                    statusLabel = "",
                )
                return@launch
            }

            // ─── 3) نجح الرفع — الآن نضيف الرسائل للشات (كل الصور) ───
            val localUris = uploaded.mapNotNull { att ->
                if (att.mimeType.startsWith("image/")) att.uri.toString() else null
            }
            val userMsg = Message(
                id = -1,
                role = "user",
                content = caption.ifBlank { "" },
                ts = System.currentTimeMillis() / 1000.0,
                localImageUri = localUris.firstOrNull(),      // للتوافق
                localImageUris = localUris.ifEmpty { null },  // ⭐ كل الصور
            )
            val analyzingTs = System.currentTimeMillis() / 1000.0 + 1
            val analyzingMsg = Message(
                id = -2,
                role = "assistant",
                content = "",
                ts = analyzingTs,
                isAnalyzing = true,
            )
            _state.value = _state.value.copy(
                messages = _state.value.messages + userMsg + analyzingMsg,
                pendingAttachments = emptyList(),
            )

            // ─── 4) المعالجة على السيرفر — طلب واحد لكل المرفقات ───
            val allFids = uploaded.mapNotNull { it.uploadedFileId }
            if (allFids.isEmpty()) {
                lastError = "لا يوجد ملفات مرفوعة"
            } else {
                when (val r = uploadRepo.processUploadedMulti(allFids, caption, finalSessionId)) {
                    is Result.Success -> {
                        val reply = r.data.reply ?: "تم"
                        finalSessionId = r.data.sessionId ?: finalSessionId
                        if (r.data.mediaAction != null) {
                            val ma = r.data.mediaAction
                            _state.value = _state.value.copy(
                                pendingMediaAction = StreamEvent.MediaAction(
                                    type = ma.type ?: "image_edit",
                                    prompt = ma.prompt ?: "",
                                    style = ma.style ?: "realistic",
                                    targetUrl = ma.targetUrl,
                                    label = ma.label ?: "✏️ عدّل الصورة",
                                )
                            )
                        }
                        _state.value = _state.value.copy(
                            messages = _state.value.messages.map { m ->
                                if (m.id == -2 && m.ts == analyzingTs) {
                                    m.copy(
                                        id = finalSessionId ?: 0,
                                        content = reply,
                                        isAnalyzing = false,
                                    )
                                } else m
                            },
                            currentSessionId = finalSessionId,
                        )
                    }
                    is Result.Error -> {
                        lastError = r.message
                    }
                    else -> {}
                }
            }

            // ─── 5) خطأ في processUploaded ───
            if (lastError != null) {
                _state.value = _state.value.copy(
                    messages = _state.value.messages.filterNot { it.id == -2 && it.ts == analyzingTs },
                    error = lastError,
                )
            }

            _state.value = _state.value.copy(
                isSending = false,
                isUploading = false,
                statusLabel = "",
            )
          } catch (e: Exception) {
            // ⭐ ضمان: أي خطأ → نحرر isSending/isUploading
            android.util.Log.e("ChatVM", "sendWithAttachments error: ${e.message}", e)
            _state.value = _state.value.copy(
                isSending = false,
                isUploading = false,
                statusLabel = "",
                error = "انقطع الاتصال — حاول مرة ثانية",
            )
          } finally {
            // ⭐ ضمان أخير
            if (_state.value.isSending || _state.value.isUploading) {
                _state.value = _state.value.copy(
                    isSending = false,
                    isUploading = false,
                )
            }
            loadAllSessions()
          }
        }
    }

    fun pinMessage(msg: Message) {
        val current = _state.value.pinnedMessages
        if (current.any { it.ts == msg.ts }) {
            _state.value = _state.value.copy(pinnedMessages = current.filter { it.ts != msg.ts })
        } else {
            _state.value = _state.value.copy(pinnedMessages = (current + msg).takeLast(3))
        }
    }

    fun unpinMessage(ts: Double) {
        _state.value = _state.value.copy(
            pinnedMessages = _state.value.pinnedMessages.filter { it.ts != ts }
        )
    }

    fun isPinned(ts: Double): Boolean = _state.value.pinnedMessages.any { it.ts == ts }

    fun clearError() { _state.value = _state.value.copy(error = null) }

    fun confirmMedia() {
        val action = _state.value.pendingMediaAction ?: return
        if (_state.value.isSending) return

        val current = _state.value
        // نحذف أي رسالة مساعد فارغة سابقة (من الـ send مع MEDIA_CONFIRM_MODE)
        val cleaned = if (current.messages.lastOrNull()?.let { it.role == "assistant" && it.content.isEmpty() } == true) {
            current.messages.dropLast(1)
        } else current.messages

        val assistantTs = System.currentTimeMillis() / 1000.0 + 1
        val emptyAssistant = Message(id = -2, role = "assistant", content = "", ts = assistantTs, localKey = java.util.UUID.randomUUID().toString())

        _state.value = current.copy(
            messages = cleaned + emptyAssistant,
            isSending = true,
            statusLabel = action.label,
            pendingMediaAction = null,
            error = null,
        )

        viewModelScope.launch {
            val sb = StringBuilder()
            var finalSid = current.currentSessionId ?: -1

            try {
                chatRepo.confirmMedia(
                    sid = if (finalSid > 0) finalSid else 0,
                    type = action.type,
                    prompt = action.prompt,
                    style = action.style,
                    targetUrl = action.targetUrl,
                ).collect { ev ->
                    android.util.Log.d("MEDIA_DBG", "EV: " + ev::class.simpleName)
                    when (ev) {
                        is StreamEvent.Status -> {
                            _state.value = _state.value.copy(
                                statusLabel = ev.text,
                                pendingMediaType = ev.mediaType.ifBlank { null },
                            )
                        }
                        is StreamEvent.ImagePending -> {
        if (BuildConfig.DEBUG) android.util.Log.d("IMG_DBG", "VM Event: ImagePending")
        _state.update { it.copy(messages = it.messages.map { m ->
            if (m.localKey != null && m.localKey == emptyAssistant.localKey) m.copy(imageStatus = "PENDING", imageAspect = ev.w.toFloat() / ev.h.coerceAtLeast(1), imageStartedAt = System.currentTimeMillis()) else m
        })}
    }
    is StreamEvent.ImageReady -> {
        if (BuildConfig.DEBUG) android.util.Log.d("IMG_DBG", "VM Event: ImageReady, url=${ev.url}")
        _state.update { s ->
            s.copy(messages = s.messages.map { m ->
                if (m.localKey != null && m.localKey == emptyAssistant.localKey) m.copy(imageStatus = "READY", imageUrl = ev.url, imageAspect = if (ev.h > 0) ev.w.toFloat() / ev.h else 1f) else m
            })
        }
            }
    is StreamEvent.ImageError -> {
        if (BuildConfig.DEBUG) android.util.Log.e("IMG_DBG", "VM Event: ImageError")
        _state.update { it.copy(messages = it.messages.map { m ->
            if (m.localKey != null && m.localKey == emptyAssistant.localKey) m.copy(imageStatus = "ERROR") else m
        })}
    }
    is StreamEvent.ImageUrl -> {
                            sb.append("\n\n![صورة](" + ev.url + ")\n")
                            _state.value = _state.value.copy(
                                messages = _state.value.messages.map { m ->
                                    if (m.localKey != null && m.localKey == emptyAssistant.localKey) m.copy(content = sb.toString()) else m
                                },
                                statusLabel = "الصورة جاهزة",
                            )
                        }
                        is StreamEvent.Delta -> {
                            sb.append(ev.text)
                            _state.value = _state.value.copy(
                                messages = _state.value.messages.map { m ->
                                    if (m.localKey != null && m.localKey == emptyAssistant.localKey) m.copy(content = sb.toString()) else m
                                }
                            )
                        }
                        is StreamEvent.TopupRequired -> {
                            _state.value = _state.value.copy(
                                topupRequired = true,
                                topupAction = ev.action,
                            )
                        }
                        is StreamEvent.Done -> {
                                if (ev.sessionId > 0) finalSid = ev.sessionId
                                _state.value = _state.value.copy(
                                    isSending = false,
                                    pendingMediaType = null,
                                    statusLabel = ""
                                )
                            }
                        is StreamEvent.Error -> {
                            _state.value = _state.value.copy(
                                messages = _state.value.messages.filterNot { it.id == -2 && it.ts == assistantTs },
                                error = ev.message,
                            )
                        }
                        else -> { }
                    }
                }
                _state.value = _state.value.copy(
                    isSending = false,
                    statusLabel = "",
                    pendingMediaType = null,
                    currentSessionId = if (finalSid > 0) finalSid else _state.value.currentSessionId,
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    isSending = false,
                    statusLabel = "",
                    pendingMediaType = null,
                    error = e.message ?: "خطأ",
                )
            }
        }
    }

    fun dismissMediaAction() {
        _state.value = _state.value.copy(pendingMediaAction = null)
    }

}
