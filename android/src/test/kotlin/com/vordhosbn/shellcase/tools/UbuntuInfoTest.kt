package com.vordhosbn.shellcase.tools

import org.junit.Assert.*
import org.junit.Test

class UbuntuInfoTest {
    private val details = listOf(
        "bash=5.3.8", "arch=aarch64", "release=\"Ubuntu 26.04.1 LTS\"",
        "dns=192.168.1.1", "dns=fe80::1%wlan0", "dns=192.168.1.1",
        "accessible=/system", "accessible=/sdcard", "ubuntu=done"
    ).joinToString("\r\n")

    @Test fun parsesTerminalOutputWithoutAssumingThatDiagnosticsRan() {
        val info = requireNotNull(UbuntuInfo.parse(details))
        assertEquals("Ubuntu 26.04.1 LTS", info.release)
        assertEquals("5.3.8", info.bash)
        assertEquals("aarch64", info.architecture)
        assertEquals(listOf("192.168.1.1", "fe80::1%wlan0"), info.dns)
        assertEquals(setOf("/sdcard", "/system"), info.accessible)
        assertNull(info.diagnostics)
    }

    @Test fun dnsFailureDoesNotHideTheWorkingShellOrOtherChecks() {
        val info = requireNotNull(UbuntuInfo.parse(details.replace("ubuntu=done",
            "packages=ok\nworkspace=ok\ndiagnostics=done\nubuntu=done")))
        assertEquals(UbuntuInfo.Diagnostics(true, true, false), info.diagnostics)
    }

    @Test fun rejectsIncompleteResponsesAndDiscardsUnexpectedGuestOutput() {
        assertNull(UbuntuInfo.parse(details.substringBefore("ubuntu=done")))
        assertNull(UbuntuInfo.parse("ubuntu=done"))
        val info = requireNotNull(UbuntuInfo.parse(details.replace("Ubuntu 26.04.1 LTS", "private@example.test")
            .replace("ubuntu=done", "dns=https://example.test\naccessible=/private\nubuntu=done")))
        assertNull(info.release)
        assertFalse(info.toString().contains("example.test"))
        assertFalse(info.toString().contains("/private"))
    }
}
