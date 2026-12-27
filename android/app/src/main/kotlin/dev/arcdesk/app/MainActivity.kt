package dev.arcdesk.app

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.arcdesk.app.display.AndroidDisplays
import dev.arcdesk.app.input.Key
import dev.arcdesk.app.input.TrackpadView
import dev.arcdesk.core.term.Mods

/**
 * The phone side for now (execution plan 5.1): start and stop drawing on the glasses, the
 * service's status, and input (5.8): keys from a hardware keyboard (or `adb shell input`) and text
 * from the phone's keyboard go to the screen with focus, and so do the trackpad's gestures and a
 * captured mouse. The control panel comes in 5.9. For scripts, the extras `start` and `stop`
 * do what the buttons do: `am start -n dev.arcdesk.app/.MainActivity --ez start true`; the test
 * extras (`scene`, `still`, `hud`, `replay`, `replayStep`) are passed on to [ArcDeskService].
 */
class MainActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var trackpad: TrackpadView
    private lateinit var lockButton: Button
    private var service: ArcDeskService? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            service = (binder as? ArcDeskService.LocalBinder)?.service
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
        }
    }

    private val refresh = object : Runnable {
        override fun run() {
            status.text = service?.statusText() ?: idleText()
            val input = service?.input
            trackpad.label = getString(R.string.trackpad_hint, input?.takeIf { it.hasTargets }?.focusedName ?: "-")
            lockButton.setText(if (input?.locked == true) R.string.unlock_focus else R.string.lock_focus)
            main.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        status = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setPadding(pad, pad, pad, pad)
        }
        val start = Button(this).apply {
            setText(R.string.start_glasses)
            setOnClickListener { startGlasses() }
        }
        val stop = Button(this).apply {
            setText(R.string.stop_glasses)
            setOnClickListener { ArcDeskService.stop(this@MainActivity) }
        }
        trackpad = TrackpadView(this) { service?.input }
        lockButton = Button(this).apply {
            setText(R.string.lock_focus)
            setOnClickListener { service?.input?.toggleLock() }
        }
        val mouse = Button(this).apply {
            setText(R.string.capture_mouse)
            setOnClickListener { trackpad.requestFocus(); trackpad.requestPointerCapture() }
        }
        // the phone's keyboard: what it commits goes to the focused screen, and the field stays empty
        val typing = EditText(this).apply {
            hint = getString(R.string.type_here)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable) {
                    if (s.isEmpty()) return
                    service?.input?.text(s.toString())
                    s.clear()
                }
            })
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(lockButton)
            addView(mouse)
            addView(typing, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@MainActivity).apply { text = AppInfo.summary(); setPadding(pad, 0, pad, pad) })
            addView(start)
            addView(stop)
            addView(row)
            addView(trackpad, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(ScrollView(this@MainActivity).apply { addView(status) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        // Android 15 and later draw apps edge to edge (targetSdk 35+): keep clear of the system bars
        root.setOnApplyWindowInsetsListener { v, insets -> padForBars(v, insets, pad); insets }
        setContentView(root)
        handleExtras(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleExtras(intent)
    }

    override fun onStart() {
        super.onStart()
        // flags 0: connect if the service runs or starts later, without starting it
        bindService(Intent(this, ArcDeskService::class.java), connection, 0)
        main.post(refresh)
    }

    override fun onStop() {
        main.removeCallbacks(refresh)
        unbindService(connection)
        service = null
        super.onStop()
    }

    /**
     * Keys go to the screen with focus before anything on the phone sees them, so a hardware
     * keyboard's arrows and Enter reach the remote. Keys no screen takes (Back, volume) stay the phone's.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val input = service?.input?.takeIf { it.hasTargets } ?: return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_MULTIPLE && event.keyCode == KeyEvent.KEYCODE_UNKNOWN) {
            event.characters?.let { input.text(it); return true }
        }
        if (event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_UP) return super.dispatchKeyEvent(event)
        val plain = event.metaState and (KeyEvent.META_CTRL_MASK or KeyEvent.META_ALT_MASK or KeyEvent.META_META_MASK).inv()
        val key = Key(
            keyCode = event.keyCode, scanCode = event.scanCode, unicodeChar = event.getUnicodeChar(plain),
            mods = Mods(shift = event.isShiftPressed, alt = event.isAltPressed, ctrl = event.isCtrlPressed, meta = event.isMetaPressed),
            down = event.action == KeyEvent.ACTION_DOWN, repeat = event.repeatCount,
        )
        return input.key(key) || super.dispatchKeyEvent(event)
    }

    private fun padForBars(v: View, insets: WindowInsets, pad: Int) {
        if (Build.VERSION.SDK_INT >= 30) {
            val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(pad + b.left, pad + b.top, pad + b.right, pad + b.bottom)
        } else {
            @Suppress("DEPRECATION")
            v.setPadding(
                pad + insets.systemWindowInsetLeft, pad + insets.systemWindowInsetTop,
                pad + insets.systemWindowInsetRight, pad + insets.systemWindowInsetBottom,
            )
        }
    }

    private fun handleExtras(intent: Intent?) {
        if (intent?.getBooleanExtra("start", false) == true) {
            startGlasses(intent.extras)
        }
        if (intent?.getBooleanExtra("stop", false) == true) ArcDeskService.stop(this)
    }

    private fun startGlasses(extras: android.os.Bundle? = null) {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            // the service runs either way; the permission only lets its notification show
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        ArcDeskService.start(this, extras)
    }

    private fun idleText(): String = buildString {
        appendLine("service=stopped")
        for (d in AndroidDisplays.all(getSystemService(DisplayManager::class.java))) {
            appendLine("display ${d.id} \"${d.name}\"${if (d.presentation) " presentation" else ""} current=${d.currentMode}")
        }
    }
}
