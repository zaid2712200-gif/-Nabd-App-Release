package com.nabd

import android.content.Context
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class Command(val action: String, val arg: String, val reply: String, val source: String)

private fun post(url: String, body: JSONObject, vararg headers: Pair<String, String>): ByteArray {
    val c = URL(url).openConnection() as HttpURLConnection
    c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 4000; c.readTimeout = 9000
    c.setRequestProperty("content-type", "application/json")
    headers.forEach { c.setRequestProperty(it.first, it.second) }
    c.outputStream.use { it.write(body.toString().toByteArray()) }
    val code = c.responseCode
    if (code !in 200..299) {
        c.errorStream?.use { it.readBytes() }
        error("HTTP $code")
    }
    // Reading fully without disconnect() keeps the TLS connection alive for the next command.
    return c.inputStream.use { it.readBytes() }
}

private fun obj(vararg p: Pair<String, Any>) = JSONObject().apply { p.forEach { put(it.first, it.second) } }
private fun arr(vararg v: Any) = JSONArray().apply { v.forEach { put(it) } }

class AiClient(private val prefs: Prefs) {
    private val system = "You are Nabd, an Arabic phone agent. Answer with JSON only: " +
        "{\"action\":\"play|pause|search|open|say\",\"arg\":\"query or app name\",\"reply\":\"short Arabic sentence\"}"

    suspend fun ask(text: String): Command = withContext(Dispatchers.IO) {
        attempt("Claude", "claude") { key ->
            val model = prefs["claudeModel", "claude-haiku-5-5"]
            val body = obj("model" to model, "max_tokens" to 300, "system" to system,
                "messages" to arr(obj("role" to "user", "content" to text)))
            // Haiku 5.5 thinks by default; switching it off makes short commands much faster.
            if (model == "claude-haiku-5-5") {
                body.put("thinking", obj("type" to "disabled"))
                body.put("output_config", obj("effort" to "low"))
            }
            val res = post("https://api.anthropic.com/v1/messages", body,
                "x-api-key" to key, "anthropic-version" to "2023-06-01")
            val content = JSONObject(String(res)).getJSONArray("content")
            (0 until content.length()).map { content.getJSONObject(it) }.first { it.getString("type") == "text" }.getString("text")
        } ?: attempt("Gemini", "gemini") { key ->
            val res = post("https://generativelanguage.googleapis.com/v1beta/models/${prefs["geminiModel", "gemini-3.5-flash-lite"]}:generateContent",
                obj("systemInstruction" to obj("parts" to arr(obj("text" to system))),
                    "contents" to arr(obj("parts" to arr(obj("text" to text))))),
                "x-goog-api-key" to key)
            JSONObject(String(res)).getJSONArray("candidates").getJSONObject(0)
                .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
        } ?: offline()
    }

    private fun attempt(name: String, pref: String, call: (String) -> String): Command? {
        val key = prefs[pref]
        if (key.isEmpty()) return null
        return runCatching {
            val raw = call(key)
            val j = JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1))
            Command(j.getString("action"), j.optString("arg"), j.getString("reply"), name)
        }.getOrNull()
    }

    private fun offline(): Command {
        val missing = prefs["claude"].isEmpty() && prefs["gemini"].isEmpty()
        val reply = if (missing) "أضف مفتاح الذكاء الاصطناعي من الإعدادات" else "تعذّر الاتصال، تأكد من الإنترنت والمفتاح"
        return Command("say", "", reply, "محلي")
    }
}

class Voice(private val context: Context, private val prefs: Prefs) {
    companion object {
        // Arabic male voice selected for Nabd; users can replace the Voice ID in Settings.
        const val DEFAULT_VOICE_ID = "YCN2uLvOoKxKJtRmeub3"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var player: MediaPlayer? = null
    private var ready = false
    private var pendingText = ""
    private lateinit var tts: TextToSpeech

    init {
        tts = TextToSpeech(context) { status ->
            ready = status == TextToSpeech.SUCCESS
            if (ready) {
                val jordanian = tts.setLanguage(Locale("ar", "JO"))
                if (jordanian == TextToSpeech.LANG_MISSING_DATA || jordanian == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts.language = Locale("ar")
                }
                tts.setSpeechRate(.96f)
                if (pendingText.isNotBlank()) {
                    val queued = pendingText
                    pendingText = ""
                    tts.speak(queued, TextToSpeech.QUEUE_FLUSH, null, "nabd")
                }
            }
        }
    }

    fun speak(text: String) {
        stop()
        if (prefs["voice", "on"] != "on" || text.isBlank()) return
        val key = prefs["eleven"]
        val id = prefs["voiceId", DEFAULT_VOICE_ID]
        if (key.isEmpty()) return system(text)
        scope.launch {
            val file = withContext(Dispatchers.IO) {
                runCatching {
                    File(context.cacheDir, "nabd-reply.mp3").apply {
                        writeBytes(post("https://api.elevenlabs.io/v1/text-to-speech/$id?output_format=mp3_22050_32",
                            obj("text" to text, "model_id" to "eleven_flash_v2_5", "language_code" to "ar"), "xi-api-key" to key))
                    }
                }.getOrNull()
            }
            ensureActive()
            if (file == null) {
                system(text)
            } else {
                runCatching {
                    val mp = MediaPlayer()
                    player = mp
                    mp.setDataSource(file.path)
                    mp.setOnPreparedListener { it.start() }
                    mp.setOnErrorListener { failed, _, _ ->
                        if (player === failed) player = null
                        failed.release()
                        system(text)
                        true
                    }
                    mp.prepareAsync()
                }.onFailure { system(text) }
            }
        }
    }

    private fun system(text: String) {
        if (!ready) {
            pendingText = text
            return
        }
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "nabd")
    }

    fun stop() {
        scope.coroutineContext.cancelChildren()
        runCatching { player?.stop(); player?.release() }
        player = null
        pendingText = ""
        tts.stop()
    }

    fun release() {
        stop()
        tts.shutdown()
    }
}
