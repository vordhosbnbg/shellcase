package com.vordhosbn.shellcase.harnesses.codex

import com.vordhosbn.shellcase.runtime.GuestCommand
import com.vordhosbn.shellcase.runtime.ToolPackage
import com.vordhosbn.shellcase.workspace.Workspace

object Codex {
    const val VERSION = "0.178.0"
    val distribution = ToolPackage(
        name = "codex",
        url = "https://registry.npmjs.org/@openai/codex/-/codex-$VERSION-linux-arm64.tgz",
        sha256 = "634b235ced4f217344ba3a3a3d6ed21decdf41c87e9a0f59477ae87c9335950d",
        archiveRoot = "package/vendor/aarch64-unknown-linux-musl",
        executable = "bin/codex",
        checkStatus = "Checking Codex and Ubuntu packages…"
    )
    val scripts = listOf("cortex-login.py", "cortex-runtime.py")
    val login = GuestCommand("login")
    val checkLogin = GuestCommand("check")
    val signOut = GuestCommand("codex-logout")

    private fun home(workspace: Workspace) = workspace.toolHome(distribution.name)

    fun hasCatalog(workspace: Workspace) = home(workspace).resolve("models_cache.json").length() > 0
    fun guide(workspace: Workspace, notes: String) = AgentGuide(home(workspace), notes)
}
