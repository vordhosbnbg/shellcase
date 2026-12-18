package com.vordhosbn.shellcase.runtime

import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneNameTest {
    @Test fun prefersARealHostName() {
        assertEquals("phone.lan", PhoneName.choose("phone.lan", "My phone", "Model"))
    }

    @Test fun usesAndroidNameForLoopbackHosts() {
        for (host in listOf(null, "  ", "localhost", "LOCALHOST.localdomain", "(none)", "unknown")) {
            assertEquals("Моят телефон 📱", PhoneName.choose(host, "  Моят\nтелефон\u0000📱 ", "Model"))
        }
    }

    @Test fun fallsBackWhenDeviceNameIsUnavailable() {
        assertEquals("SM-S908B", PhoneName.choose("localhost", null, "SM-S908B"))
        assertEquals("Shellcase", PhoneName.choose(null, "localhost", "unknown"))
    }

    @Test fun respectsT3NameLimitWithoutSplittingUnicode() {
        val prefix = "a".repeat(63)
        assertEquals(prefix, PhoneName.choose(null, prefix + "📱", null))
        assertEquals(prefix + "b", PhoneName.choose(null, prefix + "bc", null))
    }
}
