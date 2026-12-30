package com.nabd

import android.Manifest
import android.app.Application
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.KeyEvent
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

enum class Phase(val label: String) { IDLE("جاهز"), LISTENING("أسمعك"), WORKING("ينفّذ"), PLAYING("يلعب"), PAUSED("أوقف"), ERROR("تعذّر") }
data class Status(val phase: Phase = Phase.IDLE, val note: String = "قل ما تريد", val link: String = "محلي")
data class Turn(val said: String, val reply: String, val source: String, val millis: Long)

/** Single source of truth shared by the app, the companion card and the overlay. */
object Hub {
    val status = MutableStateFlow(Status())
    val level = MutableStateFlow(0f)
    val history = MutableStateFlow(emptyList<Turn>())
}

class Prefs(c: Context) {
    private val p = c.getSharedPreferences("nabd", Context.MODE_PRIVATE)
    private val secretKeys = setOf("claude", "gemini", "eleven")
    private val alias = "nabd.api-keys.aes"

    operator fun get(k: String, d: String = ""): String {
        val stored = p.getString(k, null) ?: return d
        if (k !in secretKeys) return stored.ifBlank { d }
        if (!stored.startsWith("enc:")) {
            // Migrate credentials saved by older Nabd builds to encrypted storage.
            set(k, stored)
            return stored
        }
        return runCatching {
            val parts = stored.removePrefix("enc:").split(":", limit = 2)
            val iv = android.util.Base64.decode(parts[0], android.util.Base64.NO_WRAP)
            val bytes = android.util.Base64.decode(parts[1], android.util.Base64.NO_WRAP)
            val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(javax.crypto.Cipher.DECRYPT_MODE, secretKey(), javax.crypto.spec.GCMParameterSpec(128, iv))
            String(cipher.doFinal(bytes), Charsets.UTF_8)
        }.getOrDefault("").ifBlank { d }
    }

    operator fun set(k: String, v: String) {
        val value = if (k in secretKeys && v.isNotBlank()) runCatching {
            val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, secretKey())
            val iv = android.util.Base64.encodeToString(cipher.iv, android.util.Base64.NO_WRAP)
            val encrypted = android.util.Base64.encodeToString(cipher.doFinal(v.trim().toByteArray(Charsets.UTF_8)), android.util.Base64.NO_WRAP)
            "enc:$iv:$encrypted"
        }.getOrElse { return } else v.trim()
        p.edit().putString(k, value).apply()
    }

    private fun secretKey(): javax.crypto.SecretKey {
        val store = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? javax.crypto.SecretKey)?.let { return it }
        val generator = javax.crypto.KeyGenerator.getInstance("AES", "AndroidKeyStore")
        generator.init(android.security.keystore.KeyGenParameterSpec.Builder(
            alias,
            android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build())
        return generator.generateKey()
    }
}

fun Context.hasMic() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

/**
 * Listens, decides and executes. Lives for the whole process so the floating bubble can work
 * on top of any app without opening Nabd. Call from the main thread only.
 */
class Agent private constructor(private val app: Context) {
    val prefs = Prefs(app)
    private val ai = AiClient(prefs)
    private val voice = Voice(app, prefs)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var recognizer: SpeechRecognizer? = null
    private var job: Job? = null
    private var retried = false

    private fun show(p: Phase, note: String) { Hub.status.value = Hub.status.value.copy(phase = p, note = note) }

    fun previewVoice() = voice.speak("مرحباً، أنا نبض. مساعدك الذكي جاهز لمساعدتك باللغة العربية.")

    fun listen() {
        if (!SpeechRecognizer.isRecognitionAvailable(app)) return show(Phase.ERROR, "التعرّف على الصوت غير متاح، اكتب الأمر")
        if (!app.hasMic()) return show(Phase.ERROR, "اسمح باستخدام المايك من داخل التطبيق")
        job?.cancel()
        voice.stop()
        retried = false
        show(Phase.LISTENING, "تكلّم الآن")
        start()
    }

    private fun start() {
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(app).also {
            it.setRecognitionListener(listener)
            recognizer = it
        }
        r.cancel()
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, prefs["lang", "ar-JO"])
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true))
    }

    private fun drop() { recognizer?.destroy(); recognizer = null; Hub.level.value = 0f }

    private val listener = object : RecognitionListener {
        override fun onResults(r: Bundle?) {
            Hub.level.value = 0f
            val text = r.first()
            if (text.isBlank()) show(Phase.ERROR, "لم أسمعك، حاول مجدداً") else run(text)
        }
        override fun onPartialResults(r: Bundle?) { r.first().let { if (it.isNotBlank()) show(Phase.LISTENING, it) } }
        override fun onRmsChanged(v: Float) { Hub.level.value = ((v + 2f) / 12f).coerceIn(0f, 1f) }
        override fun onError(code: Int) {
            drop()
            // 5/8/11: the system recognition service dropped or is busy. A fresh instance fixes it.
            if (!retried && (code == 5 || code == 8 || code == 11)) {
                retried = true
                scope.launch { delay(350); if (Hub.status.value.phase == Phase.LISTENING) start() }
                return
            }
            show(Phase.ERROR, when (code) {
                1, 2 -> "تأكد من الإنترنت"
                6, 7 -> "لم أسمعك، حاول مجدداً"
                9 -> "صلاحية المايك مرفوضة"
                12, 13 -> "لغة التعرّف غير متاحة على الجهاز"
                else -> "خدمة الصوت لا تستجيب ($code)"
            })
        }
        override fun onReadyForSpeech(p: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onBufferReceived(b: ByteArray?) {}
        override fun onEndOfSpeech() { Hub.level.value = 0f }
        override fun onEvent(t: Int, p: Bundle?) {}
    }

    private fun Bundle?.first() = this?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

    fun run(text: String) {
        if (text.isBlank()) return
        job?.cancel()
        job = scope.launch {
            val started = System.currentTimeMillis()
            show(Phase.WORKING, text)
            // Clear commands are handled on the phone instantly; only the rest goes online.
            val cmd = Parser.parse(text) ?: ai.ask(text)
            Hub.status.value = Hub.status.value.copy(link = cmd.source)
            var reply = cmd.reply
            val phase = runCatching { execute(cmd) }.getOrElse {
                reply = "لا يوجد تطبيق ينفّذ هذا الأمر"
                Phase.ERROR
            }
            show(phase, reply)
            val turn = Turn(text, reply, cmd.source, System.currentTimeMillis() - started)
            Hub.history.value = (listOf(turn) + Hub.history.value).take(8)
            voice.speak(reply)
        }
    }

    private fun execute(c: Command): Phase {
        fun open(i: Intent) = app.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return when (c.action) {
            "play" -> {
                open(Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).putExtra(SearchManager.QUERY, c.arg))
                Phase.PLAYING
            }
            "pause" -> {
                val audio = app.getSystemService(AudioManager::class.java)
                listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).forEach {
                    audio.dispatchMediaKeyEvent(KeyEvent(it, KeyEvent.KEYCODE_MEDIA_PAUSE))
                }
                Phase.PAUSED
            }
            "search" -> {
                open(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(c.arg))))
                Phase.IDLE
            }
            "open" -> {
                open(checkNotNull(findApp(c.arg)))
                Phase.IDLE
            }
            else -> Phase.IDLE
        }
    }

    private fun findApp(name: String): Intent? {
        val wanted = Parser.appName(name)
        if (wanted.isBlank()) return null
        val pm = app.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { Parser.normalize(it.loadLabel(pm).toString()) to it.activityInfo.packageName }
        val match = apps.firstOrNull { it.first == wanted } ?: apps.firstOrNull { wanted in it.first }
        return match?.let { pm.getLaunchIntentForPackage(it.second) }
    }

    companion object {
        @Volatile private var instance: Agent? = null
        fun get(c: Context) = instance ?: synchronized(this) {
            instance ?: Agent(c.applicationContext).also { instance = it }
        }
    }
}

class AgentViewModel(app: Application) : AndroidViewModel(app) {
    private val agent = Agent.get(app)
    val prefs = agent.prefs
    val status = Hub.status
    fun listen() = agent.listen()
    fun run(text: String) = agent.run(text)
    fun previewVoice() = agent.previewVoice()
}
