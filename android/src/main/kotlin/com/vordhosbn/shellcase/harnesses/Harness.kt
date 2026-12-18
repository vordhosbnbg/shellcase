package com.vordhosbn.shellcase.harnesses

import com.vordhosbn.shellcase.Job
import com.vordhosbn.shellcase.harnesses.codex.Codex
import com.vordhosbn.shellcase.runtime.ToolPackage
import com.vordhosbn.shellcase.workspace.Workspace

// Newer Bun builds (2.1.345 and 2.1.352) crash during --version under Cortex 1.30.6.
private const val CLAUDE_VERSION = "2.1.337"
private const val ANTIGRAVITY_VERSION = "1.6.0"
private const val NODE_VERSION = "22.24.0"

// T3's packaged executable cannot run the Antigravity browser helper or our provider client.
val providerNode = ToolPackage(
    name = "node",
    url = "https://nodejs.org/dist/v$NODE_VERSION/node-v$NODE_VERSION-linux-arm64.tar.gz",
    sha256 = "c43161714546e5d65752727747aa2cec49248b03429bc26d406a8c1b097cee85",
    archiveRoot = "node-v$NODE_VERSION-linux-arm64",
    executable = "bin/node"
)

enum class Harness(
    val title: String, val version: String, val sizeMB: Int, val distribution: ToolPackage,
    val install: Job, val login: Job, val check: Job, val signOut: Job, val uninstall: Job
) {
    CODEX("Codex", Codex.VERSION, 162, Codex.distribution,
        Job.CODEX, Job.LOGIN, Job.CHECK, Job.CODEX_SIGN_OUT, Job.CODEX_UNINSTALL),
    CLAUDE("Claude Code", CLAUDE_VERSION, 195, ToolPackage(
        name = "claude",
        url = "https://registry.npmjs.org/@anthropic-ai/claude-code-linux-arm64/-/claude-code-linux-arm64-$CLAUDE_VERSION.tgz",
        sha256 = "1911387cdcd5fa7ee40caa97705884d17e82e9f4f9dd7d7c94daea83eafcd20c",
        archiveRoot = "package",
        executable = "claude"
    ), Job.CLAUDE, Job.CLAUDE_LOGIN, Job.CLAUDE_CHECK, Job.CLAUDE_SIGN_OUT, Job.CLAUDE_UNINSTALL),
    ANTIGRAVITY("Antigravity", ANTIGRAVITY_VERSION, 119, ToolPackage(
        name = "antigravity",
        url = "https://storage.googleapis.com/antigravity-public/antigravity-cli/$ANTIGRAVITY_VERSION-6289397793030144/linux-arm/cli_linux_arm64.tar.gz",
        sha256 = "b638ca47e4d6accf481455061cd8108daea8b89ac92f76594aa06ded6a3b4ae8",
        archiveRoot = "",
        executable = "agy",
        archiveExecutable = "antigravity"
    ), Job.ANTIGRAVITY, Job.ANTIGRAVITY_LOGIN, Job.ANTIGRAVITY_CHECK,
        Job.ANTIGRAVITY_SIGN_OUT, Job.ANTIGRAVITY_UNINSTALL);

    companion object {
        fun forJob(job: Job) = entries.singleOrNull {
            job == it.install || job == it.login || job == it.check || job == it.signOut || job == it.uninstall
        }
    }

    fun needsNode(workspace: Workspace) = login.requiresOnline && !providerNode.installed(workspace)

    fun packages(workspace: Workspace) = buildList {
        if (needsNode(workspace)) add(providerNode)
        if (!distribution.installed(workspace)) add(distribution)
    }
}
