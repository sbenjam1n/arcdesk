package dev.arcdesk.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import dev.arcdesk.app.ArcDeskService
import dev.arcdesk.app.R
import dev.arcdesk.core.Host
import dev.arcdesk.core.net.WakeOnLan

/**
 * Hosts and connections (execution plan 5.9, index R§16): each saved host with how its connection
 * is, host keys waiting to be trusted, a field to store a password (encrypted, 5.10), and a form
 * to add, change or remove hosts. While it shows, it looks for VNC and SSH servers on the network
 * and offers to add them, and hosts with a MAC address can be woken (5.11). Tags for tests:
 * `hostkey.trust.<n>`, `host.<id>.password`, `host.<id>.password.save`, `host.<id>.forget`,
 * `host.<id>.wake`, `host.<id>.edit`, `host.<id>.remove`, `host.add`, `found.<n>.add`, and
 * `form.<field>`, `form.save`, `form.cancel`.
 */
@SuppressLint("ViewConstructor")     // built in code only, never from a layout file
class HostsView(context: Context, private val service: () -> ArcDeskService?) : ScrollView(context) {
    private val root = LinearLayout(context)
    private var shown: List<Any?>? = null
    private val states = HashMap<String, TextView>()
    /** The host the form edits: "" for a new one; null when the form is closed. */
    private var editing: String? = null
    /** A new host's starting values (from a server found on the network). */
    private var draft: Host? = null

    init {
        setBackgroundColor(Colours.BG)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(12), dp(8), dp(12), dp(8))
        addView(root)
    }

    /** Called twice a second while the tab shows. Rebuilds only when hosts or host keys change. */
    fun refresh() {
        main.removeCallbacks(refreshTask)
        main.post(refreshTask)
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val refreshTask = Runnable { update() }

    private fun update() {
        val s = service()
        s?.discover()
        val hosts = s?.hostStates().orEmpty()
        val keys = s?.pendingHostKeys().orEmpty()
        // servers found that aren't saved hosts yet
        val found = s?.discovered.orEmpty().filter { f ->
            f.address != null && hosts.none { it.host.kind == f.kind && it.host.address == f.address && it.host.effectivePort == f.port }
        }
        val key = listOf(s == null, hosts.map { it.host to it.hasPassword }, keys, editing, found)
        if (key != shown) {
            shown = key
            build(s, hosts, keys, found)
        }
        for (h in hosts) states[h.host.id]?.let { tv ->           // changes only: see PanelView.refresh
            if (tv.text.toString() != h.state) tv.text = h.state
            val colour = if (h.state.startsWith("connected")) Colours.OK else Colours.DIM
            if (tv.currentTextColor != colour) tv.setTextColor(colour)
        }
    }

    private fun build(s: ArcDeskService?, hosts: List<ArcDeskService.HostState>, keys: List<String>, found: List<dev.arcdesk.app.net.Discovery.Found>) {
        root.removeAllViews()
        states.clear()
        if (s == null) {
            root.addView(text(context.getString(R.string.panel_needs_service), Colours.WARN))
            return
        }
        if (keys.isNotEmpty()) {
            root.addView(heading(R.string.host_keys_to_trust))
            keys.forEachIndexed { n, k ->
                val (where, type, fp) = k.split(' ').let { Triple(it[0], it.getOrElse(1) { "" }, it.getOrElse(2) { "" }) }
                root.addView(text("$where  $type\n$fp", Colours.TEXT).apply { setTextIsSelectable(true) })
                root.addView(button(R.string.trust, "hostkey.trust.$n") { s.trustHostKey(fp); refresh() })
            }
        }
        root.addView(heading(R.string.hosts))
        for (h in hosts) {
            val host = h.host
            val where = "${host.kind}  ${if (host.user.isNotEmpty()) host.user + "@" else ""}${host.address}:${host.effectivePort}"
            root.addView(text("${host.id}   $where", Colours.TEXT))
            states[host.id] = text(h.state, Colours.DIM).apply { tag = "host.${host.id}.state" }.also { root.addView(it) }
            val pw = EditText(context).apply {
                tag = "host.${host.id}.password"
                hint = context.getString(if (h.hasPassword) R.string.password_stored else R.string.password)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                typeface = android.graphics.Typeface.DEFAULT        // a password field's hint is otherwise monospaced
                setTextColor(Colours.TEXT)
                setHintTextColor(Colours.DIM)
                isSingleLine = true
            }
            val save = button(R.string.save, "host.${host.id}.password.save") {
                val e = pw.text
                if (e.isEmpty()) return@button
                val chars = CharArray(e.length).also { android.text.TextUtils.getChars(e, 0, e.length, it, 0) }
                e.clear()
                s.setPassword(host, chars)
                chars.fill('\u0000')
                hideKeyboard()
                refresh()
            }
            root.addView(row(pw to 1f, save to 0f))
            val actions = mutableListOf<View>()
            if (h.hasPassword) actions += button(R.string.forget_password, "host.${host.id}.forget") { s.setPassword(host, null); refresh() }
            if (host.wolMac.isNotBlank()) actions += button(R.string.wake, "host.${host.id}.wake") { s.wakeNow(host) }
            // Mode D (11.5): the screens `arcdesk host` is making on that computer, where it puts them
            if (host.kind == "ssh") actions += button(R.string.screens_from_host, "host.${host.id}.layout") { s.screensFromHost(host.id) }
            actions += button(R.string.edit, "host.${host.id}.edit") { editing = host.id; refresh() }
            actions += button(R.string.remove, "host.${host.id}.remove") {
                s.applyConfig(s.currentConfig.copy(hosts = s.currentConfig.hosts.filter { it.id != host.id }))
                refresh()
            }
            root.addView(row(*actions.map { it to 1f }.toTypedArray()))
        }
        if (editing == null) root.addView(button(R.string.add_host, "host.add") { editing = ""; draft = null; refresh() })
        else root.addView(form(s, s.currentConfig.host(editing!!)))
        root.addView(heading(R.string.found_hosts))
        if (found.isEmpty()) root.addView(text(context.getString(R.string.looking_for_hosts), Colours.DIM))
        found.forEachIndexed { n, f ->
            root.addView(row(
                text("${f.name}\n${f.kind}  ${f.address}:${f.port}", Colours.TEXT).apply { tag = "found.$n" } to 1f,
                button(R.string.add, "found.$n.add") {
                    val id = f.name.lowercase().replace(Regex("[^a-z0-9._-]+"), "-").trim('-').ifEmpty { f.kind }
                    val port = if (f.port == (if (f.kind == "ssh") 22 else 5900)) 0 else f.port
                    // macOS Screen Sharing asks for a Mac user's login
                    draft = Host(id, f.kind, f.address ?: "", port, label = f.name, security = "auto")
                    editing = ""
                    refresh()
                } to 0f,
            ))
        }
    }

    private fun form(s: ArcDeskService, host: Host?): View {
        val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Colours.CARD); setPadding(dp(8), dp(8), dp(8), dp(8)) }
        box.addView(heading(if (host == null) R.string.add_host else R.string.edit_host))
        val start = host ?: draft
        val id = input("form.id", R.string.host_id, start?.id ?: "")
        val kinds = Host.KINDS.toList()
        val kind = Spinner(context).apply {
            tag = "form.kind"
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, kinds)
            setSelection(kinds.indexOf(start?.kind ?: "vnc").coerceAtLeast(0))
        }
        val address = input("form.address", R.string.host_address, start?.address ?: "")
        val port = input("form.port", R.string.host_port, start?.port?.takeIf { it > 0 }?.toString() ?: "").apply { inputType = InputType.TYPE_CLASS_NUMBER }
        val user = input("form.user", R.string.host_user, start?.user ?: "")
        val command = input("form.command", R.string.host_command, start?.command ?: "")
        val security = input("form.security", R.string.host_security, start?.security ?: "auto")
        val wol = input("form.wol", R.string.host_wol, start?.wolMac ?: "")
        listOf(id, kind, address, port, user, command, security, wol).forEach { box.addView(it) }
        val error = text("", Colours.WARN)
        box.addView(error)
        box.addView(row(
            button(R.string.save, "form.save") {
                val newId = id.text.toString().trim()
                val h = (start ?: Host(newId, kinds[kind.selectedItemPosition], "")).copy(
                    id = newId, kind = kinds[kind.selectedItemPosition], address = address.text.toString().trim(),
                    port = port.text.toString().trim().toIntOrNull() ?: 0, user = user.text.toString().trim(),
                    command = command.text.toString(), security = security.text.toString().trim().ifEmpty { "auto" },
                    wolMac = wol.text.toString().trim(),
                )
                val others = s.currentConfig.hosts.filter { it.id != host?.id }
                val problem = when {
                    newId.isEmpty() || !Regex("[A-Za-z0-9._-]+").matches(newId) -> context.getString(R.string.host_bad_id)
                    others.any { it.id == newId } -> context.getString(R.string.host_duplicate_id)
                    h.address.isEmpty() -> context.getString(R.string.host_no_address)
                    h.wolMac.isNotEmpty() && runCatching { WakeOnLan.parseMac(h.wolMac) }.isFailure -> context.getString(R.string.host_bad_mac)
                    else -> null
                }
                if (problem != null) { error.text = problem; return@button }
                val hosts = s.currentConfig.hosts.toMutableList()
                val at = hosts.indexOfFirst { it.id == host?.id }
                if (at >= 0) hosts[at] = h else hosts += h
                s.applyConfig(s.currentConfig.copy(hosts = hosts))
                editing = null
                draft = null
                hideKeyboard()
                refresh()
            } to 0f,
            button(R.string.cancel, "form.cancel") { editing = null; draft = null; refresh() } to 0f,
        ))
        return box
    }

    private fun hideKeyboard() {
        context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(windowToken, 0)
        findFocus()?.clearFocus()
    }

    private fun input(tag: String, hint: Int, value: String) = EditText(context).apply {
        this.tag = tag
        this.hint = context.getString(hint)
        setText(value)
        setTextColor(Colours.TEXT)
        setHintTextColor(Colours.DIM)
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    }

    private fun heading(text: Int) = TextView(context).apply {
        setText(text)
        setTextColor(Colours.DIM)
        isAllCaps = true
        setPadding(0, dp(12), 0, dp(4))
    }

    private fun text(s: String, colour: Int) = TextView(context).apply { text = s; setTextColor(colour) }

    private fun button(text: Int, tag: String, onClick: () -> Unit) = Button(context).apply {
        setText(text)
        this.tag = tag
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    private fun row(vararg views: Pair<View, Float>) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        for ((v, w) in views) addView(v, if (w > 0) LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, w) else LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }
}
