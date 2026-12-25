package com.aistudio.localizador.data.repository

import android.content.SharedPreferences
import androidx.core.content.edit
import com.aistudio.localizador.data.model.AiProvider
import com.aistudio.localizador.data.model.AiProviderProfile
import com.aistudio.localizador.data.model.AiSettingsSnapshot
import com.aistudio.localizador.util.AppConstants

/**
 * Almacenamiento cifrado e independiente por proveedor de IA sobre EncryptedSharedPreferences.
 * Mantiene migración transparente desde `groq_api_key_v2` hacia el perfil [AiProvider.GROQ].
 */
object AiConfigStorage {

    fun load(encryptedPrefs: SharedPreferences): AiSettingsSnapshot {
        val activeProvider = AiProvider.fromId(
            encryptedPrefs.getString(AppConstants.Preferences.AI_ACTIVE_PROVIDER_KEY, null)
        )

        val profiles = AiProvider.entries.associateWith { provider ->
            val storedKey = encryptedPrefs.getString(apiKeyPref(provider), null)
            val resolvedKey = when {
                storedKey != null -> storedKey
                provider == AiProvider.GROQ -> loadLegacyGroqKey(encryptedPrefs)
                else -> ""
            }
            val storedModel = encryptedPrefs.getString(modelPref(provider), null)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: provider.defaultModel
            val customBaseUrl = if (provider == AiProvider.CUSTOM) {
                encryptedPrefs.getString(AppConstants.Preferences.AI_CUSTOM_BASE_URL_KEY, null)
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: provider.defaultBaseUrl
            } else {
                ""
            }
            AiProviderProfile(
                provider = provider,
                apiKey = resolvedKey,
                model = storedModel,
                customBaseUrl = customBaseUrl
            )
        }

        return AiSettingsSnapshot(
            activeProvider = activeProvider,
            profiles = profiles
        )
    }

    fun saveSnapshot(encryptedPrefs: SharedPreferences, snapshot: AiSettingsSnapshot) {
        encryptedPrefs.edit {
            putString(AppConstants.Preferences.AI_ACTIVE_PROVIDER_KEY, snapshot.activeProvider.id)
            AiProvider.entries.forEach { provider ->
                val profile = snapshot.profileFor(provider)
                putString(apiKeyPref(provider), profile.apiKey.trim())
                putString(modelPref(provider), profile.effectiveModel)
                if (provider == AiProvider.CUSTOM) {
                    putString(
                        AppConstants.Preferences.AI_CUSTOM_BASE_URL_KEY,
                        profile.customBaseUrl.trim().ifBlank { provider.defaultBaseUrl }
                    )
                }
            }
            // Retrocompatibilidad exclusivamente para Groq
            val groqKey = snapshot.profileFor(AiProvider.GROQ).apiKey.trim()
            putString(AppConstants.Preferences.GROQ_API_KEY_KEY, groqKey)
            remove(AppConstants.Preferences.GROQ_API_KEY_IV_KEY)
        }
    }

    fun saveProviderApiKey(
        encryptedPrefs: SharedPreferences,
        provider: AiProvider,
        apiKey: String
    ) {
        val cleanKey = apiKey.trim()
        encryptedPrefs.edit {
            putString(apiKeyPref(provider), cleanKey)
            if (provider == AiProvider.GROQ) {
                putString(AppConstants.Preferences.GROQ_API_KEY_KEY, cleanKey)
                remove(AppConstants.Preferences.GROQ_API_KEY_IV_KEY)
            }
        }
    }

    private fun loadLegacyGroqKey(encryptedPrefs: SharedPreferences): String {
        val iv = encryptedPrefs.getString(AppConstants.Preferences.GROQ_API_KEY_IV_KEY, null)
        return if (iv == null) {
            encryptedPrefs.getString(AppConstants.Preferences.GROQ_API_KEY_KEY, null) ?: ""
        } else {
            encryptedPrefs.edit { remove(AppConstants.Preferences.GROQ_API_KEY_KEY) }
            ""
        }
    }

    private fun apiKeyPref(provider: AiProvider): String =
        "${AppConstants.Preferences.AI_API_KEY_PREFIX}${provider.id}"

    private fun modelPref(provider: AiProvider): String =
        "${AppConstants.Preferences.AI_MODEL_PREFIX}${provider.id}"
}
