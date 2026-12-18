package com.vordhosbn.shellcase.runtime

import android.os.ParcelFileDescriptor
import org.cortex.terminal.pty.PtyNative
import java.io.File
import java.io.IOException
import java.util.zip.GZIPInputStream
import kotlin.concurrent.thread

internal fun extractTarGzip(archive: File, stage: File, cancelled: () -> Boolean) {
    // Use the same native tar reader as the Cortex bootstrap. Android's gzip
    // stream feeds a pipe to avoid a second full-size archive on the phone.
    val pipe = ParcelFileDescriptor.createPipe()
    var failure: Exception? = null
    val writer = thread(name = "Package decompression") {
        try {
            ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { out ->
                GZIPInputStream(archive.inputStream(), 65536).use { input ->
                    val buffer = ByteArray(128 * 1024)
                    while (!cancelled()) {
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
    check(!cancelled() && result == 0) { "Archive extraction failed. Check free space." }
}
