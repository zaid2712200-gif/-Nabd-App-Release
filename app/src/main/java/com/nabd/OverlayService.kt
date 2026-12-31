package com.nabd

import android.annotation.SuppressLint
import android.app.*
import android.content.Context
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.PowerManager
import android.app.KeyguardManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.os.Handler
import android.os.Looper
import android.os.Bundle
import android.os.IBinder
import android.provider.Settings
import android.view.*
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.*
import androidx.dynamicanimation.animation.*
import androidx.lifecycle.*
import androidx.savedstate.*
import kotlinx.coroutines.delay
import kotlin.math.abs

const val NABD_WAKE_SETTING_CHANGED = "com.nabd.WAKE_SETTING_CHANGED"

class OverlayService : Service(), LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry get() = saved.savedStateRegistry
    private var root: View? = null
    private var spring: SpringAnimation? = null
    private val handler = Handler(Looper.getMainLooper())
    private var wakeRecognizer: SpeechRecognizer? = null
    private var screenReceiver: BroadcastReceiver? = null
    private var wakeActive = false
    private var wakeLanguage = "ar-JO"
    private var triedWakeArabicFallback = false

    private fun canHear() = hasMic() &&
        Agent.get(this).prefs["wakeEnabled", "on"] == "on" &&
        getSystemService(PowerManager::class.java).isInteractive &&
        !getSystemService(KeyguardManager::class.java).isKeyguardLocked

    private fun resumeWakeAfterCommand() {
        handler.postDelayed({
            if (!canHear()) return@postDelayed
            val phase = Hub.status.value.phase
            if (phase == Phase.WORKING || phase == Phase.LISTENING || Agent.get(this).isSpeaking()) {
                resumeWakeAfterCommand()
            } else startWake()
        }, 900)
    }

    private fun stopWake() {
        wakeActive = false
        handler.removeCallbacksAndMessages(null)
        wakeRecognizer?.cancel()
        wakeRecognizer?.destroy()
        wakeRecognizer = null
    }

    private fun startWake() {
        if (wakeActive || !canHear()) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            Hub.status.value = Hub.status.value.copy(phase = Phase.ERROR, note = "التعرّف على الكلام غير متاح على هذا الجهاز")
            return
        }
        wakeActive = true
        val r = SpeechRecognizer.createSpeechRecognizer(this)
        wakeRecognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(p: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(v: Float) {}
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(b: Bundle?) {}
            override fun onEvent(t: Int, b: Bundle?) {}
            override fun onError(code: Int) {
                if (wakeRecognizer !== r) return
                r.destroy(); wakeRecognizer = null; wakeActive = false
                if (code == 12 || code == 13) {
                    if (wakeLanguage != "ar" && !triedWakeArabicFallback) {
                        wakeLanguage = "ar"
                        triedWakeArabicFallback = true
                        handler.postDelayed({ startWake() }, 400)
                    } else {
                        Hub.status.value = Hub.status.value.copy(phase = Phase.ERROR, note = "لغة التعرف على الكلام غير متاحة. نزّل بيانات العربية من إعدادات الصوت في الهاتف.")
                    }
                    return
                }
                val retryDelay = if (code == 5 || code == 6 || code == 7) 700L else 1000L
                if (code == 9) {
                    Hub.status.value = Hub.status.value.copy(phase = Phase.ERROR, note = "صلاحية الميكروفون غير متاحة؛ اسمح لنبض باستخدام الميكروفون")
                } else handler.postDelayed({ startWake() }, retryDelay)
            }
            override fun onResults(b: Bundle?) {
                if (wakeRecognizer !== r) return
                val heard = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                r.destroy(); wakeRecognizer = null; wakeActive = false
                val phrase = Parser.normalize(heard)
                val at = phrase.indexOf("نبض")
                if (at >= 0) {
                    val command = phrase.substring(at + "نبض".length).trim().trimStart('،', ',', ':', '-', ' ')
                    if (command.isBlank() || command in listOf("تعال", "اسمع", "وينك")) {
                        Agent.get(this@OverlayService).say("تفضل، معك")
                        Hub.status.value = Hub.status.value.copy(phase = Phase.IDLE, note = "تفضل، معك")
                    } else Agent.get(this@OverlayService).run(command)
                    resumeWakeAfterCommand()
                } else handler.postDelayed({ startWake() }, 250)
            }
        })
        runCatching {
            r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, wakeLanguage)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 2))
        }.onFailure { r.destroy(); wakeRecognizer = null; wakeActive = false; handler.postDelayed({ startWake() }, 1200) }
    }

    private fun watchScreen() {
        screenReceiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                when (i?.action) {
                    Intent.ACTION_SCREEN_OFF -> stopWake()
                    NABD_WAKE_SETTING_CHANGED -> if (canHear()) startWake() else stopWake()
                    Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> handler.postDelayed({ startWake() }, 500)
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(NABD_WAKE_SETTING_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("DEPRECATION") registerReceiver(screenReceiver, filter)
    }
    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("ClickableViewAccessibility", "RtlHardcoded")
    override fun onCreate() {
        super.onCreate()
        saved.performRestore(null)
        registry.currentState = Lifecycle.State.RESUMED
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("o", "نبض", NotificationManager.IMPORTANCE_LOW))
        val note = Notification.Builder(this, "o").setSmallIcon(R.drawable.icon).setContentTitle("فقاعة نبض تعمل").build()
        var type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        // The microphone type lets the bubble hear the user while another app is on screen.
        if (Build.VERSION.SDK_INT >= 30 && hasMic()) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        if (type != 0) startForeground(1, note, type) else startForeground(1, note)
        if (!Settings.canDrawOverlays(this)) return stopSelf()
        watchScreen()
        startWake()

        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val lp = WindowManager.LayoutParams(-2, -2, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.RIGHT; y = 500
        }
        val frame = object : FrameLayout(this) { override fun onInterceptTouchEvent(e: MotionEvent) = true }
        frame.setViewTreeLifecycleOwner(this)
        frame.setViewTreeSavedStateRegistryOwner(this)
        frame.addView(ComposeView(this).apply { setContent { Bubble() } })

        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        frame.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { spring?.cancel(); downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (abs(dx) > slop || abs(dy) > slop) moved = true
                    if (moved) { lp.x = (startX - dx).toInt(); lp.y = (startY + dy).toInt(); wm.updateViewLayout(v, lp) }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (moved) {
                    val width = resources.displayMetrics.widthPixels
                    val target = if (lp.x > (width - v.width) / 2) width - v.width else 0
                    spring = SpringAnimation(FloatValueHolder(lp.x.toFloat())).apply {
                        spring = SpringForce(target.toFloat()).setStiffness(280f).setDampingRatio(.62f)
                        addUpdateListener { _, value, _ -> if (v.isAttachedToWindow) { lp.x = value.toInt(); wm.updateViewLayout(v, lp) } }
                        start()
                    }
                } else if (e.actionMasked == MotionEvent.ACTION_UP) {
                    // Listen right here; Nabd opens only if the mic was never allowed.
                    if (hasMic()) {
                        stopWake()
                        Agent.get(this).listen()
                        handler.postDelayed({ if (canHear()) startWake() }, 12000)
                    } else startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            true
        }
        wm.addView(frame, lp)
        root = frame
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_NOT_STICKY

    @Composable
    private fun Bubble() {
        val s by Hub.status.collectAsState()
        var panel by remember { mutableStateOf(false) }
        LaunchedEffect(s.phase, s.note) {
            panel = s.phase != Phase.IDLE || s.note != Status().note
            if (s.phase != Phase.LISTENING && s.phase != Phase.WORKING) {
                delay(4000)
                panel = false
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            AnimatedVisibility(panel) {
                Column(Modifier.widthIn(max = 220.dp).background(Color(0xF2000000), RoundedCornerShape(18.dp)).padding(14.dp, 6.dp)) {
                    Text(s.phase.label, color = Color.White, fontFamily = Cairo, fontSize = 14.sp)
                    Text(s.note, color = Color.LightGray, fontFamily = Cairo, fontSize = 11.sp, maxLines = 2)
                }
            }
            LiveOrb(Modifier.size(76.dp))
        }
    }

    override fun onDestroy() {
        stopWake()
        screenReceiver?.let { runCatching { unregisterReceiver(it) } }
        screenReceiver = null
        spring?.cancel()
        root?.let { (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(it) }
        registry.currentState = Lifecycle.State.DESTROYED
        super.onDestroy()
    }
}
