package dev.shellcase.host

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.text.util.Linkify
import android.view.*
import android.widget.*

class MainActivity : Activity() {
    private val host by lazy { CortexHost(this) }
    private val ink = Color.rgb(236, 243, 244)
    private val muted = Color.rgb(172, 188, 193)
    private val mint = Color.rgb(113, 230, 192)
    private val night = Color.rgb(12, 18, 22)
    private val panel = Color.rgb(25, 34, 40)
    private val accent = Color.rgb(27, 55, 51)
    private val stroke = Color.rgb(47, 62, 70)
    private val main = Handler(Looper.getMainLooper())
    private lateinit var body: LinearLayout
    private lateinit var tabs: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var badge: TextView
    private var page = 0
    private var lastState = ""
    private var seen: Session? = null
    private var console: Dialog? = null
    private var refreshConsole: (() -> Unit)? = null
    private val filesAllowed get() = Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()
    private val idle get() = !HostService.busy
    private val stopped get() = !HostService.running

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun shape(color: Int, radius: Int, line: Int = 0) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (line != 0) setStroke(dp(1), line)
    }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }

    private fun <T : View> LinearLayout.add(view: T, top: Int = 0, weight: Float = 0f): T {
        val width = if (orientation == LinearLayout.VERTICAL) -1 else if (weight > 0) 0 else -2
        addView(view, LinearLayout.LayoutParams(width, -2, weight).apply { topMargin = dp(top) })
        return view
    }

    private fun label(value: String, size: Int = 15, color: Int = ink, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setLineSpacing(dp(2).toFloat(), 1f)
        }

    private fun LinearLayout.note(value: String) = add(label(value, 14, muted), 7)
    private fun LinearLayout.action(title: String, enabled: Boolean = true, primary: Boolean = false,
                                    onClick: () -> Unit) {
        add(Button(this@MainActivity).apply {
            isAllCaps = false
            text = title
            textSize = 15f
            minHeight = dp(48)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            setTextColor(if (primary) night else mint)
            background = shape(if (primary) mint else accent, 12)
            isEnabled = enabled
            alpha = if (enabled) 1f else 0.48f
            setOnClickListener { onClick() }
        }, 12)
    }

    private fun card(title: String, tag: String = "", content: LinearLayout.() -> Unit) {
        val box = body.add(column(), 14)
        box.setPadding(dp(18), dp(17), dp(18), dp(18))
        box.background = shape(panel, 19, stroke)
        val heading = box.add(row())
        heading.add(label(title, 19, ink, true), weight = 1f)
        if (tag.isNotEmpty()) heading.add(label(tag, 13, mint, true))
        box.content()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = savedInstanceState?.getInt("page") ?: 0
        val root = column()
        root.setBackgroundColor(night)
        root.setOnApplyWindowInsetsListener { v, insets ->
            @Suppress("DEPRECATION")
            v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            insets
        }
        val header = root.add(row())
        header.setPadding(dp(20), dp(22), dp(20), dp(20))
        header.addView(ImageView(this).apply { setImageResource(R.drawable.ic_shellcase) }, dp(36), dp(36))
        header.add(label("Shellcase", 24, ink, true), weight = 1f).setPadding(dp(10), 0, 0, 0)
        badge = header.add(label("", 13, mint, true))
        badge.setPadding(dp(12), dp(6), dp(12), dp(6))
        tabs = root.add(row())
        tabs.setPadding(dp(20), 0, dp(20), dp(4))
        scroll = root.add(ScrollView(this), weight = 1f)
        body = column()
        body.setPadding(dp(18), 0, dp(18), dp(28))
        scroll.addView(body)
        setContentView(root)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("page", page)
        super.onSaveInstanceState(outState)
    }

    // Only the visible activity observes service state. Recreate from disk after process death.
    private val tick = object : Runnable {
        override fun run() {
            val session = HostService.task
            val key = "$page/${HostService.server?.status}/$session/${session?.done}/$filesAllowed"
            if (lastState != key) {
                lastState = key
                render()
            }
            if (session != null && seen !== session) showSession(session)
            refreshConsole?.invoke()
            main.postDelayed(this, 350)
        }
    }

    override fun onResume() {
        super.onResume()
        lastState = ""
        tick.run()
    }

    override fun onPause() {
        main.removeCallbacks(tick)
        super.onPause()
    }

    override fun onDestroy() {
        console?.dismiss()
        super.onDestroy()
    }

    private fun start(job: Job, input: String = "") {
        HostService.launch(this, job, input)
        if (Build.VERSION.SDK_INT >= 33 && job == Job.SERVE &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    private fun render() {
        val server = HostService.server
        val ready = host.ready
        badge.text = if (stopped) "Offline" else server!!.status
        badge.background = shape(if (server?.online == true) accent else panel, 24)
        badge.setTextColor(if (server?.online == true) mint else muted)
        tabs.removeAllViews()
        listOf("Host", "Connect", "Tools").forEachIndexed { index, text ->
            val selected = page == index
            tabs.add(label(text, 15, if (selected) mint else muted, selected), weight = 1f).apply {
                gravity = Gravity.CENTER
                minHeight = dp(48)
                if (selected) background = shape(accent, 13)
                isSelected = selected
                setOnClickListener { page = index; render(); scroll.scrollTo(0, 0) }
            }
        }
        body.removeAllViews()
        HostService.task?.let {
            body.action(if (it.done) "Last result  ·  ${it.job.title}" else "In progress  ·  ${it.job.title}") {
                showSession(it)
            }
        }
        when (page) {
            0 -> hostPage(ready)
            1 -> connectPage(server)
            2 -> toolsPage(ready)
        }
    }

    private fun hostPage(ready: Boolean) {
        val server = HostService.server
        card("Phone environment", if (ready) "Ready" else "ARM64") {
            if (!ready) {
                note("Unpack Cortex’s Ubuntu runtime in private storage. Your existing Cortex installation stays separate.")
                action("Set up Ubuntu", idle, true) { start(Job.SETUP) }
            } else {
                note("Ubuntu runs locally with Cortex 1.30.6. Your workspace stays on this phone.")
                add(label(host.storage.resolve("workspace").canonicalPath, 13, mint), 10).apply {
                    typeface = Typeface.MONOSPACE
                    setTextIsSelectable(true)
                }
            }
        }
        card("T3 server", "0.1.16") {
            if (!host.t3) {
                note("Download the Linux ARM64 server from GitHub. Shellcase checks the archive before installation.")
                action("Install T3  ·  183 MB", ready && idle, ready) { start(Job.T3) }
            } else {
                note("Once started, T3 keeps running when you leave this screen. Android can still stop the app.")
                add(label(ADDRESS, 14, mint), 10).setTextIsSelectable(true)
                if (stopped && server != null && server.status != "Stopped") note(server.status)
                if (stopped) action("Start server", idle, true) { start(Job.SERVE) }
                else action("Stop server", server?.cancelled != true) { server?.stop() }
            }
        }
        card("Codex", "0.178.0") {
            if (!host.codex) {
                note("Install the CLI from npm plus Python, venv and Git from Ubuntu. Stop T3 before installing.")
                action("Install Codex  ·  162 MB + packages", ready && idle && stopped) { start(Job.CODEX) }
            } else {
                note(if (host.catalog) "Direct tools and hosted search load on server start."
                    else "Sign in, refresh providers in T3, then restart the server to load direct tools and hosted search.")
                action("Sign in with device code", idle) { start(Job.LOGIN) }
                action("Check sign-in", idle) { start(Job.CHECK) }
            }
        }
    }

    private fun connectPage(server: Session?) {
        card("Direct pairing", "This phone") {
            note("Add this environment in T3 Code using the local address and a single-use token. Anyone with the token can pair while it’s valid.")
            add(label(ADDRESS, 15, mint), 12).setTextIsSelectable(true)
            if (server?.online != true) note("Start the server on the Host tab first.")
            action("Create 5-minute token", idle && server?.online == true, true) { start(Job.PAIR) }
        }
        card("T3 Connect", "Experimental") {
            note("Link this phone to your T3 account for remote access. The CLI may request a tunnel download. Stop T3 before linking and start it again afterward.")
            action("Link with T3 Connect", idle && stopped && host.t3) { start(Job.LINK) }
            if (host.t3) {
                action("Check connection", idle) { start(Job.STATUS) }
                action("Disconnect account", idle && stopped) {
                    AlertDialog.Builder(this@MainActivity).setTitle("Disconnect T3 Connect?")
                        .setMessage("Disable remote access through Connect and clear the T3 account authorization for this environment.")
                        .setPositiveButton("Disconnect") { _, _ -> start(Job.LOGOUT) }
                        .setNegativeButton("Cancel", null).show()
                }
            }
        }
    }

    private fun toolsPage(ready: Boolean) {
        card("Command lab", "Bash") {
            note("Run a command in the private workspace. It has the same Android access as Shellcase.")
            action("Run a command", ready && idle, true) { commandDialog() }
        }
        card("Shared files", if (filesAllowed) "Allowed" else "Optional") {
            note("All files access lets every process here read and change shared files, including Downloads. Codex approvals are separate.")
            if (Build.VERSION.SDK_INT >= 30) action("Manage Android access") {
                runCatching { startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:$packageName"))) }.onFailure { message("Open All files access in Android Settings.") }
            } else note("Requires Android 11 or later.")
        }
        card("Agent guidance", "Optional") {
            note("Review the Android notes before adding them to the user-level AGENTS.md in this Codex home.")
            action("Review agent notes", ready && idle) { guideDialog() }
        }
        body.note("Shellcase 0.1  /  Cortex 1.30.6  /  ARM64")
    }

    private fun commandDialog() {
        val input = EditText(this).apply {
            typeface = Typeface.MONOSPACE
            minLines = 3
            setText("uname -m && pwd && nproc")
            selectAll()
            isSaveEnabled = false
        }
        AlertDialog.Builder(this).setTitle("Run in Ubuntu").setView(input)
            .setPositiveButton("Run") { _, _ ->
                if (input.text.isNotBlank()) start(Job.RUN, input.text.toString())
            }.setNegativeButton("Cancel", null).show()
    }

    private fun message(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun guideDialog() {
        runCatching {
            val notes = assets.open("agent-notes.md").bufferedReader().use { it.readText() }
            val guide = AgentGuide(host.storage.resolve("codex-home"), notes)
            val action = if (guide.installed) "Remove section" else "Add section"
            AlertDialog.Builder(this).setTitle("Codex · AGENTS.md").setMessage(guide.section)
                .setPositiveButton(action) { _, _ ->
                    runCatching { guide.apply() }.onSuccess { message("AGENTS.md updated for new sessions.") }
                        .onFailure { message(it.message.orEmpty()) }
                }.setNegativeButton("Cancel", null).show()
        }.onFailure { message(it.message.orEmpty()) }
    }

    private fun showSession(session: Session) {
        console?.dismiss()
        seen = session
        val dialog = Dialog(this)
        console = dialog
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val content = column()
        content.background = shape(panel, 20)
        content.setPadding(dp(18), dp(18), dp(18), dp(16))
        content.add(label(session.job.title, 20, ink, true))
        val status = content.add(label("", 14, mint), 6)
        val log = content.add(ScrollView(this), 10)
        log.layoutParams.height = minOf(dp(255), resources.displayMetrics.heightPixels / 3)
        val text = label("", 13).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            isSaveEnabled = false
            if (session.job == Job.LOGIN || session.job == Job.LINK) autoLinkMask = Linkify.WEB_URLS
        }
        log.addView(text)
        val prompt = content.add(row())
        val input = prompt.add(EditText(this).apply {
            hint = "Reply to prompt"
            isSingleLine = true
            isSaveEnabled = false
        }, weight = 1f)
        prompt.add(Button(this).apply {
            this.text = "Send"
            setOnClickListener { session.send(input.text.toString()); input.text.clear() }
        })
        content.action("Stop") { session.stop() }
        val stop = content.getChildAt(content.childCount - 1)
        content.action("Hide") { if (session.done) HostService.clear(session); dialog.dismiss() }
        val close = content.getChildAt(content.childCount - 1) as Button
        dialog.setContentView(content)
        dialog.window!!.apply {
            addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout(resources.displayMetrics.widthPixels - dp(28), -2)
        }
        val escapes = Regex("\u001B\\[[0-?]*[ -/]*[@-~]")
        var previous: String? = null
        refreshConsole = {
            if (HostService.task !== session) dialog.dismiss()
            else {
                if (status.text != session.status) status.text = session.status
                prompt.visibility = if (!session.done && session.process != null &&
                    session.job in listOf(Job.RUN, Job.LINK)) View.VISIBLE else View.GONE
                stop.visibility = if (session.done || !session.canStop) View.GONE else View.VISIBLE
                val buttonText = if (session.done) "Close & clear" else "Hide"
                if (close.text != buttonText) close.text = buttonText
                if (previous != session.output) {
                    previous = session.output
                    text.text = session.output.replace(escapes, "").replace("\r", "")
                    log.post { log.fullScroll(View.FOCUS_DOWN) }
                }
            }
        }
        dialog.setOnDismissListener { if (console === dialog) { console = null; refreshConsole = null } }
        refreshConsole?.invoke()
        dialog.show()
    }
}
