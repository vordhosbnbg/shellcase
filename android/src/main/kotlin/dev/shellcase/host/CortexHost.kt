package dev.shellcase.host

import android.content.Context
import android.os.Build
import android.os.ParcelFileDescriptor
import org.cortex.terminal.pty.PtyNative
import org.cortex.terminal.pty.PtyProcess
import org.cortex.terminal.runtime.BootstrapManager
import org.cortex.terminal.runtime.Environment
import java.io.File
import java.io.IOException
import java.net.URL
import java.security.MessageDigest
import java.nio.file.Files
import java.util.zip.GZIPInputStream
import kotlin.concurrent.thread
import javax.net.ssl.HttpsURLConnection

const val PORT = 39853
const val ADDRESS = "http://127.0.0.1:$PORT"

enum class Job(val title: String, val command: String) {
    SETUP("Set up Ubuntu", ""),
    T3("Install T3", "t3"),
    CODEX("Install Codex", "codex"),
    SERVE("Start T3", "serve"),
    PAIR("Direct pairing", "pair"),
    LINK("T3 Connect", "link"),
    STATUS("T3 Connect status", "status"),
    LOGOUT("Disconnect T3 Connect", "logout"),
    LOGIN("Sign in to Codex", "login"),
    CHECK("Codex account", "check"),
    RUN("Run command", "run")
}

class CortexHost(private val context: Context) {
    private val home = Environment.getHomeDir(context)
    val storage = home.resolve(".shellcase")
    val ready get() = BootstrapManager.isBootstrapInstalled(context)
    val t3 get() = storage.resolve("t3/t3").isFile
    val codex get() = storage.resolve("codex/bin/codex").isFile
    val catalog get() = storage.resolve("codex-home/models_cache.json").length() > 0

    // Read the current Android default network at execution time. Serialize the
    // snapshot and write so a startup refresh cannot overwrite a newer handoff.
    @Synchronized
    fun refreshDns() {
        if (ready) BootstrapManager.updateDnsConfiguration(context, Environment.getCortexRoot(context))
    }

    fun prepare(install: Boolean, report: (String) -> Unit) {
        if (!ready) {
            check(install) { "Set up Ubuntu first." }
            BootstrapManager.initializeFileSystem(context)
            check(BootstrapManager.installBootstrapFromAssets(context) { report("Unpacking Ubuntu · $it%") }) {
                "Ubuntu setup failed. Check free space and retry."
            }
        } else {
            BootstrapManager.updateInstalledSystem(context)
        }
        if (install) {
            report("Configuring Ubuntu packages…")
            BootstrapManager.ensureDevPackages(context, Environment.getCortexRoot(context))
        }
        // The network may have changed while the service was stopped.
        refreshDns()
        storage.resolve("workspace").mkdirs()
        for (name in listOf("shellcase", "host.sh", "cortex-login.py", "cortex-runtime.py")) {
            val tmp = File.createTempFile(".host-", ".tmp", home)
            try {
                context.assets.open(name).use { input -> tmp.outputStream().use { input.copyTo(it) } }
                check(tmp.renameTo(home.resolve(name))) { "Cannot install $name." }
            } finally {
                tmp.delete()
            }
        }
    }

    fun open(job: Job, input: String): PtyProcess {
        val env = Environment.buildEnvironment(context).toMutableList()
        env.add("SHELLCASE_HOME=${home.canonicalPath}")
        // Cortex's emulator test settings for ARM binaries under Intel translation.
        if (Build.SUPPORTED_ABIS.first() == "x86_64") {
            env.addAll(listOf("OPENSSL_armcap=0", "GNUTLS_CPUID_OVERRIDE=0x1", "NETTLE_FAT_OVERRIDE=none"))
        }
        // Keep user text in its own argument. Only the explicit Lab action runs it as code.
        val args = arrayOf("-l", home.resolve("shellcase").path, "bash", home.resolve("host.sh").path,
            job.command, if (job in listOf(Job.RUN, Job.T3, Job.CODEX)) input else PORT.toString())
        return PtyProcess.create(BootstrapManager.getInitialShellCommand(context), args,
            env.toTypedArray(), home.path, 28, 100, 0, 0) ?: error("Cortex could not open a shell.")
    }

    fun install(session: Session, checkPackage: (String) -> Int): Int {
        val job = session.job
        val archive = download(job, { session.status = it }, { session.cancelled })
        val stage = Files.createTempDirectory(storage.toPath(), ".install-").toFile()
        try {
            session.status = "Unpacking ${job.command}…"
            unpack(archive, stage, session)
            val packageDir = stage.resolve(if (job == Job.T3) "t3-0.1.16-linux-arm64"
                else "package/vendor/aarch64-unknown-linux-musl")
            session.status = if (job == Job.CODEX) "Checking Codex and Ubuntu packages…" else "Checking installation…"
            val code = checkPackage(packageDir.canonicalPath)
            if (code == 0 && !session.cancelled) {
                val target = storage.resolve(job.command)
                check(!target.exists() && packageDir.renameTo(target)) { "Could not install ${job.command}." }
            }
            return code
        } finally {
            archive.delete()
            // Do not follow symlinks inside an interrupted extraction.
            Files.walk(stage.toPath()).use { paths ->
                paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
        }
    }

    private fun unpack(archive: File, stage: File, session: Session) {
        // Use the same native tar reader as the Cortex bootstrap. Android's gzip
        // stream feeds a pipe to avoid a second full-size archive on the phone.
        val pipe = ParcelFileDescriptor.createPipe()
        var failure: Exception? = null
        val writer = thread(name = "Package decompression") {
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { out ->
                    GZIPInputStream(archive.inputStream(), 65536).use { input ->
                        val buffer = ByteArray(128 * 1024)
                        while (!session.cancelled) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            // The reader can stop at the tar end marker before gzip EOF.
                            try { out.write(buffer, 0, count) } catch (_: IOException) { break }
                        }
                    }
                }
            } catch (e: Exception) {
                failure = e
            }
        }
        val result = try {
            pipe[0].use { PtyNative.extractTarFd(it.fd, stage.path) }
        } finally {
            writer.join()
        }
        failure?.let { throw it }
        check(!session.cancelled && result == 0) { "Archive extraction failed. Check free space." }
    }

    private fun download(job: Job, report: (String) -> Unit, cancelled: () -> Boolean): File {
        val (url, expected) = when (job) {
            Job.T3 -> "https://github.com/pingdotgg/t3code/releases/download/v0.1.16/t3-0.1.16-linux-arm64.tar.gz" to
                "44663d582c950774ef9fb1507349d96102dd3e71f5b728a88e20acf67b447c04"
            Job.CODEX -> "https://registry.npmjs.org/@openai/codex/-/codex-0.178.0-linux-arm64.tgz" to
                "634b235ced4f217344ba3a3a3d6ed21decdf41c87e9a0f59477ae87c9335950d"
            else -> error("Unknown package.")
        }
        val file = storage.resolve(job.command + ".tgz")
        val digest = MessageDigest.getInstance("SHA-256")
        report("Downloading ${job.command}…")
        val conn = URL(url).openConnection() as HttpsURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 30000
        try {
            val buffer = ByteArray(128 * 1024)
            var total = 0L
            val size = conn.contentLengthLong
            conn.inputStream.use { input ->
                file.outputStream().buffered().use { out ->
                    while (true) {
                        if (cancelled()) throw InterruptedException()
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        check(total <= 200_000_000L) { "Unexpected download size." }
                        digest.update(buffer, 0, count)
                        out.write(buffer, 0, count)
                        val progress = if (size > 0) "${100 * total / size}%" else "${total / 1_000_000} MB"
                        report("Downloading ${job.command} · $progress")
                    }
                }
            }
            check(digest.digest().joinToString("") { "%02x".format(it) } == expected) {
                "The downloaded package failed verification."
            }
            return file
        } catch (e: Exception) {
            file.delete()
            throw e
        } finally {
            conn.disconnect()
        }
    }
}

fun PtyProcess.drain(onText: (String) -> Unit): Int {
    val reader = inputStream.reader()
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
    return waitFor()
}
