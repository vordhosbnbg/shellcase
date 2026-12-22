package com.vordhosbn.shellcase.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.provider.Settings
import android.widget.LinearLayout
import com.vordhosbn.shellcase.R
import com.vordhosbn.shellcase.nfc.NfcHost
import com.vordhosbn.shellcase.nfc.NfcRequest
import com.vordhosbn.shellcase.nfc.NfcSession
import com.vordhosbn.shellcase.nfc.Tap
import com.vordhosbn.shellcase.nfc.hex
import com.vordhosbn.shellcase.nfc.incompatibility
import com.vordhosbn.shellcase.nfcHost
import org.json.JSONObject

internal class NfcSheet(activity: Activity) : Sheets(activity) {
    private val host get() = activity.nfcHost
    private var rows: LinearLayout? = null
    private var last: State? = null

    private data class State(
        val enabled: Boolean, val reader: NfcSession<Tag>?, val tag: Tap<Tag>?,
        val request: NfcRequest<Tag>?, val target: Tap<Tag>?, val approved: Boolean,
        val outcome: String?, val settings: NfcHost.SettingsRequest?
    )

    fun refresh(force: Boolean): String {
        if (!host.supported || host.socket == null) return "NFC unavailable"
        val settings = host.pendingSettings()
        rows?.let { container ->
            val enabled = host.enabled
            if (!enabled && host.session != null) pause()
            val reader = host.session
            val request = reader?.pending
            val state = State(enabled, reader, reader?.latest, request, request?.target,
                request?.approved == true, reader?.outcome, settings)
            if (force || state != last) render(container, state)
            last = state
        }
        return when {
            settings != null -> "Confirmation needed"
            host.session != null -> "Reader active"
            else -> "Reader off"
        }
    }

    fun show() {
        sheet("NFC", R.drawable.ic_nfc, secure = true, onDismiss = {
            pause()
            rows = null
        }) {
            if (!host.supported || host.socket == null) note("NFC is unavailable on this device.")
            else {
                rows = add(column())
                refresh(true)
            }
        }
    }

    fun pause() {
        host.stop(activity)
        last = null
        rows?.removeAllViews()
    }

    private fun settings() {
        pause()
        try {
            activity.startActivity(Intent(Settings.ACTION_NFC_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            message("Open NFC settings on the phone.")
            refresh(true)
        }
    }

    private fun LinearLayout.review(reader: NfcSession<Tag>, request: NfcRequest<Tag>, tap: Tap<Tag>?) {
        val command = request.command
        val write = command.op == "write"
        section(if (write) "REPLACE NDEF MESSAGE" else "SEND TAG COMMAND")
        if (tap == null) note("Hold the intended tag against the phone to review this request.")
        else note("Keep tag #${tap.handle} in place. Approval applies to this tap only.")
        if (write) {
            note("This overwrites the existing NDEF message with one ${command.type} record.")
            val quoted = JSONObject.quote(command.value)
            note(quoted.map { if (it.category == CharCategory.FORMAT) "\\u%04x".format(it.code) else it.toString() }
                .joinToString(""))
        } else {
            note("A protocol command can permanently change a tag. Approve only bytes you understand.")
            note("${command.type.uppercase()} · ${command.payload.size} bytes\n${command.payload.hex()}")
        }
        if (tap != null && command.incompatibility(tap.tag) == null) {
            button(if (write) "Write and verify" else "Send command", R.drawable.ic_nfc) {
                if (!reader.approve(request, tap)) message("Tag changed or request expired.")
                refresh(true)
            }
        }
        button("Decline", R.drawable.ic_close, primary = false) {
            reader.cancel(request, "Request declined.")
            refresh(true)
        }
    }

    private fun render(container: LinearLayout, state: State) = with(container) {
        removeAllViews()
        val reader = state.reader
        if (reader != null) {
            item(R.drawable.ic_stop, "Stop reader", "Restore normal NFC and card emulation") {
                pause()
                refresh(true)
            }
            state.tag?.let { tap ->
                val tag = tap.tag
                val types = tag.techList.joinToString(" · ") { it.substringAfterLast('.') }
                section("LAST TAP #${tap.handle}")
                note(types)
                tag.id?.takeIf { it.isNotEmpty() }?.let { note("UID ${it.hex()}", 6) }
                Ndef.get(tag)?.let {
                    val mode = if (it.isWritable) "Writable" else "Read-only"
                    note("$mode · ${it.maxSize} bytes · ${it.cachedNdefMessage?.records?.size ?: 0} records", 6)
                }
            }
            if (state.request != null) {
                if (state.approved) note("Working… Keep the tag in place.")
                else review(reader, state.request, state.target)
                return@with
            }
            state.outcome?.let { note(it) }
            note("Ready for a tap. Keep this screen open while the agent uses NFC.")
            item(R.drawable.ic_terminal, "shellcase-nfc read", "Copy the Ubuntu command", R.drawable.ic_copy) {
                copy("NFC command", "shellcase-nfc read")
            }
        }
        if (state.settings != null) {
            note("An Ubuntu command requested NFC settings. Opening settings stops the reader.")
            button("Open NFC settings", R.drawable.ic_external) {
                if (host.consume(state.settings)) settings() else refresh(true)
            }
            button("Decline", R.drawable.ic_close, primary = false) {
                host.consume(state.settings)
                refresh(true)
            }
        } else if (reader == null) {
            if (state.enabled) {
                note("While this screen is open, Ubuntu commands and agents can read IDs and records from tags you tap. Writes and protocol commands require confirmation.")
                note("Reader mode temporarily pauses contactless payments and other card emulation.")
                button("Start reader", R.drawable.ic_nfc) {
                    try { host.start(activity) }
                    catch (_: RuntimeException) { message("Could not start the reader. Check NFC settings.") }
                    refresh(true)
                }
            } else note("NFC is turned off on the phone.")
            item(R.drawable.ic_external, "NFC settings") { settings() }
        }
    }
}
