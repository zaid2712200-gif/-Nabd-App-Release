package com.nabd

import android.annotation.SuppressLint
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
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

class OverlayService : Service(), LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry get() = saved.savedStateRegistry
    private var root: View? = null
    private var spring: SpringAnimation? = null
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
                    if (hasMic()) Agent.get(this).listen()
                    else startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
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
        spring?.cancel()
        root?.let { (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(it) }
        registry.currentState = Lifecycle.State.DESTROYED
        super.onDestroy()
    }
}
