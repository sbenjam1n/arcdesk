package dev.arcdesk.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import dev.arcdesk.app.ArcDeskService
import dev.arcdesk.app.R
import dev.arcdesk.app.input.InputRouter
import dev.arcdesk.app.input.Key
import dev.arcdesk.app.input.TrackpadAction
import dev.arcdesk.app.input.TrackpadSettings
import dev.arcdesk.app.input.TrackpadView
import dev.arcdesk.core.term.Mods

/**
 * The Input tab (execution plan 5.8, 9.6): the trackpad, the field the phone's keyboard types
 * into, and a row of buttons along the bottom, where the thumb reaches them with the keyboard up.
 *
 * The keyboard is the app's to show and hide, whatever the keyboard app does with Back: the
 * Keyboard button and the trackpad's three-finger swipes (up shows, down hides, by default) toggle
 * it, and Back hides it. Enter on it goes to the screen with focus, as do the characters typed. In
 * landscape it keeps to the bottom of the phone, so the trackpad stays usable above it.
 *
 * Views carry tags for the tests: `input.typing`, `input.keyboard`, `input.settings`, `input.look`.
 */
@SuppressLint("ViewConstructor")     // built in code only
class InputTabView(
    context: Context,
    private val service: () -> ArcDeskService?,
    /** Where input goes: the service's router (a test's own). */
    private val input: () -> InputRouter? = { service()?.input },
) : LinearLayout(context) {
    private val prefs = context.getSharedPreferences("trackpad", Context.MODE_PRIVATE)
    var settings = TrackpadSettings.fromJson(prefs.getString("settings", null)); private set
    val trackpad = TrackpadView(context, { input() }, { service()?.pan }, ::act) { f, done -> service()?.resizeInView(f, done) }
    private val settingsView = TrackpadSettingsView(context, settings, ::save)
    private val imm = context.getSystemService(InputMethodManager::class.java)

    /** The phone's keyboard is up (seen from the window's insets, or the part of it the keyboard covers). */
    var keyboardShown = false; private set

    val typing: EditText = object : EditText(context) {
        // Back hides the keyboard here, before the keyboard app sees it
        override fun onKeyPreIme(keyCode: Int, event: KeyEvent): Boolean {
            if (keyCode == KeyEvent.KEYCODE_BACK && keyboardShown) {
                if (event.action == KeyEvent.ACTION_UP) hideKeyboard()
                return true
            }
            return super.onKeyPreIme(keyCode, event)
        }
    }.apply {
        tag = "input.typing"
        hint = context.getString(R.string.type_here)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        // no full-screen keyboard in landscape; Enter is a key for the screen, not "next field"
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_ENTER_ACTION
        setOnEditorActionListener { _, _, _ -> enter(); true }
        // what the keyboard commits goes to the focused screen, and the field stays empty
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable) {
                if (s.isEmpty()) return
                val text = s.toString()
                s.clear()
                text.split('\n').forEachIndexed { i, part ->
                    if (i > 0) enter()
                    input()?.text(part)
                }
            }
        })
    }

    private val keyboard = button(R.string.keyboard_show, "input.keyboard") { toggleKeyboard() }
    val lockButton = button(R.string.lock_focus, "input.lock") { input()?.toggleLock() }
    private val look = button(R.string.look_round, "input.look") { toggleLook() }
    private val mouse = button(R.string.capture_mouse, "input.mouse") { trackpad.requestFocus(); trackpad.requestPointerCapture() }
    private val gear = button(R.string.trackpad_settings, "input.settings") { showSettings(settingsView.visibility != VISIBLE) }

    init {
        orientation = VERTICAL
        trackpad.settings = settings
        settingsView.visibility = GONE
        addView(trackpad, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(settingsView, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(typing, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(LinearLayout(context).apply {
            orientation = HORIZONTAL
            for (b in listOf(keyboard, lockButton, look, mouse, gear)) addView(b, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        })
        viewTreeObserver.addOnGlobalLayoutListener { updateKeyboard() }
    }

    private fun button(text: Int, tag: String, onClick: () -> Unit) = Button(context).apply {
        setText(text)
        this.tag = tag
        isAllCaps = false
        minWidth = 0; minimumWidth = 0
        setPadding(dp(4), paddingTop, dp(4), paddingBottom)
        setOnClickListener { onClick() }
    }

    /** What the trackpad's three-finger gestures ask for. */
    private fun act(a: TrackpadAction) {
        when (a) {
            TrackpadAction.SHOW_KEYBOARD -> showKeyboard()
            TrackpadAction.HIDE_KEYBOARD -> hideKeyboard()
            TrackpadAction.TOGGLE_KEYBOARD -> toggleKeyboard()
            TrackpadAction.RECENTER -> service()?.recenter()
            TrackpadAction.LOCK_FOCUS -> input()?.toggleLock()
            TrackpadAction.LOOK -> toggleLook()
            TrackpadAction.MIDDLE_CLICK, TrackpadAction.NONE -> {}
        }
    }

    fun toggleKeyboard() = if (keyboardShown) hideKeyboard() else showKeyboard()

    fun showKeyboard() {
        showSettings(false)
        typing.requestFocus()
        // once the field is the keyboard's: asked in the same frame, the request can go to the old one
        typing.post { imm?.showSoftInput(typing, 0) }
    }

    fun hideKeyboard() {
        imm?.hideSoftInputFromWindow(typing.windowToken, 0)
        typing.clearFocus()
    }

    private fun toggleLook() {
        trackpad.looking = !trackpad.looking
        look.setText(if (trackpad.looking) R.string.move_pointer else R.string.look_round)
    }

    private fun showSettings(on: Boolean) {
        if (on) hideKeyboard()
        settingsView.visibility = if (on) VISIBLE else GONE
        trackpad.visibility = if (on) GONE else VISIBLE
        gear.setText(if (on) R.string.trackpad_done else R.string.trackpad_settings)
    }

    /** New settings: used at once and kept. */
    private fun save(s: TrackpadSettings) {
        settings = s
        trackpad.settings = s
        prefs.edit().putString("settings", s.toJson()).apply()
    }

    /** Settings from elsewhere (an activity extra, for the device checks): shown, used and kept. */
    fun apply(s: TrackpadSettings) {
        save(s)
        settingsView.show(s)
    }

    private fun updateKeyboard() {
        val root = rootView ?: return
        val shown = if (Build.VERSION.SDK_INT >= 30) {
            root.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true
        } else {
            // Android 10: no inset says so; the keyboard covers a good part of the window's bottom
            val r = Rect()
            root.getWindowVisibleDisplayFrame(r)
            root.height > 0 && root.height - r.bottom > root.height * KEYBOARD_SHARE
        }
        if (shown == keyboardShown) return
        keyboardShown = shown
        keyboard.setText(if (shown) R.string.keyboard_hide else R.string.keyboard_show)
    }

    /**
     * Plays touches on the trackpad (the device checks' multi-touch, which `adb shell input` can't
     * make and the emulator's own multi-touch breaks its keyboard): events separated by `;`, each
     * `<ms> <down|pdown|move|pup|up> <finger index> <x> <y> [<x> <y>...]`, in the trackpad's pixels,
     * the fingers down at that moment. Played in real time from now, so holds and coasting are real.
     */
    fun play(script: String) {
        val start = android.os.SystemClock.uptimeMillis()
        for (ev in script.split(';').map { it.trim() }.filter { it.isNotEmpty() }) {
            val f = ev.split(Regex("\\s+"))
            val t = f[0].toLong()
            val index = f[2].toInt()
            val pts = f.drop(3).map { it.toFloat() }.chunked(2)
            val action = when (f[1]) {
                "down" -> android.view.MotionEvent.ACTION_DOWN
                "pdown" -> android.view.MotionEvent.ACTION_POINTER_DOWN or (index shl android.view.MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                "move" -> android.view.MotionEvent.ACTION_MOVE
                "pup" -> android.view.MotionEvent.ACTION_POINTER_UP or (index shl android.view.MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                else -> android.view.MotionEvent.ACTION_UP
            }
            trackpad.postDelayed({
                val props = Array(pts.size) { i -> android.view.MotionEvent.PointerProperties().apply { id = i; toolType = android.view.MotionEvent.TOOL_TYPE_FINGER } }
                val coords = Array(pts.size) { i -> android.view.MotionEvent.PointerCoords().apply { x = pts[i][0]; y = pts[i][1]; pressure = 1f; size = 1f } }
                val e = android.view.MotionEvent.obtain(start, start + t, action, pts.size, props, coords, 0, 0, 1f, 1f, 0, 0,
                    android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
                trackpad.dispatchTouchEvent(e)
                e.recycle()
            }, t)
        }
    }

    /** Enter, pressed and released, to the screen with focus. */
    private fun enter() {
        val input = input() ?: return
        for (down in listOf(true, false)) input.key(Key(KeyEvent.KEYCODE_ENTER, ENTER_SCANCODE, '\n'.code, Mods.NONE, down))
    }

    private companion object {
        const val KEYBOARD_SHARE = 0.15
        /** evdev KEY_ENTER. */
        const val ENTER_SCANCODE = 28
    }
}
