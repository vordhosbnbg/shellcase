package com.vordhosbn.shellcase.camera

import com.vordhosbn.shellcase.runtime.bridgeRequest
import org.junit.Assert.*
import org.junit.Test

class CameraTest {
    private val limits = CameraLimits(mapOf(
        PhotoFormat.JPEG to listOf("4000x3000", "640x480"),
        PhotoFormat.DNG to listOf("4000x3000")
    ), 0.6f..10f, 50..3200, 100000L..100000000L, 10f, setOf("auto", "daylight"))
    private val defaults = PhotoSettings("rear", PhotoFormat.JPEG, "640x480")
    private fun command(wire: String) = CameraCommand.parse(("$wire\n").byteInputStream().bridgeRequest(255))

    @Test fun discoveryCannotStartACamera() {
        assertEquals("list", command("list").op)
        assertEquals("status", command("status").op)
        assertEquals("physical-5", command("info physical-5").lens)
        for (invalid in listOf("enable", "open", "background", "capture", "status rear", "info ../rear",
            "capture rear - - - - - - - extra", "capture rear jpg - - - - - -",
            "capture rear - 0x100 - - - - -", "capture rear - - NaN - - - -",
            "capture rear - - - 100 - - -", "capture rear - - - - 0.5 - -",
            "capture rear - - - 100 0.0000001 - -", "capture rear - - - 100 1e99 - -",
            "capture rear - - - - - -1 -", "capture rear - - - - - - torch")) {
            assertThrows(invalid, IllegalArgumentException::class.java) { command(invalid) }
        }
    }

    @Test fun manualValuesUseMillisecondsAndLensSpecificLimits() {
        val shot = command("capture rear dng - 3 200 0.125 0 daylight")
        assertEquals(125000L, shot.exposureNs)
        assertEquals(0f, shot.focus)
        assertEquals(PhotoSettings("rear", PhotoFormat.DNG, "4000x3000"), limits.resolve(shot, defaults))
        assertEquals(defaults, limits.resolve(command("capture rear - - - - - - -"), defaults))
        for (invalid in listOf(shot.copy(lens = "front"), shot.copy(size = "640x480"), shot.copy(zoom = 10.1f),
            shot.copy(iso = 40), shot.copy(exposureNs = 100000001L), shot.copy(focus = 11f),
            shot.copy(wb = "cloudy"))) {
            assertThrows(CameraError::class.java) { limits.resolve(invalid, defaults) }
        }
    }

    @Test fun unsupportedModesNeverFallBackToAnotherLensOrFormat() {
        val simple = limits.copy(sizes = mapOf(PhotoFormat.JPEG to listOf("640x480")),
            zoom = 1f..1f, iso = null, exposure = null, focus = null)
        val shot = command("capture rear - - - - - - -")
        for (invalid in listOf(shot.copy(lens = "physical-2"), shot.copy(format = PhotoFormat.DNG),
            shot.copy(focus = 0f), shot.copy(zoom = 2f), shot.copy(iso = 100, exposureNs = 1000000))) {
            assertThrows(CameraError::class.java) { simple.resolve(invalid, defaults) }
        }
    }
}
