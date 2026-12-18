package com.vordhosbn.shellcase.harnesses.codex

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AgentGuideTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun addPreviewRemove() {
        val file = folder.root.resolve("AGENTS.md")
        file.writeText("User notes 🌱\n")
        val edit = AgentGuide(folder.root, "Android tips")
        assertFalse(edit.installed)
        assertEquals("User notes 🌱\n", file.readText())
        edit.apply()
        assertEquals("User notes 🌱\n\n" + edit.section, file.readText())
        val remove = AgentGuide(folder.root, "Android tips")
        assertTrue(remove.installed)
        remove.apply()
        assertEquals("User notes 🌱\n", file.readText())
    }

    @Test fun roundTripUnterminatedLine() {
        val file = folder.root.resolve("AGENTS.md")
        file.writeText("No trailing newline")
        AgentGuide(folder.root, "Android tips").apply()
        AgentGuide(folder.root, "Android tips").apply()
        assertEquals("No trailing newline", file.readText())
    }

    @Test fun rejectUnexpectedChanges() {
        val file = folder.root.resolve("AGENTS.md")
        val edit = AgentGuide(folder.root, "Android tips")
        assertFalse(file.exists())
        file.writeText("In progress")
        assertThrows(IllegalStateException::class.java) { edit.apply() }
        assertEquals("In progress", file.readText())
        file.writeText(edit.section.replace("Android", "User"))
        assertThrows(IllegalStateException::class.java) { AgentGuide(folder.root, "Android tips") }
        file.writeText(edit.section + edit.section)
        assertThrows(IllegalStateException::class.java) { AgentGuide(folder.root, "Android tips") }
    }

    @Test fun rejectSymlinksAndOverrides() {
        val file = folder.root.resolve("AGENTS.md")
        val other = folder.newFile("AGENTS.override.md")
        other.writeText("Override")
        assertThrows(IllegalStateException::class.java) { AgentGuide(folder.root, "Notes") }
        other.writeText("")
        java.nio.file.Files.createSymbolicLink(file.toPath(), other.toPath())
        assertThrows(IllegalStateException::class.java) { AgentGuide(folder.root, "Notes") }
    }
}
