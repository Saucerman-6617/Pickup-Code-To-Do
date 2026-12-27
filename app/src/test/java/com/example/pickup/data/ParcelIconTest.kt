package com.example.pickup.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ParcelIconTest {

    @Test
    fun entries_hasTwelveIcons() {
        assertEquals(12, ParcelIcon.entries.size)
    }

    @Test
    fun keys_areUniqueAndDefaultIsDefault() {
        val keys = ParcelIcon.entries.map { it.key }
        assertEquals(12, keys.toSet().size)
        assertEquals("default", ParcelIcon.DEFAULT.key)
    }

    @Test
    fun labels_areUnique() {
        val labels = ParcelIcon.entries.map { it.label }
        assertEquals(12, labels.toSet().size)
    }

    @Test
    fun byKey_nullOrEmptyFallsBackToDefault() {
        assertEquals(ParcelIcon.DEFAULT, ParcelIcon.byKey(null))
        assertEquals(ParcelIcon.DEFAULT, ParcelIcon.byKey(""))
    }

    @Test
    fun byKey_knownKeysResolveToEnum() {
        assertEquals(ParcelIcon.FRESH, ParcelIcon.byKey("fresh"))
        assertEquals(ParcelIcon.PET, ParcelIcon.byKey("pet"))
    }

    @Test
    fun byKey_unknownKeysFallBackToDefault() {
        assertEquals(ParcelIcon.DEFAULT, ParcelIcon.byKey("express"))
        assertEquals(ParcelIcon.DEFAULT, ParcelIcon.byKey("removed_v9"))
    }

    @Test
    fun persistKey_defaultIsNullOthersAreKeys() {
        assertEquals(null, ParcelIcon.persistKey(ParcelIcon.DEFAULT))
        assertEquals("fresh", ParcelIcon.persistKey(ParcelIcon.FRESH))
        assertEquals("pet", ParcelIcon.persistKey(ParcelIcon.PET))
    }

    @Test
    fun colors_areFullyOpaque() {
        ParcelIcon.entries.forEach { icon ->
            assertEquals("light alpha ${icon.key}", 0xFFL, icon.colorLight ushr 24)
            assertEquals("dark alpha ${icon.key}", 0xFFL, icon.colorDark ushr 24)
        }
        assertTrue(ParcelIcon.entries.all { it.colorLight in 0..0xFFFFFFFFL })
        assertTrue(ParcelIcon.entries.all { it.colorDark in 0..0xFFFFFFFFL })
    }
}
