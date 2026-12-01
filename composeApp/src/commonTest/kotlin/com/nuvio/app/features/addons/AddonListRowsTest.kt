package com.nuvio.app.features.addons

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AddonListRowsTest {
    private val addons = listOf("https://a/manifest.json", "https://b/manifest.json").map { ManagedAddon(manifestUrl = it) }

    @Test
    fun rowsFollowTheInstalledAddonOrder() {
        assertEquals(
            listOf("addon-row:https://a/manifest.json", "addon-row:https://b/manifest.json"),
            buildAddonListRows(addons).map { it.reorderKey },
        )
    }

    @Test
    fun onlyAddonRowKeysAreAddonRows() {
        assertTrue(isAddonListRowKey("addon-row:https://a/manifest.json"))
        assertFalse(isAddonListRowKey("homescreen-catalog-row:a:movie:a1"))
    }
}
