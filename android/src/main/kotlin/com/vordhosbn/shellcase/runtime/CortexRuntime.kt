package com.vordhosbn.shellcase.runtime

import android.content.Context
import android.os.Build
import com.vordhosbn.shellcase.accessHost
import com.vordhosbn.shellcase.bluetoothHost
import com.vordhosbn.shellcase.cameraHost
import com.vordhosbn.shellcase.cellHost
import com.vordhosbn.shellcase.gpsHost
import com.vordhosbn.shellcase.nfcHost
import com.vordhosbn.shellcase.micHost
import com.vordhosbn.shellcase.screenRequests
import com.vordhosbn.shellcase.sensorHost
import com.vordhosbn.shellcase.usbHost
import com.vordhosbn.shellcase.wifiHost
import com.vordhosbn.shellcase.workspace.Workspace
import org.cortex.terminal.pty.PtyProcess
import org.cortex.terminal.runtime.BootstrapManager
import org.cortex.terminal.runtime.Environment
import java.io.IOException
import kotlin.concurrent.thread

class CortexRuntime(private val context: Context) {
    val workspace = Workspace(Environment.getHomeDir(context))
    val ready get() = BootstrapManager.isBootstrapInstalled(context)

    // Serialize the snapshot and write so startup cannot overwrite a newer network handoff.
    @Synchronized
    fun refreshDns() {
        if (ready) BootstrapManager.updateDnsConfiguration(context, Environment.getCortexRoot(context))
    }

    @Synchronized
    fun prepare(install: Boolean, scripts: List<String>, report: (String) -> Unit) {
        if (!ready) {
            check(install) { "Set up Ubuntu first." }
            BootstrapManager.initializeFileSystem(context)
            check(BootstrapManager.installBootstrapFromAssets(context) { report("Unpacking Ubuntu · $it%") }) {
                "Ubuntu setup failed. Check free space and retry."
            }
        } else {
            BootstrapManager.updateInstalledSystem(context)
            // Hook releases can change without an Ubuntu bootstrap version bump.
            BootstrapManager.ensureHookLibrary(context, Environment.getCortexRoot(context))
        }
        if (install) {
            report("Configuring Ubuntu packages…")
            BootstrapManager.ensureDevPackages(context, Environment.getCortexRoot(context))
        }
        // The network may have changed while the service was stopped.
        refreshDns()
        workspace.prepare(listOf("shellcase", "host.sh") + scripts, context.assets::open)
        workspace.installCommand("shellcase-usb", context.assets::open)
        workspace.installCommand("shellcase-bt", context.assets::open)
        workspace.installCommand("shellcase-wifi", context.assets::open)
        workspace.installCommand("shellcase-cell", context.assets::open)
        workspace.installCommand("shellcase-nfc", context.assets::open)
        workspace.installCommand("shellcase-gps", context.assets::open)
        workspace.installCommand("shellcase-sensors", context.assets::open)
        workspace.installCommand("shellcase-camera", context.assets::open)
        workspace.installCommand("shellcase-mic", context.assets::open)
        workspace.installCommand("shellcase-access", context.assets::open)
        workspace.installCommand("shellcase-open", context.assets::open)
    }

    fun open(command: GuestCommand): GuestProcess =
        openShell(BootstrapManager.getInitialShellCommand(context), command.arguments(workspace.home))

    /** Inspect the installed system without setup, login scripts or the workspace launcher. */
    internal fun inspectUbuntu(diagnostics: Boolean): GuestProcess {
        val root = Environment.getCortexRoot(context)
        check(ready && (root.resolve("usr/lib/libcortex-hook.so").isFile ||
            root.resolve("lib/libcortex-hook.so").isFile))
        val script = context.assets.open("ubuntu-info.sh").bufferedReader().use { it.readText() }
        return openShell(root.resolve("usr/bin/bash").path, arrayOf("--noprofile", "--norc",
            "-c", script, "ubuntu-info", if (diagnostics) "diagnostics" else "info"))
    }

    private fun openShell(shell: String, arguments: Array<String>): GuestProcess {
        val home = workspace.home
        val env = Environment.buildEnvironment(context).toMutableList()
        env.add("SHELLCASE_HOME=${home.canonicalPath}")
        env.add("SHELLCASE_PHONE_NAME=${PhoneName.read(context)}")
        context.usbHost.socket?.let { env.add("SHELLCASE_USB_SOCKET=$it") }
        context.bluetoothHost.socket?.let { env.add("SHELLCASE_BT_SOCKET=$it") }
        context.wifiHost.socket?.let { env.add("SHELLCASE_WIFI_SOCKET=$it") }
        context.cellHost.socket?.let { env.add("SHELLCASE_CELL_SOCKET=$it") }
        context.nfcHost.socket?.let { env.add("SHELLCASE_NFC_SOCKET=$it") }
        context.gpsHost.socket?.let { env.add("SHELLCASE_GPS_SOCKET=$it") }
        context.sensorHost.socket?.let { env.add("SHELLCASE_SENSORS_SOCKET=$it") }
        context.cameraHost.socket?.let { env.add("SHELLCASE_CAMERA_SOCKET=$it") }
        context.micHost.socket?.let { env.add("SHELLCASE_MIC_SOCKET=$it") }
        context.accessHost.socket?.let { env.add("SHELLCASE_ACCESS_SOCKET=$it") }
        context.screenRequests.socket?.let { env.add("SHELLCASE_SCREEN_SOCKET=$it") }
        // Cortex's emulator test settings for ARM binaries under Intel translation.
        if (Build.SUPPORTED_ABIS.first() == "x86_64") {
            env.addAll(listOf("OPENSSL_armcap=0", "GNUTLS_CPUID_OVERRIDE=0x1", "NETTLE_FAT_OVERRIDE=none"))
        }
        val pty = PtyProcess.create(shell, arguments,
            env.toTypedArray(), home.path, 28, 100, 0, 0) ?: error("Cortex could not open a shell.")
        return CortexProcess(pty)
    }
}

private class CortexProcess(private val pty: PtyProcess) : GuestProcess {
    override fun stop() = pty.destroy()

    override fun sendLine(text: String) {
        thread { runCatching { pty.outputStream.write((text + "\n").toByteArray()) } }
    }

    override fun drain(onText: (String) -> Unit): Int {
        val reader = pty.inputStream.reader()
        val buffer = CharArray(2048)
        try {
            while (true) {
                val n = reader.read(buffer)
                if (n < 0) break
                onText(String(buffer, 0, n))
            }
        } catch (_: IOException) {
            // Closing the slave end of the PTY also returns EIO on Linux.
        }
        return pty.waitFor()
    }
}
