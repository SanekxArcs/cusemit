package dev.od.cusemit.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {
    @Test
    fun readsOnlyAndroidTags() {
        assertEquals("1.2.3", Updater.versionFromTag("android-v1.2.3"))
        assertEquals("10.0.12", Updater.versionFromTag("android-v10.0.12"))
        assertNull(Updater.versionFromTag("v1.2.3")) // a web release
        assertNull(Updater.versionFromTag("android-v1.2"))
        assertNull(Updater.versionFromTag("android-v1.2.3-beta"))
        assertNull(Updater.versionFromTag(""))
    }

    @Test
    fun comparesVersionsNumberByNumber() {
        assertTrue(Updater.isNewer("1.2.0", "1.1.0"))
        assertTrue(Updater.isNewer("1.10.0", "1.9.9"))
        assertTrue(Updater.isNewer("2.0.0", "1.99.99"))
        assertFalse(Updater.isNewer("1.1.0", "1.1.0"))
        assertFalse(Updater.isNewer("1.0.9", "1.1.0"))
    }
}
