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
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.arcdesk.app.display.AndroidDisplays
import dev.arcdesk.app.input.Key
import dev.arcdesk.app.input.TrackpadView
import dev.arcdesk.app.ui.HostsView
import dev.arcdesk.app.ui.PanelView
import dev.arcdesk.app.usb.ProbeRunner
import dev.arcdesk.core.term.Mods

/**
 * The phone side (index R§16). Start and stop drawing on the glasses, then four tabs:
 * - the control panel (execution plan 5.9, [PanelView]);
 * - input (5.8): keys from a hardware keyboard (or `adb shell input`) and text from the phone's
 *   keyboard go to the screen with focus, and so do the trackpad's gestures and a captured mouse;
 * - hosts and connections ([HostsView]);
 * - the service's status.
 *
 * For scripts, the extras `start` and `stop` do what the buttons do:
 * `am start -n dev.arcdesk.app/.MainActivity --ez start true`; the test extras (`scene`, `still`,
 * `hud`, `replay`, `replayStep`, ...) are passed on to [ArcDeskService]. The activity's own: `tab`
 * (panel, input, hosts, status) picks a tab; `uiShow` scrolls the view with that tag into sight;
 * `uiDump` writes `files/ui.txt`, a line per tagged view on screen (tag, left, top, width,
 * height, padding left and right, state), for tests to tap; `swipe` (an int, +1 right or -1 left)
 * does what the trackpad's three-finger swipe does. Real multi-touch on the emulator goes through
 * its stylus-capable touchscreen, which puts the keyboard into stylus mode and breaks typing in
 * later checks.
 */
class MainActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var probeReport: TextView
    private lateinit var probeShare: Button
    private lateinit var trackpad: TrackpadView
    private lateinit var lockButton: Button
    private lateinit var typing: EditText
    private lateinit var panel: PanelView
    private lateinit var hosts: HostsView
    private val tabs = LinkedHashMap<String, View>()
    private val tabButtons = HashMap<String, Button>()
    private var tab = "panel"
    private var lastStatus = ""
    private var service: ArcDeskService? = null
    /** Where a picked file goes (9.5, 9.3): the panel's screen being edited. */
    private var filePicked: ((String) -> Unit)? = null
    /** The picked file's source, until the service is there to take it. */
    private var fileSource: String? = null
    /** The consent to capture the phone's screen, until the service is there to take it. */
    private var mirrorConsent: Pair<Int, Intent>? = null

    /** Holds focus when no field does, so no key is spent on leaving touch mode (see onCreate). */
    private lateinit var keySink: View

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            service = (binder as? ArcDeskService.LocalBinder)?.service
            deliverFile()
            deliverMirror()
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
        }
    }

    /** Twice a second, the tab that shows follows the service; changes only, so the UI can go idle. */
    private val refresh = object : Runnable {
        override fun run() {
            when (tab) {
                "status" -> (service?.statusText() ?: idleText()).let { if (it != lastStatus) { lastStatus = it; status.text = it } }
                "panel" -> panel.refresh()
                "hosts" -> hosts.refresh()
                "input" -> {
                    val input = service?.input
                    trackpad.label = if (trackpad.looking) getString(R.string.look_hint)
                        else getString(R.string.trackpad_hint, input?.takeIf { it.hasTargets }?.focusedName ?: "-")
                    val lock = getString(if (input?.locked == true) R.string.unlock_focus else R.string.lock_focus)
                    if (lockButton.text != lock) lockButton.text = lock
                }
            }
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
        trackpad = TrackpadView(this, { service?.input }, { service?.pan })
        // look mode (L7, 12.5): without head tracking, one finger on the trackpad turns the view
        val look = Button(this).apply {
            tag = "input.look"
            setText(R.string.look_round)
            setOnClickListener {
                trackpad.looking = !trackpad.looking
                setText(if (trackpad.looking) R.string.move_pointer else R.string.look_round)
            }
        }
        lockButton = Button(this).apply {
            setText(R.string.lock_focus)
            setOnClickListener { service?.input?.toggleLock() }
        }
        val mouse = Button(this).apply {
            setText(R.string.capture_mouse)
            setOnClickListener { trackpad.requestFocus(); trackpad.requestPointerCapture() }
        }
        // the phone's keyboard: what it commits goes to the focused screen, and the field stays empty
        typing = EditText(this).apply {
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
            addView(look)
            addView(mouse)
            addView(typing, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        val inputTab = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(row)
            addView(trackpad, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        // the glasses USB probe (6.1): what works, what fails (F1 to F6), and a report to send
        probeReport = TextView(this).apply {
            tag = "probe.report"
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setPadding(pad, 0, pad, 0)
            setTextIsSelectable(true)
            text = ProbeRunner.last(this@MainActivity)?.text() ?: getString(R.string.probe_hint)
        }
        val probe = Button(this).apply {
            tag = "probe"
            setText(R.string.probe_usb)
            setOnClickListener { runProbe() }
        }
        probeShare = Button(this).apply {
            tag = "probe.share"
            setText(R.string.share_report)
            isEnabled = ProbeRunner.last(this@MainActivity) != null
            setOnClickListener { ProbeRunner.last(this@MainActivity)?.let { startActivity(ProbeRunner.shareIntent(it)) } }
        }
        val statusTab = ScrollView(this).apply {
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(probe, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    addView(probeShare, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                })
                addView(probeReport)
                addView(TextView(this@MainActivity).apply { text = AppInfo.summary(); setPadding(pad, pad, pad, 0) })
                addView(status)
            })
        }
        panel = PanelView(this, ::pickFile, ::askMirror) { service }
        hosts = HostsView(this) { service }
        tabs["panel"] = panel
        tabs["input"] = inputTab
        tabs["hosts"] = hosts
        tabs["status"] = statusTab
        val content = FrameLayout(this)
        for (v in tabs.values) content.addView(v, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            for ((name, label) in listOf("panel" to R.string.tab_panel, "input" to R.string.tab_input, "hosts" to R.string.tab_hosts, "status" to R.string.tab_status)) {
                addView(Button(this@MainActivity).apply {
                    setText(label)
                    tag = "tab.$name"
                    isAllCaps = false
                    setOnClickListener { showTab(name) }
                }.also { tabButtons[name] = it }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
        }
        val startStop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(start, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(stop, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        // Keys after a touch: in touch mode with nothing focused, Android spends the first navigation key
        // (arrows, Page Up/Down, Home/End, Tab, Space, Enter) on leaving touch mode, before the activity
        // sees it. A view that holds focus when nothing else does stops that, so the key reaches the
        // screen. First in the layout: a field that lets go of focus hands it here. 1 px: an empty view
        // can't take focus.
        keySink = View(this).apply {
            isFocusable = true
            isFocusableInTouchMode = true
            tag = "keySink"
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(dev.arcdesk.app.ui.Colours.BG)
            addView(keySink, LinearLayout.LayoutParams(1, 1))
            addView(startStop)
            addView(tabBar)
            addView(content, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        showTab(tab)
        // Android 15 and later draw apps edge to edge (targetSdk 35+): keep clear of the system bars
        root.setOnApplyWindowInsetsListener { v, insets -> padForBars(v, insets, pad); insets }
        setContentView(root)
        root.viewTreeObserver.addOnGlobalFocusChangeListener { _, now ->
            if (now == null) keySink.post { if (currentFocus == null) keySink.requestFocus() }
        }
        keySink.requestFocus()
        handleExtras(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleExtras(intent)
    }

    /**
     * The system's document picker, for a PDF or video screen; the read grant is kept so the service
     * opens it after restarts.
     */
    private fun pickFile(done: (String) -> Unit) {
        filePicked = done
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/pdf", "video/*"))
        startActivityForResult(pick, PICK_FILE)
    }

    /**
     * Asks to capture the phone's screen for a mirror screen (9.1): the system's consent dialog, each
     * session. On Android 14 and later the whole screen is asked for (not one app).
     */
    private fun askMirror() {
        val mpm = getSystemService(android.media.projection.MediaProjectionManager::class.java)
        val ask = if (Build.VERSION.SDK_INT >= 34) {
            mpm.createScreenCaptureIntent(android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            mpm.createScreenCaptureIntent()
        }
        startActivityForResult(ask, ASK_MIRROR)
    }

    private fun deliverMirror() {
        val (code, data) = mirrorConsent ?: return
        val s = service ?: return
        mirrorConsent = null
        s.startMirror(code, data)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == ASK_MIRROR) {
            if (resultCode == RESULT_OK && data != null) {
                mirrorConsent = resultCode to data
                deliverMirror()
            }
            return
        }
        if (requestCode != PICK_FILE) return
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) {
            filePicked = null
            return
        }
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            // a provider without lasting grants: it opens until the phone restarts
        }
        val kind = if (contentResolver.getType(uri)?.startsWith("video/") == true) "video" else "pdf"
        fileSource = "$kind:$uri"
        deliverFile()
    }

    /**
     * Hands the picked file to the panel once the service is bound. A result comes back after onStart
     * but before the binding (asynchronous) connects, and the panel's edits go through the service.
     */
    private fun deliverFile() {
        val src = fileSource ?: return
        if (service == null) return
        fileSource = null
        filePicked?.invoke(src)
        filePicked = null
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
        // typing into one of the phone's own fields (a screen's name, a host) stays on the phone
        val f = currentFocus
        if (f is EditText && f !== typing) return super.dispatchKeyEvent(event)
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
            // the keyboard too: the panel and host fields scroll into view above it
            val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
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
        // the "start" extra, or glasses plugged in (Android opened the app for them, with USB permission)
        if (intent?.getBooleanExtra("start", false) == true || intent?.action == android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            startGlasses(intent.extras)
        }
        if (intent?.getBooleanExtra("stop", false) == true) ArcDeskService.stop(this)
        intent?.getStringExtra("tab")?.let { if (it in tabs) showTab(it) }
        if (intent?.getBooleanExtra("probe", false) == true) {
            showTab("status")
            runProbe()
        }
        intent?.getIntExtra("swipe", 0)?.takeIf { it != 0 }?.let { step -> service?.input?.swipe(step) }
        intent?.getStringExtra("uiShow")?.let { t ->
            window.decorView.findViewWithTag<View>(t)?.let { v -> v.requestRectangleOnScreen(android.graphics.Rect(0, 0, v.width, v.height), true) }
        }
        if (intent?.getBooleanExtra("uiDump", false) == true) {
            // after the refresh has followed the service and the views have been laid out
            main.postDelayed({ window.decorView.post { dumpUi() } }, 700)
        }
    }

    private fun showTab(name: String) {
        tab = name
        for ((n, v) in tabs) v.visibility = if (n == name) View.VISIBLE else View.GONE
        for ((n, b) in tabButtons) b.isSelected = n == name
        if (::panel.isInitialized) main.post { refresh.run(); main.removeCallbacks(refresh); main.postDelayed(refresh, 500) }
    }

    /** Writes `files/ui.txt` (see the class comment). */
    private fun dumpUi() {
        val out = StringBuilder()
        val loc = IntArray(2)
        fun walk(v: View) {
            if (!v.isShown) return
            val t = v.tag
            if (t is String) {
                v.getLocationOnScreen(loc)
                val state = when (v) {
                    is android.widget.SeekBar -> "${v.progress}/${v.max}"
                    is android.widget.CheckBox -> v.isChecked.toString()
                    is TextView -> v.text.toString().replace('\t', ' ').replace('\n', ' ')
                    is android.widget.Spinner -> v.selectedItem?.toString() ?: ""
                    else -> ""
                }
                out.append("$t\t${loc[0]}\t${loc[1]}\t${v.width}\t${v.height}\t${v.paddingLeft}\t${v.paddingRight}\t$state\n")
            }
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(window.decorView)
        if (tab == "panel") panel.mapGeometry().forEach { out.append(it).append('\n') }
        val f = java.io.File(filesDir, "ui.txt")
        java.io.File(filesDir, "ui.txt.tmp").apply { writeText(out.toString()); renameTo(f) }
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

    private fun runProbe() {
        val started = ProbeRunner.start(this, { service }) { r ->
            probeReport.text = r.text()
            probeShare.isEnabled = true
        }
        if (started) {
            probeReport.setText(R.string.probing)
            probeShare.isEnabled = false
        }
    }

    private fun idleText(): String = buildString {
        appendLine("service=stopped")
        for (d in AndroidDisplays.all(getSystemService(DisplayManager::class.java))) {
            appendLine("display ${d.id} \"${d.name}\"${if (d.presentation) " presentation" else ""} current=${d.currentMode}")
        }
    }
}

private const val PICK_FILE = 95
private const val ASK_MIRROR = 91
