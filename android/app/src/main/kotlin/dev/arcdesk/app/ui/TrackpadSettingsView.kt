package dev.arcdesk.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import dev.arcdesk.app.R
import dev.arcdesk.app.input.EdgeScroll
import dev.arcdesk.app.input.PinchAction
import dev.arcdesk.app.input.TrackpadAction
import dev.arcdesk.app.input.TrackpadSettings
import dev.arcdesk.core.Slider

/**
 * The trackpad's settings (execution plan 9.6): what each gesture does, and how fast. Every change
 * goes to [onChange] at once. Views carry tags for the tests: `trackpad.<setting>`.
 */
@SuppressLint("ViewConstructor")     // built in code only
class TrackpadSettingsView(
    context: Context,
    initial: TrackpadSettings,
    private val onChange: (TrackpadSettings) -> Unit,
) : ScrollView(context) {
    private var s = initial
    private val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(8), dp(8), dp(8)) }

    init {
        setBackgroundColor(Colours.BG)
        addView(box)
        build()
    }

    /** Shows [v] (set elsewhere: an extra, the defaults). */
    fun show(v: TrackpadSettings) {
        s = v
        build()
    }

    private fun change(f: (TrackpadSettings) -> TrackpadSettings) {
        val n = f(s)
        if (n == s) return
        s = n
        onChange(n)
    }

    private fun build() {
        box.removeAllViews()
        box.addView(TextView(context).apply { setText(R.string.trackpad_help); setTextColor(Colours.DIM); setPadding(0, 0, 0, dp(8)) })
        box.addView(SliderRow(context, POINTER, "trackpad.pointerSpeed") { v -> change { it.copy(pointerSpeed = v) } }.also { it.set(s.pointerSpeed) })
        check(R.string.acceleration, "trackpad.acceleration", s.acceleration) { on -> change { it.copy(acceleration = on) } }
        box.addView(SliderRow(context, SCROLL, "trackpad.scrollSpeed") { v -> change { it.copy(scrollSpeed = v) } }.also { it.set(s.scrollSpeed) })
        check(R.string.natural_scroll, "trackpad.naturalScroll", s.naturalScroll) { on -> change { it.copy(naturalScroll = on) } }
        check(R.string.inertia, "trackpad.inertia", s.inertia) { on -> change { it.copy(inertia = on) } }
        check(R.string.tap_drag, "trackpad.tapDrag", s.tapDrag) { on -> change { it.copy(tapDrag = on) } }
        check(R.string.hold_right_click, "trackpad.holdRightClick", s.holdRightClick) { on -> change { it.copy(holdRightClick = on) } }
        choice(R.string.edge_scroll, "trackpad.edgeScroll", EdgeScroll.values().toList(), s.edgeScroll, { it.label }) { v -> change { it.copy(edgeScroll = v) } }
        choice(R.string.pinch, "trackpad.pinch", PinchAction.values().toList(), s.pinch, { it.label }) { v -> change { it.copy(pinch = v) } }
        val actions = TrackpadAction.values().toList()
        choice(R.string.three_up, "trackpad.threeUp", actions, s.threeUp, { it.label }) { v -> change { it.copy(threeUp = v) } }
        choice(R.string.three_down, "trackpad.threeDown", actions, s.threeDown, { it.label }) { v -> change { it.copy(threeDown = v) } }
        choice(R.string.three_tap, "trackpad.threeTap", actions, s.threeTap, { it.label }) { v -> change { it.copy(threeTap = v) } }
        box.addView(Button(context).apply {
            setText(R.string.trackpad_defaults)
            tag = "trackpad.defaults"
            isAllCaps = false
            setOnClickListener { val d = TrackpadSettings(); if (d != s) { s = d; onChange(d); build() } }
        })
    }

    private fun check(text: Int, tag: String, on: Boolean, set: (Boolean) -> Unit) {
        box.addView(CheckBox(context).apply {
            setText(text)
            setTextColor(Colours.TEXT)
            this.tag = tag
            isChecked = on
            setOnCheckedChangeListener { _, v -> set(v) }
        })
    }

    private fun <T> choice(text: Int, tag: String, all: List<T>, now: T, label: (T) -> String, set: (T) -> Unit) {
        val spinner = Spinner(context).apply {
            this.tag = tag
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, all.map(label))
            setSelection(all.indexOf(now))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) { set(all[pos]) }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        box.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply { setText(text); setTextColor(Colours.DIM) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(spinner)
        })
    }

    private companion object {
        val POINTER = Slider("pointerSpeed", "Pointer", TrackpadSettings.POINTER_SPEED.start, TrackpadSettings.POINTER_SPEED.endInclusive, 0.1)
        val SCROLL = Slider("scrollSpeed", "Scroll", TrackpadSettings.SCROLL_SPEED.start, TrackpadSettings.SCROLL_SPEED.endInclusive, 0.05)
    }
}
