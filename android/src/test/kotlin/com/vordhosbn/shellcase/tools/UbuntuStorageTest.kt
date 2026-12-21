package com.vordhosbn.shellcase.tools

import com.vordhosbn.shellcase.workspace.Workspace
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UbuntuStorageTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun countsPrivateFilesOnceAndKeepsSettingsSeparateFromBinaries() {
        val root = folder.newFolder("cortex")
        val workspace = Workspace(root.resolve("home"))
        fun put(name: String, size: Int) = root.resolve(name).apply {
            requireNotNull(parentFile).mkdirs()
            writeBytes(ByteArray(size))
        }.toPath()
        val bash = put("usr/bin/bash", 20)
        Files.createLink(root.resolve("usr/bin/sh").toPath(), bash)
        put("home/.shellcase/t3/t3", 31)
        put("home/.shellcase/node/bin/node", 15)
        put("home/.shellcase/codex/bin/codex", 10)
        put("home/.shellcase/workspace/project/.git/index", 26)
        put("home/.shellcase/codex-home/config.toml", 7)
        put("home/.shellcase/workspace-backup/old", 3)
        put("home/.bashrc", 4)
        val external = folder.newFolder("external")
        external.resolve("photo").writeBytes(ByteArray(600))
        Files.createSymbolicLink(workspace.projects.resolve("shared").toPath(), external.toPath())
        Files.createSymbolicLink(workspace.projects.resolve("loop").toPath(), root.toPath())
        val usage = UbuntuStorage.measure(workspace)
        assertEquals(20L, usage.system)
        assertEquals(56L, usage.tools)
        assertEquals(26L, usage.projects)
        assertEquals(14L, usage.home)
        assertEquals(116L, usage.total)
        assertFalse(usage.partial)
    }

    @Test fun emptyInstallDoesNotCreateWorkspaceOrSampleFiles() {
        val workspace = Workspace(folder.newFolder("cortex").resolve("home"))
        assertEquals(0L, UbuntuStorage.measure(workspace).total)
        assertFalse(workspace.home.exists())
    }
}
