package dev.arcdesk.app

import org.junit.Assert.assertTrue
import org.junit.Test

class AppInfoTest {
    @Test fun summaryNamesTheCoreEncodings() {
        val s = AppInfo.summary()
        assertTrue(s, "ZRLE" in s && "Tight" in s)
    }
}
