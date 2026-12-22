package com.kanso.tv

import org.junit.Assert.assertEquals
import org.junit.Test

class PinnedAppsStoreTest {

    @Test
    fun parsePinnedPackages_handlesNullAndBlank() {
        assertEquals(emptyList<String>(), PinnedAppsStore.parsePinnedPackages(null))
        assertEquals(emptyList<String>(), PinnedAppsStore.parsePinnedPackages(""))
        assertEquals(emptyList<String>(), PinnedAppsStore.parsePinnedPackages(" , , "))
    }

    @Test
    fun parsePinnedPackages_deduplicatesAndCapsAtMax() {
        val raw = " com.netflix.ninja , org.videolan.vlc , com.netflix.ninja , com.plexapp.android , com.extra.app "
        assertEquals(
            listOf("com.netflix.ninja", "org.videolan.vlc", "com.plexapp.android"),
            PinnedAppsStore.parsePinnedPackages(raw)
        )
    }

    @Test
    fun serializePinnedPackages_formatsCleanly() {
        val input = listOf("com.a", " com.b ", "", "com.a", "com.c", "com.d")
        assertEquals("com.a,com.b,com.c", PinnedAppsStore.serializePinnedPackages(input))
    }
}
