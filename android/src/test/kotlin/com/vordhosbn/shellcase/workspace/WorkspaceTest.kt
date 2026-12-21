package com.vordhosbn.shellcase.workspace

import com.vordhosbn.shellcase.harnesses.codex.Codex
import com.vordhosbn.shellcase.runtime.GuestCommand
import com.vordhosbn.shellcase.server.T3Server
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.nio.file.Files

class WorkspaceTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun refreshOnlyReplacesManagedScripts() {
        val home = folder.newFolder("phone home")
        val workspace = Workspace(home)
        val scripts = listOf("shellcase", "host.sh") + Codex.scripts
        workspace.prepare(scripts) { "old".byteInputStream() }
        val project = workspace.projects.resolve("project file").apply { writeText("keep") }
        val identity = workspace.toolHome("t3").resolve("userdata/environment-id")
        identity.parentFile!!.mkdirs()
        identity.writeText("id")
        Codex.guide(workspace, "test notes").apply()
        workspace.prepare(scripts) { "updated $it".byteInputStream() }

        assertEquals(home.resolve(".shellcase/workspace"), workspace.projects)
        assertEquals("keep", project.readText())
        assertEquals("id", home.resolve(".shellcase/t3-home/userdata/environment-id").readText())
        assertTrue(home.resolve(".shellcase/codex-home/AGENTS.md").readText().contains("test notes"))
        scripts.forEach { assertEquals("updated $it", home.resolve(it).readText()) }
    }

    @Test fun brokenAssetLeavesInstalledScriptUntouched() {
        val workspace = Workspace(folder.root)
        val launcher = workspace.home.resolve("shellcase").apply { writeText("original") }
        assertThrows(IOException::class.java) {
            workspace.prepare(listOf("shellcase")) { throw IOException("asset unavailable") }
        }
        assertEquals("original", launcher.readText())
        assertFalse(workspace.home.list()!!.any { it.startsWith(".host-") })
    }

    @Test fun managedCommandIsExecutableAndSurvivesAFailedUpdate() {
        val workspace = Workspace(folder.root)
        workspace.installCommand("shellcase-usb") { "first".byteInputStream() }
        val tool = workspace.storage.resolve("bin/shellcase-usb")
        assertTrue(tool.canExecute())
        assertThrows(IOException::class.java) {
            workspace.installCommand("shellcase-usb") { throw IOException("asset unavailable") }
        }
        assertEquals("first", tool.readText())
        workspace.installCommand("shellcase-usb") { "next".byteInputStream() }
        assertEquals("next", tool.readText())
        assertTrue(tool.canExecute())
    }

    @Test fun commandArgumentsPreservePathsAndUntrustedInput() {
        val home = folder.newFolder("home with spaces")
        val input = "printf '%s' \"quoted\"\n echo example"
        assertArrayEquals(arrayOf("-l", "$home/shellcase", "bash", "$home/host.sh", "run", input),
            GuestCommand("run", input).arguments(home))
        assertEquals("http://127.0.0.1:39853", T3Server.ADDRESS)
        assertEquals("39853", T3Server.serve.argument)
        for (url in listOf(T3Server.ADDRESS, "http://192.168.1.5:39853", "http://10.0.0.6:39853")) {
            assertEquals(url, T3Server.pair(url).argument)
        }
    }

    @Test fun detectExistingToolsAndModelCacheInPlace() {
        val workspace = Workspace(folder.root)
        for (pkg in listOf(T3Server.distribution, Codex.distribution)) {
            assertFalse(pkg.installed(workspace))
        }
        for (relative in listOf(".shellcase/t3/t3", ".shellcase/codex/bin/codex")) {
            val destination = folder.root.resolve(relative)
            Files.createDirectories(destination.parentFile!!.toPath())
            destination.createNewFile()
        }
        assertTrue(T3Server.distribution.installed(workspace))
        assertTrue(Codex.distribution.installed(workspace))
        val cache = workspace.toolHome("codex").resolve("models_cache.json")
        cache.parentFile!!.mkdirs()
        cache.createNewFile()
        assertFalse(Codex.hasCatalog(workspace))
        cache.writeText("{}")
        assertTrue(Codex.hasCatalog(workspace))
    }
}
