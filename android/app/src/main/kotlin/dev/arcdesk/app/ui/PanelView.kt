package dev.arcdesk.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import dev.arcdesk.app.ArcDeskService
import dev.arcdesk.app.R
import dev.arcdesk.core.Config
import dev.arcdesk.core.Panel
import dev.arcdesk.core.ScreenConfig
import dev.arcdesk.core.Source
import dev.arcdesk.core.fovFromDiagonal

/**
 * The control panel (execution plan 5.9, index R§16): a port of the desktop panel. Quick actions
 * (recenter, mode, hide, stereo), layouts, the room map, and the fields of one screen at a time,
 * or the tracking settings. Every change goes to the service at once, which shows it on the next
 * frame where it can (see [dev.arcdesk.core.ConfigChange]) and saves it.
 *
 * Views a test taps carry a string tag: `action.recenter`, `mode.<mode>`, `preset.<name>`,
 * `workspace.<name>`, `workspace.name`, `workspace.save`, `workspace.remove`, `chip.<i>`,
 * `chip.add`, `chip.tracking`, `screen.<field>`, `global.<key>`.
 */
@SuppressLint("ViewConstructor")     // built in code only, never from a layout file
class PanelView(
    context: Context,
    /** Asks for a file on the phone (a PDF or a video) and gives its source (`pdf:content://...`); null where there's no picker. */
    private val pickFile: (((String) -> Unit) -> Unit)? = null,
    /** Asks the user to let the phone's screen be captured, for a mirror screen; null where it can't. */
    private val askMirror: (() -> Unit)? = null,
    private val service: () -> ArcDeskService?,
) : ScrollView(context) {
    private var cfg: Config? = null
    /** The screen being edited, or [TRACKING]. */
    private var selected = 0
    /** What the editor's rows were built for: until a selection's rebuild has run, it differs from [selected]. */
    private var rowsFor = Int.MIN_VALUE
    private val note = TextView(context)
    private val modes = LinkedHashMap<String, Button>()
    private val hide = Button(context)
    private val stereo = Button(context)
    private val chips = LinearLayout(context)
    /** One button a workspace (9.4): a tap opens it, sources and layout. */
    private val spaces = LinearLayout(context)
    private val spaceName = EditText(context)
    /** The workspaces and the open one, as the buttons show them. */
    private var spacesShown: Pair<List<String>, String?>? = null
    private val editor = LinearLayout(context)
    private var rows: List<SliderRow> = emptyList()
    private var enabledBox: CheckBox? = null
    private val map = RoomMapView(context, object : RoomMapView.Listener {
        override fun onSelected(index: Int) = select(index)
        override fun onMoved(index: Int, screen: ScreenConfig) = editScreen(index) { screen }
    })

    init {
        setBackgroundColor(Colours.BG)
        val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(4), dp(8), dp(8)) }
        note.setTextColor(Colours.WARN)
        note.setText(R.string.panel_needs_service)
        root.addView(note)
        root.addView(bar(
            button(R.string.recenter, "action.recenter") { service()?.recenter() },
            *Panel.MODES.map { m ->
                button(modeLabel(m), "mode.$m") { edit { it.copy(mode = m) } }.also { modes[m] = it }
            }.toTypedArray(),
        ))
        hide.tag = "action.hide"
        hide.isAllCaps = false
        stereo.isAllCaps = false
        hide.setOnClickListener { service()?.let { it.hidden = !it.hidden; refresh() } }
        stereo.tag = "action.stereo"
        stereo.setOnClickListener { edit { it.copy(stereo = !it.stereo) } }
        root.addView(bar(hide, stereo))
        root.addView(HorizontalScrollView(context).apply {
            addView(bar(label(R.string.layouts), *Config.PRESETS.keys.map { p ->
                button(p, "preset.$p") { edit { Panel.preset(it, p) }; select(0) }
            }.toTypedArray()))
        })
        spaces.orientation = LinearLayout.HORIZONTAL
        spaces.gravity = Gravity.CENTER_VERTICAL
        root.addView(HorizontalScrollView(context).apply { addView(spaces) })
        spaceName.apply {
            tag = "workspace.name"
            hint = context.getString(R.string.workspace_name)
            setTextColor(Colours.TEXT)
            setHintTextColor(Colours.DIM)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_DONE
        }
        root.addView(bar(
            spaceName,
            button(R.string.workspace_save, "workspace.save") {
                val n = spaceName.text.toString().trim().ifEmpty { "Workspace ${(cfg?.workspaces?.size ?: 0) + 1}" }
                spaceName.setText(n)
                edit { it.saveWorkspace(n) }
            },
            button(R.string.workspace_remove, "workspace.remove") {
                spaceName.text.toString().trim().takeIf { it.isNotEmpty() }?.let { n -> edit { it.removeWorkspace(n) } }
            },
        ).also { (spaceName.layoutParams as LinearLayout.LayoutParams).apply { width = 0; weight = 1f } })
        map.tag = "map"
        root.addView(map, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(220)))
        chips.orientation = LinearLayout.HORIZONTAL
        root.addView(HorizontalScrollView(context).apply { addView(chips) })
        editor.orientation = LinearLayout.VERTICAL
        root.addView(editor)
        addView(root)
    }

    /**
     * Called twice a second while the panel shows: follows the service's config and the head. Only
     * what changed is set: Android 10 reports every setText to accessibility as a change, so setting
     * the same text twice a second kept screen readers (and `uiautomator`) from ever seeing it idle.
     */
    fun refresh() {
        val s = service()
        val noteShows = if (s == null) View.VISIBLE else View.GONE
        if (note.visibility != noteShows) note.visibility = noteShows
        if (s == null) return
        val c = s.currentConfig
        if (c != cfg) load(c)
        map.headYaw = s.headYaw
        map.fovH = fovFromDiagonal(c.fovDiagonal, if (c.stereo) 1920.0 / 1080 else 16.0 / 9).first
        hide.setIfChanged(if (s.hidden) R.string.show_screens else R.string.hide_screens)
        stereo.setIfChanged(if (c.stereo) R.string.stereo_on else R.string.stereo_off)
        for ((m, b) in modes) (if (m == c.mode) Colours.ACCENT else Colours.TEXT).let { if (b.currentTextColor != it) b.setTextColor(it) }
    }

    private fun TextView.setIfChanged(res: Int) {
        val t = context.getString(res)
        if (text.toString() != t) text = t
    }

    private fun load(c: Config) {
        val old = cfg
        cfg = c
        val shown = c.workspaces.map { it.name } to c.currentWorkspace
        if (shown != spacesShown) buildSpaces(c, shown)
        map.screens = c.screens
        if (selected != TRACKING && selected !in c.screens.indices) selected = if (c.screens.isEmpty()) TRACKING else 0
        map.selected = selected
        val sameShape = old != null && old.screens.size == c.screens.size && old.screens.map { it.name } == c.screens.map { it.name }
        if (!sameShape || chips.childCount == 0 || editor.childCount == 0) rebuild() else syncEditor(c)
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val rebuildTask = Runnable { cfg?.let { buildChips(it); buildEditor(it) } }

    /**
     * Rebuilds the chips and the editor once the current event is done: an edit can come from a
     * view being removed (a name field losing focus), and views can't be removed mid-dispatch.
     */
    private fun rebuild() {
        main.removeCallbacks(rebuildTask)
        main.post(rebuildTask)
    }

    private fun select(i: Int) {
        selected = i
        map.selected = if (i == TRACKING) -1 else i
        rebuild()
    }

    private fun edit(f: (Config) -> Config) {
        val c = cfg ?: return
        val n = f(c)
        service()?.applyConfig(n)
        load(n)
        // a mirror screen just came (the mirror layout, a workspace, "mirror" typed as a source): ask to
        // capture the phone's screen now. Otherwise nothing shows on the glasses until the user finds
        // the screen's "Show the phone's screen" button. Not while capturing: the capture shows it.
        if (mirrors(n) > mirrors(c) && service()?.capturingPhone != true) askMirror?.invoke()
    }

    private fun mirrors(c: Config) = c.screens.count { it.sourceSpec is Source.Mirror }

    private fun editScreen(i: Int, f: (ScreenConfig) -> ScreenConfig) = edit { c ->
        if (i !in c.screens.indices) c else c.copy(screens = c.screens.mapIndexed { k, s -> if (k == i) f(s) else s })
    }

    private fun buildSpaces(c: Config, shown: Pair<List<String>, String?>) {
        spacesShown = shown
        spaces.removeAllViews()
        spaces.addView(label(R.string.workspaces))
        if (c.workspaces.isEmpty()) spaces.addView(label(R.string.workspaces_none))
        for (w in c.workspaces) {
            spaces.addView(button(w.name, "workspace.${w.name}") {
                spaceName.setText(w.name)
                edit { it.openWorkspace(w.name) }
                select(0)
            }.apply { setTextColor(if (w.name == shown.second) Colours.ACCENT else Colours.TEXT) })
        }
    }

    private fun buildChips(c: Config) {
        chips.removeAllViews()
        c.screens.forEachIndexed { i, sc ->
            chips.addView(button(sc.name, "chip.$i") { select(i) }.apply { setTextColor(if (i == selected) Colours.ACCENT else Colours.TEXT) })
        }
        chips.addView(button("+", "chip.add") {
            edit { it.copy(screens = it.screens + Panel.newScreen(it.screens)) }
            select((cfg?.screens?.size ?: 1) - 1)
        }.apply { contentDescription = context.getString(R.string.add_screen) })
        chips.addView(button(context.getString(R.string.tracking), "chip.tracking") { select(TRACKING) }
            .apply { setTextColor(if (selected == TRACKING) Colours.ACCENT else Colours.TEXT) })
    }

    private fun buildEditor(c: Config) {
        editor.removeAllViews()
        enabledBox = null
        rowsFor = selected
        if (selected == TRACKING) {
            rows = Panel.GLOBAL.map { s ->
                SliderRow(context, s, "global.${s.key}") { v -> edit { Panel.set(it, s.key, v) } }.also { it.set(Panel.get(c, s.key)); editor.addView(it) }
            }
            editor.addView(CheckBox(context).apply {
                setText(R.string.recenter_pitch)
                setTextColor(Colours.TEXT)
                tag = "global.recenter_pitch"
                isChecked = c.recenterPitch
                setOnCheckedChangeListener { _, on -> edit { it.copy(recenterPitch = on) } }
            })
            // L7 (12.5): steer with the phone's own motion sensor instead of the glasses'
            editor.addView(CheckBox(context).apply {
                setText(R.string.phone_tracker)
                setTextColor(Colours.TEXT)
                tag = "global.phone_tracker"
                isChecked = c.tracker == "phone"
                setOnCheckedChangeListener { _, on -> edit { it.copy(tracker = if (on) "phone" else "auto") } }
            })
            return
        }
        val i = selected
        val sc = c.screens[i]
        val enabled = CheckBox(context).apply {
            setText(R.string.screen_shown)
            setTextColor(Colours.TEXT)
            tag = "screen.enabled"
            isChecked = sc.enabled
            setOnCheckedChangeListener { _, on -> editScreen(i) { it.copy(enabled = on) } }
        }
        enabledBox = enabled
        val name = field(sc.name, "screen.name", R.string.screen_name) { v -> if (v.isNotBlank()) editScreen(i) { it.copy(name = v.trim()) } }
        val remove = button(context.getString(R.string.remove), "screen.remove") {
            edit { it.copy(screens = it.screens.filterIndexed { k, _ -> k != i }) }
            select(if (i > 0) i - 1 else if ((cfg?.screens?.size ?: 0) > 0) 0 else TRACKING)
        }
        editor.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(enabled)
            addView(name, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(remove)
        })
        val source = field(sc.source, "screen.source", R.string.screen_source) { v -> if (v.isNotBlank()) editScreen(i) { it.copy(source = v.trim()) } }
        val resolutions = (Panel.RESOLUTIONS + (sc.widthPx to sc.heightPx)).distinct()
        val res = Spinner(context).apply {
            tag = "screen.resolution"
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, resolutions.map { (w, h) -> "$w×$h" })
            setSelection(resolutions.indexOf(sc.widthPx to sc.heightPx))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    val (w, h) = resolutions[pos]
                    if (cfg?.screens?.getOrNull(i)?.let { it.widthPx != w || it.heightPx != h } == true) editScreen(i) { it.copy(widthPx = w, heightPx = h) }
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        editor.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(source, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            pickFile?.let { pick ->
                addView(button(context.getString(R.string.pick_file), "screen.file") { pick { src -> editScreen(i) { it.copy(source = src) } } })
            }
            addView(res)
        })
        if (sc.sourceSpec is Source.Mirror) askMirror?.let { ask ->
            editor.addView(button(context.getString(R.string.share_phone_screen), "screen.mirror") { ask() })
        }
        rows = Panel.SCREEN.map { s ->
            SliderRow(context, s, "screen.${s.key}") { v -> editScreen(i) { Panel.set(it, s.key, v) } }.also { it.set(Panel.get(sc, s.key)); editor.addView(it) }
        }
    }

    /** The same screen or settings changed elsewhere (the map, a drag): show the new values. */
    private fun syncEditor(c: Config) {
        // a screen picked on the map and dragged at once: the rows are still the old selection's
        if (rowsFor != selected) { rebuild(); return }
        if (selected == TRACKING) {
            rows.forEach { it.set(Panel.get(c, it.slider.key)) }
            return
        }
        val sc = c.screens.getOrNull(selected) ?: return
        rows.forEach { it.set(Panel.get(sc, it.slider.key)) }
        enabledBox?.let { if (it.isChecked != sc.enabled) rebuild() }
    }

    private fun field(value: String, tag: String, hint: Int, onDone: (String) -> Unit) = EditText(context).apply {
        setText(value)
        this.tag = tag
        this.hint = context.getString(hint)
        setTextColor(Colours.TEXT)
        setHintTextColor(Colours.DIM)
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_ACTION_DONE
        setOnEditorActionListener { v, _, _ ->
            onDone(v.text.toString())
            context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(v.windowToken, 0)
            v.clearFocus()
            false
        }
        setOnFocusChangeListener { v, has -> if (!has) (v as EditText).text.toString().takeIf { it != value }?.let(onDone) }
    }

    private fun button(text: Int, tag: String, onClick: () -> Unit) = button(context.getString(text), tag, onClick)

    private fun button(text: String, tag: String, onClick: () -> Unit) = Button(context).apply {
        this.text = text
        this.tag = tag
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    private fun label(text: Int) = TextView(context).apply { setText(text); setTextColor(Colours.DIM); setPadding(0, 0, dp(6), 0) }

    private fun bar(vararg views: View) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        views.forEach { addView(it) }
    }

    private fun modeLabel(m: String) = when (m) {
        "anchored" -> R.string.mode_anchored
        "follow" -> R.string.mode_follow
        else -> R.string.mode_locked
    }

    /** Where the map draws the viewer and a screen's middle, on the phone's screen (tests drag them). */
    fun mapGeometry(): List<String> {
        val loc = IntArray(2)
        map.getLocationOnScreen(loc)
        val m = map.map
        val out = mutableListOf("map.origin\t${loc[0] + m.originX}\t${loc[1] + m.originY}\t${m.scale}")
        cfg?.screens?.forEachIndexed { i, sc ->
            val (x, y) = m.handle(sc)
            out += "map.handle.$i\t${loc[0] + x}\t${loc[1] + y}"
        }
        return out
    }

    companion object {
        const val TRACKING = -1
    }
}
