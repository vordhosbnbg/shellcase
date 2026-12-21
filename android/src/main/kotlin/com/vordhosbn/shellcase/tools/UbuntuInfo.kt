package com.vordhosbn.shellcase.tools

import android.annotation.SuppressLint

/** Only accept the fields emitted by ubuntu-info.sh. PTY output is never displayed verbatim. */
internal data class UbuntuInfo(
    val release: String?, val architecture: String, val bash: String,
    val dns: List<String>, val accessible: Set<String>, val diagnostics: Diagnostics?
) {
    data class Diagnostics(val packages: Boolean, val workspace: Boolean, val lookup: Boolean)

    companion object {
        // Literal guest paths handled by Cortex, not Android file API locations.
        @SuppressLint("SdCardPath")
        val androidPaths = listOf("/sdcard", "/storage", "/system", "/proc", "/sys")

        fun parse(output: String): UbuntuInfo? {
            val lines = output.lineSequence().filter { it.length <= 160 }.toList()
            if ("ubuntu=done" !in lines) return null
            fun values(key: String) = lines.filter { it.startsWith("$key=") }.map { it.substringAfter('=') }
            val bash = values("bash").singleOrNull()?.takeIf { it.matches(Regex("[0-9.]+")) } ?: return null
            val arch = values("arch").singleOrNull()?.takeIf { it.matches(Regex("[a-zA-Z0-9_-]+")) } ?: return null
            val release = values("release").firstOrNull()?.trim('"', '\'')
                ?.takeIf { it.matches(Regex("[a-zA-Z0-9 .()_-]{1,60}")) }
            val dns = values("dns").filter { it.matches(Regex("[0-9a-fA-F.:]+(%[a-zA-Z0-9_-]+)?")) }
            val diagnostics = if ("diagnostics=done" in lines) Diagnostics(
                "packages=ok" in lines, "workspace=ok" in lines, "lookup=ok" in lines
            ) else null
            return UbuntuInfo(release, arch, bash, dns.distinct(), values("accessible").intersect(androidPaths), diagnostics)
        }
    }
}
