package com.vordhosbn.shellcase.tools

import android.annotation.SuppressLint
import com.vordhosbn.shellcase.harnesses.Harness
import com.vordhosbn.shellcase.harnesses.providerNode
import com.vordhosbn.shellcase.server.T3Server
import com.vordhosbn.shellcase.workspace.Workspace
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/** Logical file sizes inside the private root. No file contents or symlink targets are read. */
internal data class UbuntuStorage(
    val system: Long, val tools: Long, val projects: Long, val home: Long,
    val available: Long, val partial: Boolean
) {
    val total get() = system + tools + projects + home

    companion object {
        // Report currently free space without counting anything Android could evict.
        @SuppressLint("UsableSpace")
        fun measure(workspace: Workspace): UbuntuStorage {
            val home = workspace.home.toPath()
            val root = requireNotNull(home.parent)
            val projects = workspace.projects.toPath()
            val tools = (listOf(T3Server.distribution, providerNode) + Harness.entries.map { it.distribution })
                .map { workspace.storage.toPath().resolve(it.name) }
            val seen = HashSet<Any>()
            var osBytes = 0L
            var toolBytes = 0L
            var projectBytes = 0L
            var homeBytes = 0L
            var partial = false
            // walkFileTree does not follow links unless explicitly requested.
            Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (Thread.interrupted()) throw InterruptedException()
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (Thread.interrupted()) throw InterruptedException()
                    if (file == root) throw IOException("Ubuntu root unavailable")
                    val key = attrs.fileKey()
                    if (attrs.isRegularFile && (key == null || seen.add(key))) {
                        when {
                            !file.startsWith(home) -> osBytes += attrs.size()
                            file.startsWith(projects) -> projectBytes += attrs.size()
                            tools.any { file.startsWith(it) } -> toolBytes += attrs.size()
                            else -> homeBytes += attrs.size()
                        }
                    }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(file: Path, error: IOException): FileVisitResult {
                    if (file == root) throw error
                    partial = true
                    return FileVisitResult.CONTINUE
                }
            })
            return UbuntuStorage(osBytes, toolBytes, projectBytes, homeBytes, root.toFile().usableSpace, partial)
        }
    }
}
