package com.nuvio.app.features.addons

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle

internal const val ADDON_ROW_KEY_PREFIX = "addon-row:"

internal sealed interface AddonListRow {
    val reorderKey: String

    data class Installed(val addon: ManagedAddon) : AddonListRow {
        override val reorderKey: String
            get() = ADDON_ROW_KEY_PREFIX + addon.manifestUrl
    }
}

internal fun buildAddonListRows(addons: List<ManagedAddon>): List<AddonListRow> =
    addons.map { AddonListRow.Installed(it) }

@Composable
internal fun rememberAddonListRows(): List<AddonListRow> {
    LaunchedEffect(Unit) {
        AddonRepository.initialize()
    }
    val uiState by AddonRepository.uiState.collectAsStateWithLifecycle()
    return remember(uiState.addons) { buildAddonListRows(uiState.addons) }
}

internal fun isAddonListRowKey(key: String): Boolean = key.startsWith(ADDON_ROW_KEY_PREFIX)

internal fun moveAddonListRow(fromKey: Any, toKey: Any): Boolean {
    if (fromKey !is String || toKey !is String) return false
    val urls = AddonRepository.uiState.value.addons.map { it.manifestUrl }
    val fromIndex = urls.indexOf(fromKey.removePrefix(ADDON_ROW_KEY_PREFIX))
    val toIndex = urls.indexOf(toKey.removePrefix(ADDON_ROW_KEY_PREFIX))
    if (fromIndex < 0 || toIndex < 0 || fromIndex == toIndex) return false
    return AddonRepository.moveAddon(fromIndex, toIndex)
}
