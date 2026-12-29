package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.AudioQuality
import com.example.data.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.sonoraSettingsDataStore: DataStore<Preferences> by
  preferencesDataStore(name = "sonora_settings")

data class SonoraSettings(
  val themeMode: ThemeMode = ThemeMode.SYSTEM,
  val audioQuality: AudioQuality = AudioQuality.HIGH,
  val eqEnabled: Boolean = false,
  /** EqPreset name; kept as text so preferences stay dependency-light. */
  val eqPreset: String = "FLAT",
  /** Per-band gains in millibels, device band count permitting. */
  val eqGainsMb: List<Int> = emptyList(),
  /** Natural-end crossfade length; 0 = off (default). */
  val crossfadeSeconds: Int = 0,
  /** Explicit downloads wait for an unmetered connection when true. */
  val downloadsWifiOnly: Boolean = false,
  /** Confirmed plays are recorded in the local history when true. */
  val historyEnabled: Boolean = true,
)

/**
 * Persists UI/audio preferences only. Songs, favorites, playlists, downloads
 * and play history live in their own private on-device files, never here
 * and never off the device.
 */
class SettingsRepository(private val context: Context) {
  private val themeKey = stringPreferencesKey("theme_mode")
  private val qualityKey = stringPreferencesKey("audio_quality")
  private val eqEnabledKey = booleanPreferencesKey("eq_enabled")
  private val eqPresetKey = stringPreferencesKey("eq_preset")
  private val eqGainsKey = stringPreferencesKey("eq_gains_mb")
  private val crossfadeKey = intPreferencesKey("crossfade_seconds")
  private val downloadsWifiOnlyKey = booleanPreferencesKey("downloads_wifi_only")
  private val historyEnabledKey = booleanPreferencesKey("history_enabled")

  val settingsFlow: Flow<SonoraSettings> =
    context.sonoraSettingsDataStore.data.map { prefs ->
      val theme =
        prefs[themeKey]?.let { name -> ThemeMode.entries.firstOrNull { it.name == name } }
          ?: ThemeMode.SYSTEM
      val quality =
        prefs[qualityKey]?.let { name -> AudioQuality.entries.firstOrNull { it.name == name } }
          ?: AudioQuality.HIGH
      SonoraSettings(
        themeMode = theme,
        audioQuality = quality,
        eqEnabled = prefs[eqEnabledKey] ?: false,
        eqPreset = prefs[eqPresetKey] ?: "FLAT",
        eqGainsMb =
          prefs[eqGainsKey]
            ?.split(",")
            ?.mapNotNull { it.trim().toIntOrNull() }
            ?: emptyList(),
        crossfadeSeconds = (prefs[crossfadeKey] ?: 0).coerceIn(0, 12),
        downloadsWifiOnly = prefs[downloadsWifiOnlyKey] ?: false,
        historyEnabled = prefs[historyEnabledKey] ?: true,
      )
    }

  suspend fun setThemeMode(mode: ThemeMode) {
    context.sonoraSettingsDataStore.edit { prefs -> prefs[themeKey] = mode.name }
  }

  suspend fun setAudioQuality(quality: AudioQuality) {
    context.sonoraSettingsDataStore.edit { prefs -> prefs[qualityKey] = quality.name }
  }

  suspend fun setEqEnabled(enabled: Boolean) {
    context.sonoraSettingsDataStore.edit { prefs -> prefs[eqEnabledKey] = enabled }
  }

  suspend fun setEqPreset(presetName: String, gainsMb: List<Int>) {
    context.sonoraSettingsDataStore.edit { prefs ->
      prefs[eqPresetKey] = presetName
      prefs[eqGainsKey] = gainsMb.joinToString(",")
    }
  }

  suspend fun setEqGains(gainsMb: List<Int>) {
    context.sonoraSettingsDataStore.edit { prefs ->
      prefs[eqPresetKey] = "CUSTOM"
      prefs[eqGainsKey] = gainsMb.joinToString(",")
    }
  }

  suspend fun setCrossfadeSeconds(seconds: Int) {
    context.sonoraSettingsDataStore.edit { prefs ->
      prefs[crossfadeKey] = seconds.coerceIn(0, 12)
    }
  }

  suspend fun setDownloadsWifiOnly(enabled: Boolean) {
    context.sonoraSettingsDataStore.edit { prefs ->
      prefs[downloadsWifiOnlyKey] = enabled
    }
  }

  suspend fun setHistoryEnabled(enabled: Boolean) {
    context.sonoraSettingsDataStore.edit { prefs ->
      prefs[historyEnabledKey] = enabled
    }
  }
}
