package com.multiroute.hook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

class CachedFileSnapshotTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test fun invalidationReloadsEqualSizeReplacementEvenWithSameTimestamp() {
        val file = tempFolder.newFile()
        file.writeText("10568 tun0")
        val snapshot = CachedFileSnapshot(file.path, "", minStatIntervalMs = 1500, nowMs = { 100L }) { it }
        assertEquals("10568 tun0", snapshot.read().value)
        val replacement = tempFolder.newFile()
        replacement.writeText("10568 tun1")
        assertTrue(replacement.setLastModified(file.lastModified()))
        Files.move(replacement.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        snapshot.invalidate()
        assertEquals("10568 tun1", snapshot.read().value)
    }

    @Test
    fun missingFileReturnsDefaultAndSkipsRepeatedParsing() {
        val missing = File(tempFolder.root, "missing.txt")
        var parseCalls = 0
        val snapshot = CachedFileSnapshot(missing.absolutePath, defaultValue = "DEFAULT") {
            parseCalls++
            it
        }

        val first = snapshot.read()
        assertFalse(first.exists)
        assertTrue(first.changed)
        assertEquals("DEFAULT", first.value)

        val second = snapshot.read()
        assertFalse(second.exists)
        assertFalse(second.changed)
        assertEquals("DEFAULT", second.value)
        assertEquals(0, parseCalls)
    }

    @Test
    fun cachesByMtimeAndLengthUntilModifiedOrDeleted() {
        val file = File(tempFolder.root, "rules.cache")
        var parseCalls = 0
        val snapshot = CachedFileSnapshot(file.absolutePath, defaultValue = emptyList<String>()) { raw ->
            parseCalls++
            raw.lines().filter { it.isNotEmpty() }
        }

        assertFalse(snapshot.read().exists)

        file.writeText("10568 tun0")
        val created = snapshot.read()
        assertTrue(created.exists)
        assertTrue(created.changed)
        assertEquals(listOf("10568 tun0"), created.value)
        assertEquals(1, parseCalls)

        val cached = snapshot.read()
        assertTrue(cached.exists)
        assertFalse(cached.changed)
        assertEquals(listOf("10568 tun0"), cached.value)
        assertEquals(1, parseCalls)

        file.writeText("10568 tun0\n10569 wlan0")
        val updated = snapshot.read()
        assertTrue(updated.exists)
        assertTrue(updated.changed)
        assertEquals(listOf("10568 tun0", "10569 wlan0"), updated.value)
        assertEquals(2, parseCalls)

        assertTrue(file.delete())
        val deleted = snapshot.read()
        assertFalse(deleted.exists)
        assertTrue(deleted.changed)
        assertEquals(emptyList<String>(), deleted.value)
        assertEquals(2, parseCalls)
    }

    @Test
    fun throttlesStatChecksWithinIntervalAndHonorsForceOrInvalidate() {
        val file = File(tempFolder.root, "config.txt")
        file.writeText("v1")
        var clock = 1_000L
        var parseCalls = 0
        val snapshot = CachedFileSnapshot(
            path = file.absolutePath,
            defaultValue = "",
            minStatIntervalMs = 500L,
            nowMs = { clock }
        ) {
            parseCalls++
            it
        }

        assertEquals("v1", snapshot.read().value)
        assertEquals(1, parseCalls)

        file.writeText("v2_longer")
        clock += 200L
        val throttled = snapshot.read()
        assertFalse(throttled.changed)
        assertEquals("v1", throttled.value)
        assertEquals(1, parseCalls)

        val forced = snapshot.read(force = true)
        assertTrue(forced.changed)
        assertEquals("v2_longer", forced.value)
        assertEquals(2, parseCalls)

        file.writeText("v3_even_longer")
        snapshot.invalidate()
        val invalidated = snapshot.read()
        assertTrue(invalidated.changed)
        assertEquals("v3_even_longer", invalidated.value)
        assertEquals(3, parseCalls)
    }
}
