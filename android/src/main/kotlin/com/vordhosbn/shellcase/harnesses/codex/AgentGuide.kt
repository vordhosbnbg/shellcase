package com.vordhosbn.shellcase.harnesses.codex

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** A change prepared from the exact file the user previewed. */
class AgentGuide(private val home: File, notes: String) {
    private val file = File(home, "AGENTS.md")
    private val start = "<!-- shellcase:start -->"
    private val end = "<!-- shellcase:end -->"
    val section = "$start\n${notes.trim()}\n$end\n"

    private fun read(): String {
        check(!Files.isSymbolicLink(home.toPath()) && !Files.isSymbolicLink(file.toPath())) {
            "The Codex home or guide is a symlink. Edit the guide manually."
        }
        check(File(home, "AGENTS.override.md").length() == 0L) {
            "AGENTS.override.md takes priority. Review that file first."
        }
        check(file.length() <= 256 * 1024) { "This guide is too large to edit here." }
        return if (file.exists()) file.readBytes().decodeToString(throwOnInvalidSequence = true) else ""
    }

    private val before = read()
    val installed = before.contains(start) || before.contains(end)
    private val after = if (installed) {
        val suffix = if (before == section) section else "\n" + section
        val original = before.removeSuffix(suffix)
        check(start !in original && end !in original) {
            "The Shellcase section has changed. Review it manually to keep your edits."
        }
        original
    } else {
        before + (if (before.isEmpty()) "" else "\n") + section
    }

    fun apply() {
        home.mkdirs()
        val tmp = File.createTempFile(".agents-", ".tmp", home)
        try {
            tmp.writeText(after)
            check(read() == before) { "Your guide changed. Preview it again." }
            Files.move(tmp.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            tmp.delete()
        }
    }
}
