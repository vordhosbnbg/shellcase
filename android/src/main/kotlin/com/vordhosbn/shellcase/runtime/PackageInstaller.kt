package com.vordhosbn.shellcase.runtime

import com.vordhosbn.shellcase.workspace.Workspace
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

/** Each integration owns its archive layout and the name of its host.sh verification command. */
data class ToolPackage(
    val name: String,
    val url: String,
    val sha256: String,
    val archiveRoot: String,
    val executable: String,
    val checkStatus: String = "Checking installation…",
    val archiveExecutable: String = executable
) {
    fun installed(workspace: Workspace) = workspace.storage.resolve(name).resolve(executable).isFile
}

/** Download and stage one tool. Promote it only after the guest's own version check succeeds. */
class PackageInstaller(
    private val workspace: Workspace,
    private val openDownload: (URL) -> HttpURLConnection = { it.openConnection() as HttpsURLConnection },
    private val unpack: (File, File, () -> Boolean) -> Unit = ::extractTarGzip
) {
    /** Detach only the managed package. Its sibling account and project directories stay put. */
    fun uninstall(tool: ToolPackage) {
        val storage = workspace.storage.toPath()
        require(tool.name.matches(Regex("[a-z][a-z0-9-]*")))
        val target = storage.resolve(tool.name)
        check(Files.isDirectory(storage, NOFOLLOW_LINKS) &&
            Files.isDirectory(target, NOFOLLOW_LINKS) && tool.installed(workspace)) {
            "Cannot find a managed ${tool.name} installation."
        }
        val stage = Files.createTempDirectory(storage, ".uninstall-")
        try {
            Files.move(target, stage.resolve("package"), ATOMIC_MOVE)
        } finally {
            removeTree(stage)
        }
    }

    fun install(
        tool: ToolPackage,
        report: (String) -> Unit,
        cancelled: () -> Boolean,
        execute: (GuestCommand) -> Int
    ): Int {
        report("Downloading ${tool.name}…")
        val archive = File.createTempFile(".download-", ".tgz", workspace.storage)
        try {
            download(tool, archive, report, cancelled)
            return stage(tool, archive, report, cancelled, execute)
        } finally {
            archive.delete()
        }
    }

    private fun stage(
        tool: ToolPackage,
        archive: File,
        report: (String) -> Unit,
        cancelled: () -> Boolean,
        execute: (GuestCommand) -> Int
    ): Int {
        val stage = Files.createTempDirectory(workspace.storage.toPath(), ".install-").toFile()
        try {
            report("Unpacking ${tool.name}…")
            val extracted = stage.resolve("payload")
            check(extracted.mkdir()) { "Could not create the extraction directory." }
            unpack(archive, extracted, cancelled)
            if (cancelled()) return -1
            val packageDir = extracted.resolve(tool.archiveRoot)
            if (tool.archiveExecutable != tool.executable) {
                val source = packageDir.resolve(tool.archiveExecutable)
                check(source.renameTo(packageDir.resolve(tool.executable))) { "Could not prepare ${tool.name}." }
            }
            check(packageDir.resolve(tool.executable).isFile) { "Missing ${tool.name} executable." }
            report(tool.checkStatus)
            val code = execute(GuestCommand(tool.name, packageDir.canonicalPath))
            if (code == 0 && !cancelled()) {
                val target = workspace.storage.resolve(tool.name)
                check(!target.exists() && packageDir.renameTo(target)) { "Could not install ${tool.name}." }
            }
            return code
        } finally {
            removeTree(stage.toPath())
        }
    }

    private fun removeTree(directory: Path) {
        // Files.walk does not follow symbolic links into projects or account directories.
        Files.walk(directory).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }

    private fun download(
        tool: ToolPackage,
        archive: File,
        report: (String) -> Unit,
        cancelled: () -> Boolean
    ) {
        val conn = openDownload(URL(tool.url))
        try {
            conn.connectTimeout = 15000
            conn.readTimeout = 30000
            conn.inputStream.use { input ->
                copyVerified(input, conn.contentLengthLong, tool, archive, report, cancelled)
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun copyVerified(
        input: InputStream,
        size: Long,
        tool: ToolPackage,
        archive: File,
        report: (String) -> Unit,
        cancelled: () -> Boolean
    ) {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(128 * 1024)
        var total = 0L
        archive.outputStream().buffered().use { out ->
            while (true) {
                if (cancelled()) throw InterruptedException()
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                check(total <= 200_000_000L) { "Unexpected download size." }
                digest.update(buffer, 0, count)
                out.write(buffer, 0, count)
                val progress = if (size > 0) "${100 * total / size}%" else "${total / 1_000_000} MB"
                report("Downloading ${tool.name} · $progress")
            }
        }
        check(digest.digest().joinToString("") { "%02x".format(it) } == tool.sha256) {
            "The downloaded package failed verification."
        }
    }
}
