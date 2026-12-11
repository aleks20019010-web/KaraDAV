package com.filebridge.karadav.data

import android.content.Context

data class ConnectionSettings(
    val serverUrl: String = "http://192.168.0.40:8081/files/demo",
    val startFolder: String = "/",
    val username: String = "",
    val password: String = "",
    val allowInsecureSsl: Boolean = false,
    val localFolderUri: String? = null
)

class SettingsRepository(context: Context) {
    private val prefs = context.getSharedPreferences("filebridge_prefs", Context.MODE_PRIVATE)

    fun load(): ConnectionSettings {
        return ConnectionSettings(
            serverUrl = prefs.getString("server_url", "http://192.168.0.40:8081/files/demo") ?: "http://192.168.0.40:8081/files/demo",
            startFolder = prefs.getString("start_folder", "/") ?: "/",
            username = prefs.getString("username", "") ?: "",
            password = prefs.getString("password", "") ?: "",
            allowInsecureSsl = prefs.getBoolean("allow_insecure_ssl", false),
            localFolderUri = prefs.getString("local_folder_uri", null)
        )
    }

    fun save(settings: ConnectionSettings) {
        prefs.edit()
            .putString("server_url", settings.serverUrl.trim())
            .putString("start_folder", settings.startFolder.trim().ifEmpty { "/" })
            .putString("username", settings.username)
            .putString("password", settings.password)
            .putBoolean("allow_insecure_ssl", settings.allowInsecureSsl)
            .putString("local_folder_uri", settings.localFolderUri)
            .apply()
    }
}
