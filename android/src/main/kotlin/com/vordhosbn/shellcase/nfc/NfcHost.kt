package com.vordhosbn.shellcase.nfc

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.nfc.NfcAdapter
import android.nfc.NfcManager
import android.nfc.Tag
import android.os.SystemClock
import com.vordhosbn.shellcase.runtime.listenLocal
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

internal class NfcHost(context: Context) {
    private val features = context.packageManager
    private val adapter = context.getSystemService(NfcManager::class.java)?.defaultAdapter
    private val sequence = AtomicInteger()
    private var owner: Activity? = null
    private var settings: SettingsRequest? = null
    @Volatile var session: NfcSession<Tag>? = null
        private set

    val socket by lazy {
        try { listenLocal("nfc", NfcBridge(this)::serve) } catch (_: IOException) { null }
    }

    val supported get() = adapter != null
    val enabled get() = adapter?.isEnabled == true

    fun capabilities() = JSONObject().put("supported", supported)
        .put("hce", features.hasSystemFeature(PackageManager.FEATURE_NFC_HOST_CARD_EMULATION))
        .put("hce_f", features.hasSystemFeature(PackageManager.FEATURE_NFC_HOST_CARD_EMULATION_NFCF))
        .put("max_payload_bytes", 4096)

    fun status() = JSONObject().put("supported", supported).put("enabled", enabled)
        .put("reader", session?.open == true).put("settings_pending", pendingSettings() != null)

    class SettingsRequest(val expires: Long)

    @Synchronized fun pendingSettings() = settings?.takeIf { it.expires > SystemClock.elapsedRealtime() }

    @Synchronized fun requestSettings(): JSONObject {
        if (!supported) throw NfcError("NFC unavailable.")
        if (pendingSettings() != null) throw NfcError("NFC settings request already pending.")
        settings = SettingsRequest(SystemClock.elapsedRealtime() + 60_000)
        return JSONObject().put("pending", "settings")
            .put("next", "Confirm in Shellcase > Access > NFC within 60 seconds.")
    }

    @Synchronized fun consume(request: SettingsRequest): Boolean {
        if (pendingSettings() !== request) return false
        settings = null
        return true
    }

    // Only the visible NFC sheet can own a reader session. Never auto-resume after a pause.
    fun start(activity: Activity) {
        val nfc = adapter ?: throw NfcError("NFC unavailable.")
        if (!nfc.isEnabled) throw NfcError("Turn on NFC in Android settings.")
        if (session != null) throw NfcError("Reader already running.")
        val reader = NfcSession<Tag>(SystemClock::elapsedRealtime)
        val flags = NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
            NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V
        nfc.enableReaderMode(activity, { tag ->
            reader.discover(Tap(sequence.incrementAndGet(), tag))
        }, flags, null)
        owner = activity
        session = reader
    }

    fun stop(activity: Activity) {
        if (owner !== activity) return
        stop()
    }

    fun stop() {
        val activity = owner ?: return
        session?.close()
        session = null
        owner = null
        runCatching { adapter?.disableReaderMode(activity) }
    }
}
