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
        for (name in scripts) {
            val tmp = File.createTempFile(".host-", ".tmp", home)
            try {
                openAsset(name).use { input -> tmp.outputStream().use { input.copyTo(it) } }
                check(tmp.renameTo(home.resolve(name))) { "Cannot install $name." }
            } finally {
                tmp.delete()
            }
        }
    }
}
