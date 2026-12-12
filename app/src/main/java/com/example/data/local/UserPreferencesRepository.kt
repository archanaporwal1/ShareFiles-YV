package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.network.lan.SelfSignedTlsHelper
import com.example.protocol.DeviceAliasGenerator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "sharefiles_yv_prefs")

data class UserPreferences(
    val deviceId: String = "",
    val deviceAlias: String = "Swift Falcon",
    val fingerprintSha256: String = "",
    val isDarkMode: Boolean = true,
    val autoAcceptTrusted: Boolean = false,
    val signalingServerUrl: String = "https://sharefiles.yourview.in",
    val hasCompletedWelcome: Boolean = false
)

class UserPreferencesRepository(private val context: Context) {
    private object Keys {
        val DEVICE_ID = stringPreferencesKey("device_id")
        val DEVICE_ALIAS = stringPreferencesKey("device_alias")
        val FINGERPRINT = stringPreferencesKey("fingerprint_sha256")
        val IS_DARK_MODE = booleanPreferencesKey("is_dark_mode")
        val AUTO_ACCEPT_TRUSTED = booleanPreferencesKey("auto_accept_trusted")
        val SIGNALING_URL = stringPreferencesKey("signaling_server_url")
        val HAS_COMPLETED_WELCOME = booleanPreferencesKey("has_completed_welcome")
    }

    val preferencesFlow: Flow<UserPreferences> = context.dataStore.data.map { prefs ->
        UserPreferences(
            deviceId = prefs[Keys.DEVICE_ID] ?: "",
            deviceAlias = prefs[Keys.DEVICE_ALIAS] ?: "Swift Falcon",
            fingerprintSha256 = prefs[Keys.FINGERPRINT] ?: "",
            isDarkMode = prefs[Keys.IS_DARK_MODE] ?: true,
            autoAcceptTrusted = prefs[Keys.AUTO_ACCEPT_TRUSTED] ?: false,
            signalingServerUrl = prefs[Keys.SIGNALING_URL] ?: "https://sharefiles.yourview.in",
            hasCompletedWelcome = prefs[Keys.HAS_COMPLETED_WELCOME] ?: false
        )
    }

    suspend fun ensureInitialized(): UserPreferences {
        val current = context.dataStore.data.first()
        val existingId = current[Keys.DEVICE_ID]
        if (existingId.isNullOrBlank()) {
            val newId = DeviceAliasGenerator.generateDeviceId()
            val newAlias = DeviceAliasGenerator.randomAlias()
            val newFp = runCatching { SelfSignedTlsHelper.getOrCreateIdentity().sha256Fingerprint }
                .getOrElse { DeviceAliasGenerator.generateFingerprintSha256(newId) }
            context.dataStore.edit { prefs ->
                prefs[Keys.DEVICE_ID] = newId
                prefs[Keys.DEVICE_ALIAS] = newAlias
                prefs[Keys.FINGERPRINT] = newFp
                if (prefs[Keys.IS_DARK_MODE] == null) prefs[Keys.IS_DARK_MODE] = true
            }
        }
        return preferencesFlow.first()
    }

    suspend fun setDeviceAlias(alias: String) {
        val sanitized = alias.trim().take(32).ifEmpty { DeviceAliasGenerator.randomAlias() }
        context.dataStore.edit { it[Keys.DEVICE_ALIAS] = sanitized }
    }

    suspend fun setDarkMode(isDark: Boolean) {
        context.dataStore.edit { it[Keys.IS_DARK_MODE] = isDark }
    }

    suspend fun setAutoAcceptTrusted(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_ACCEPT_TRUSTED] = enabled }
    }

    suspend fun setSignalingServerUrl(url: String) {
        context.dataStore.edit { it[Keys.SIGNALING_URL] = url.trim() }
    }

    suspend fun markWelcomeCompleted() {
        context.dataStore.edit { it[Keys.HAS_COMPLETED_WELCOME] = true }
    }
}
