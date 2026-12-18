package com.vordhosbn.shellcase.runtime

import com.vordhosbn.shellcase.harnesses.Harness
import com.vordhosbn.shellcase.harnesses.providerNode
import com.vordhosbn.shellcase.harnesses.codex.Codex
import com.vordhosbn.shellcase.server.T3Server
import com.vordhosbn.shellcase.workspace.Workspace
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.security.MessageDigest

class PackageInstallerTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var workspace: Workspace
    private val payload = "test archive".toByteArray()
    private val digest = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }

    @Before fun prepare() {
        workspace = Workspace(folder.newFolder("phone home"))
        workspace.storage.mkdir()
    }

    private fun connection(url: URL) = object : HttpURLConnection(url) {
        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy() = false
        override fun getInputStream() = payload.inputStream()
        override fun getContentLengthLong() = payload.size.toLong()
    }

    private fun installer(tool: ToolPackage) = PackageInstaller(workspace, ::connection) { archive, stage, _ ->
        assertArrayEquals(payload, archive.readBytes())
        val binary = stage.resolve(tool.archiveRoot).resolve(tool.archiveExecutable)
        binary.parentFile!!.mkdirs()
        binary.writeText("test binary")
    }

    @Test fun stageAndVerifyAllArchiveLayoutsBeforePublishing() {
        for (distribution in listOf(T3Server.distribution, providerNode) + Harness.entries.map { it.distribution }) {
            val tool = distribution.copy(sha256 = digest)
            val exit = installer(tool).install(tool, {}, { false }) { command ->
                assertFalse(tool.installed(workspace))
                assertEquals(tool.name, command.operation)
                val dir = File(command.argument)
                assertEquals(dir.canonicalPath, command.argument)
                assertEquals("test binary", dir.resolve(tool.executable).readText())
                0
            }
            assertEquals(0, exit)
            assertTrue(tool.installed(workspace))
        }
        assertEquals(setOf("t3", "node", "codex", "claude", "antigravity"), workspace.storage.list()!!.toSet())
    }

    @Test fun installingInEitherOrderSharesNodeAndNeverChangesCodexRequirements() {
        assertEquals(listOf(Codex.distribution), Harness.CODEX.packages(workspace))
        for (harness in listOf(Harness.CLAUDE, Harness.ANTIGRAVITY)) {
            assertEquals(listOf(providerNode, harness.distribution), harness.packages(workspace))
        }
        val node = providerNode.copy(sha256 = digest)
        assertEquals(0, installer(node).install(node, {}, { false }) { 0 })
        for (harness in listOf(Harness.ANTIGRAVITY, Harness.CLAUDE)) {
            val tool = harness.packages(workspace).single().copy(sha256 = digest)
            assertEquals(1, installer(tool).install(tool, {}, { false }) { 1 })
            assertEquals(listOf(harness.distribution), harness.packages(workspace))
            assertEquals(0, installer(tool).install(tool, {}, { false }) { 0 })
            assertTrue(harness.packages(workspace).isEmpty())
        }
        assertEquals(listOf(Codex.distribution), Harness.CODEX.packages(workspace))
    }

    @Test fun uninstallAndReinstallOnlyChangeTheSelectedPackage() {
        fun install(distribution: ToolPackage) {
            val tool = distribution.copy(sha256 = digest)
            assertEquals(0, installer(tool).install(tool, {}, { false }) { 0 })
        }
        val tools = listOf(T3Server.distribution, providerNode) + Harness.entries.map { it.distribution }
        tools.forEach(::install)
        val data = (listOf(workspace.projects) + tools.map { workspace.toolHome(it.name) }).map {
            it.mkdir()
            it.resolve("keep").apply { writeText("original") }
        }
        val before = workspace.storage.list()!!.toSet()
        for (harness in Harness.entries) {
            val tool = harness.distribution
            val dir = workspace.storage.resolve(tool.name)
            Files.createSymbolicLink(dir.resolve("link").toPath(), workspace.projects.toPath())
            installer(tool).uninstall(tool)
            assertEquals(before - tool.name, workspace.storage.list()!!.toSet())
            assertEquals(listOf(tool), harness.packages(workspace))
            assertTrue((tools - tool).all { it.installed(workspace) })
            install(tool)
            assertTrue(harness.packages(workspace).isEmpty())
            data.forEach { assertEquals("original", it.readText()) }
        }
    }

    @Test fun uninstallRejectsUnmanagedDirectoriesAndSymlinks() {
        val tool = Codex.distribution
        val installer = installer(tool)
        val dir = workspace.storage.resolve(tool.name)
        dir.mkdir()
        assertThrows(IllegalStateException::class.java) { installer.uninstall(tool) }
        assertTrue(dir.delete())
        val keep = workspace.projects.resolve(tool.executable)
        keep.parentFile!!.mkdirs()
        keep.writeText("original")
        Files.createSymbolicLink(dir.toPath(), workspace.projects.toPath())
        assertThrows(IllegalStateException::class.java) { installer.uninstall(tool) }
        assertThrows(IllegalArgumentException::class.java) {
            installer.uninstall(tool.copy(name = "codex/../workspace"))
        }
        assertTrue(Files.isSymbolicLink(dir.toPath()))
        assertEquals("original", keep.readText())
    }

    @Test fun rejectUnexpectedContentBeforeUnpacking() {
        val installer = PackageInstaller(workspace, ::connection) { _, _, _ -> fail("Unverified archive") }
        val error = assertThrows(IllegalStateException::class.java) {
            installer.install(Codex.distribution, {}, { false }) { error("Unverified tool") }
        }
        assertTrue(error.message!!.contains("verification"))
        assertTrue(workspace.storage.list()!!.isEmpty())
    }

    @Test fun failureOrCancellationDoesNotPublishAPartialTool() {
        val tool = Codex.distribution.copy(sha256 = digest)
        val installer = installer(tool)
        assertEquals(7, installer.install(tool, {}, { false }) { 7 })
        assertTrue(workspace.storage.list()!!.isEmpty())
        var cancelled = false
        installer.install(tool, {}, { cancelled }) {
            cancelled = true
            0
        }
        assertTrue(workspace.storage.list()!!.isEmpty())
        assertThrows(InterruptedException::class.java) {
            installer.install(tool, {}, { true }) { error("Cancelled") }
        }
        assertTrue(workspace.storage.list()!!.isEmpty())
    }

    @Test fun failedExtractionCleansOnlyStaging() {
        val keep = workspace.storage.resolve("user-file").apply { writeText("keep") }
        val tool = T3Server.distribution.copy(sha256 = digest)
        val installer = PackageInstaller(workspace, ::connection) { _, stage, _ ->
            Files.createSymbolicLink(stage.resolve("link").toPath(), keep.toPath())
            error("Interrupted extraction")
        }
        assertThrows(IllegalStateException::class.java) {
            installer.install(tool, {}, { false }) { error("Incomplete") }
        }
        assertEquals("keep", keep.readText())
        assertEquals(listOf("user-file"), workspace.storage.list()!!.toList())
    }

    @Test fun existingToolsAreNeverOverwritten() {
        val tool = Codex.distribution.copy(sha256 = digest)
        val installed = workspace.storage.resolve(tool.name).resolve(tool.executable)
        installed.parentFile!!.mkdirs()
        installed.writeText("original")
        assertThrows(IllegalStateException::class.java) {
            installer(tool).install(tool, {}, { false }) { 0 }
        }
        assertEquals("original", installed.readText())
        assertEquals(listOf("codex"), workspace.storage.list()!!.toList())
    }
}
