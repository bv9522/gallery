/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.ai.edge.gallery.data.cloud

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/** Stable one-way identity for binding runtime evidence to the credential that produced it. */
internal fun cloudCredentialFingerprint(apiKey: String): String =
  MessageDigest.getInstance("SHA-256")
    .digest(apiKey.toByteArray(Charsets.UTF_8))
    .joinToString("") { byte -> "%02x".format(byte) }

/** Stores provider API keys in an Android Keystore-backed encrypted preferences file. */
interface CloudCredentialStore {
  fun getApiKey(provider: CloudProvider): String?
  fun setApiKey(provider: CloudProvider, apiKey: String)
  fun clearApiKey(provider: CloudProvider)

  /** Explicit provider-scoped spending consent; implementations default to disabled. */
  fun isPaidUsageEnabled(provider: CloudProvider): Boolean = false
  fun setPaidUsageEnabled(provider: CloudProvider, enabled: Boolean) = Unit
}

@Singleton
class EncryptedCloudCredentialStore @Inject constructor(
  @ApplicationContext context: Context,
) : CloudCredentialStore {
  private val preferences by lazy {
    val masterKey = MasterKey.Builder(context)
      .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
      .build()
    EncryptedSharedPreferences.create(
      context,
      "cloud_provider_credentials",
      masterKey,
      EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
      EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )
  }

  private fun paidUsagePreferenceKey(provider: CloudProvider): String = when (provider) {
    CloudProvider.GEMINI_DEVELOPER -> "gemini_developer_paid_usage_enabled"
    CloudProvider.OPENROUTER -> "openrouter_paid_usage_enabled"
  }

  private fun preferenceKey(provider: CloudProvider): String = when (provider) {
    CloudProvider.GEMINI_DEVELOPER -> "gemini_developer_api_key"
    CloudProvider.OPENROUTER -> "openrouter_api_key"
  }

  override fun getApiKey(provider: CloudProvider): String? =
    preferences.getString(preferenceKey(provider), null)?.takeIf { it.isNotBlank() }

  override fun setApiKey(provider: CloudProvider, apiKey: String) {
    require(apiKey.isNotBlank()) { "API key cannot be blank." }
    preferences.edit()
      .putString(preferenceKey(provider), apiKey.trim())
      .putBoolean(paidUsagePreferenceKey(provider), false)
      .apply()
  }

  override fun clearApiKey(provider: CloudProvider) {
    preferences.edit()
      .remove(preferenceKey(provider))
      .putBoolean(paidUsagePreferenceKey(provider), false)
      .apply()
  }

  override fun isPaidUsageEnabled(provider: CloudProvider): Boolean =
    preferences.getBoolean(paidUsagePreferenceKey(provider), false)

  override fun setPaidUsageEnabled(provider: CloudProvider, enabled: Boolean) {
    preferences.edit().putBoolean(paidUsagePreferenceKey(provider), enabled).apply()
  }
}
