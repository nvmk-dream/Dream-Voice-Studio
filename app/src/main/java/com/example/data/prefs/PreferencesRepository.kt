package com.example.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "dream_voice_prefs")

class PreferencesRepository(private val context: Context) {

    private object Keys {
        val ACTIVE_PACK_ID = stringPreferencesKey("active_pack_id")
        val SELECTED_PROFILE_ID = longPreferencesKey("selected_profile_id")
        val LAST_SPEED = floatPreferencesKey("last_speed")
        val CUSTOM_PACKS_JSON = stringPreferencesKey("custom_packs_json")
        val SPOKEN_STYLE = booleanPreferencesKey("spoken_style")
    }

    val activePackId: Flow<String?> = context.dataStore.data.map { prefs ->
        prefs[Keys.ACTIVE_PACK_ID]
    }

    val selectedProfileId: Flow<Long?> = context.dataStore.data.map { prefs ->
        prefs[Keys.SELECTED_PROFILE_ID]
    }

    val lastSpeed: Flow<Float> = context.dataStore.data.map { prefs ->
        (prefs[Keys.LAST_SPEED] ?: 1.0f).coerceIn(0.5f, 2.0f)
    }

    val customPacksJson: Flow<String?> = context.dataStore.data.map { prefs ->
        prefs[Keys.CUSTOM_PACKS_JSON]
    }

    val spokenStyle: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[Keys.SPOKEN_STYLE] ?: true
    }

    suspend fun setActivePackId(packId: String?) {
        context.dataStore.edit { prefs ->
            if (packId == null) {
                prefs.remove(Keys.ACTIVE_PACK_ID)
            } else {
                prefs[Keys.ACTIVE_PACK_ID] = packId
            }
        }
    }

    suspend fun setSelectedProfileId(profileId: Long?) {
        context.dataStore.edit { prefs ->
            if (profileId == null || profileId <= 0L) {
                prefs.remove(Keys.SELECTED_PROFILE_ID)
            } else {
                prefs[Keys.SELECTED_PROFILE_ID] = profileId
            }
        }
    }

    suspend fun setLastSpeed(speed: Float) {
        context.dataStore.edit { prefs ->
            prefs[Keys.LAST_SPEED] = speed.coerceIn(0.5f, 2.0f)
        }
    }

    suspend fun setCustomPacksJson(json: String) {
        context.dataStore.edit { prefs ->
            prefs[Keys.CUSTOM_PACKS_JSON] = json
        }
    }

    suspend fun setSpokenStyle(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.SPOKEN_STYLE] = enabled
        }
    }
}
