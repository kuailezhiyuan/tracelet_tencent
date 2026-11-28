package dev.tracelet.tencent

import android.content.Context

internal data class Configuration(val apiKey: String? = null)

internal interface ConfigurationStore {
    fun load(): Configuration
    fun save(configuration: Configuration)
}

internal class PreferencesConfigurationStore(context: Context) : ConfigurationStore {
    private val preferences = context.getSharedPreferences("tracelet_tencent", Context.MODE_PRIVATE)

    override fun load() = Configuration(
        preferences.getString("androidApiKey", null),
    )

    override fun save(configuration: Configuration) {
        check(preferences.edit()
            .putString("androidApiKey", configuration.apiKey)
            .commit()) { "Could not persist Tencent location configuration" }
    }
}
