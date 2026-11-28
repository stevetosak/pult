package net.tosak.pult

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockTest {
    private var clock = 0L
    private val lock = AppLock(grace = 60_000, now = { clock })

    @Test
    fun lockedAtStartUntilUnlocked() {
        assertTrue(lock.locked.value)
        lock.unlock()
        assertFalse(lock.locked.value)
    }

    @Test
    fun aShortTripToTheBrowserKeepsItOpen() {
        lock.unlock()
        lock.onBackground()
        clock += 30_000
        lock.onForeground()
        assertFalse(lock.locked.value)
    }

    @Test
    fun moreThanTheGraceLocksIt() {
        lock.unlock()
        lock.onBackground()
        clock += 60_001
        lock.onForeground()
        assertTrue(lock.locked.value)
    }

    @Test
    fun aForegroundWithoutABackgroundChangesNothing() {
        lock.unlock()
        clock += 10 * 60_000
        lock.onForeground()
        assertFalse(lock.locked.value)
    }
}

class BannerTest {
    @Test
    fun aCheckBannerHasItsLinkAndHost() {
        val b = Banner.parse(
            "m1",
            "# Tailscale SSH requires an additional check.\n# To authenticate, visit: https://login.tailscale.com/a/abc123\n",
        )
        assertEquals("login.tailscale.com", b.host)
        assertEquals("https://login.tailscale.com/a/abc123", b.link.toString())
    }

    @Test
    fun onlyHttpsLinksAreOffered() {
        assertNull(Banner.parse("m1", "visit http://example.com/a").link)
        assertNull(Banner.parse("m1", "# Authentication checked with Tailscale SSH.").link)
        assertNull(Banner.parse("m1", "open https:///nohost").link)
    }
}
