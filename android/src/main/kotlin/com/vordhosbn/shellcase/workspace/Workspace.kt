package com.vordhosbn.shellcase.workspace

import java.io.File
import java.io.InputStream

/** Paths shared with the shellcase launcher. Use the physical path for Git, T3 and Codex. */
class Workspace(val home: File) {
    val storage = home.resolve(".shellcase")
    val projects = storage.resolve("workspace")

    fun toolHome(name: String) = storage.resolve("$name-home")

    /** Replace managed launchers atomically without touching projects or account state. */
    fun prepare(scripts: List<String>, openAsset: (String) -> InputStream) {
        check(projects.isDirectory || projects.mkdirs()) { "Cannot create the project workspace." }
        for (name in scripts) install(home.resolve(name), false, openAsset)
    }

    fun installCommand(name: String, openAsset: (String) -> InputStream) {
        val bin = storage.resolve("bin")
        check(bin.isDirectory || bin.mkdirs()) { "Cannot create command directory." }
        install(bin.resolve(name), true, openAsset)
    }

    private fun install(target: File, executable: Boolean, openAsset: (String) -> InputStream) {
        val tmp = File.createTempFile(".host-", ".tmp", home)
        try {
            openAsset(target.name).use { input -> tmp.outputStream().use { input.copyTo(it) } }
            if (executable) check(tmp.setExecutable(true, true))
            check(tmp.renameTo(target)) { "Cannot install ${target.name}." }
        } finally {
            tmp.delete()
        }
    }
}
