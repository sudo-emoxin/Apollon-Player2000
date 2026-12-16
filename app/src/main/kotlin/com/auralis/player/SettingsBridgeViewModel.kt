package com.auralis.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.auralis.player.settings.SettingsDataStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import com.auralis.player.settings.AppSettings
import javax.inject.Inject

/**
 * Thin Hilt-injectable bridge so MainActivity (which isn't itself a good
 * place for business logic) can read the live settings stream to drive
 * [com.auralis.player.ui.theme.AuralisTheme]. Screens that need settings
 * beyond theming inject SettingsDataStore directly instead.
 */
@HiltViewModel
class SettingsBridgeViewModel @Inject constructor(
    settingsDataStore: SettingsDataStore,
) : ViewModel() {
    val settings: Flow<AppSettings> = settingsDataStore.settings

    /**
     * The same settings, but null until the saved values have actually been read, and kept by this view
     * model afterwards: the startup loading screen stays up until they are applied (no flash of the default
     * theme), and an Activity recreated later gets the value at once instead of null again.
     */
    val loaded: StateFlow<AppSettings?> = settingsDataStore.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
}
