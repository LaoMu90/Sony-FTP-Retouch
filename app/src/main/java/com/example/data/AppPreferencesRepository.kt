package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.DriveFolder
import com.example.model.DriveUploadMode
import com.example.model.FtpServerConfig
import com.example.model.RetouchSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "sony_ftp_retouch_prefs",
)

data class PersistedAppSettings(
    val ftpConfig: FtpServerConfig = FtpServerConfig(),
    val retouchSettings: RetouchSettings = RetouchSettings(),
    val selectedDriveFolder: DriveFolder? = null,
    val lastSignedInEmail: String? = null,
    val driveUploadMode: DriveUploadMode = DriveUploadMode.OAUTH_GOOGLE_SIGN_IN,
    val appsScriptUrl: String = "",
    val appsScriptSecret: String = "",
    val pastedFolderLink: String = "",
)

class AppPreferencesRepository(private val context: Context) {

    private object Keys {
        val FTP_PORT = intPreferencesKey("ftp_port")
        val FTP_USERNAME = stringPreferencesKey("ftp_username")
        val FTP_PASSWORD = stringPreferencesKey("ftp_password")
        val SKIN_SMOOTHING = intPreferencesKey("skin_smoothing_percent")
        val AUTO_WHITE_BALANCE = booleanPreferencesKey("auto_white_balance")
        val BLEMISH_REMOVAL = booleanPreferencesKey("blemish_removal")
        val DELAY_SECONDS = intPreferencesKey("delay_seconds")
        val DRIVE_FOLDER_ID = stringPreferencesKey("drive_folder_id")
        val DRIVE_FOLDER_NAME = stringPreferencesKey("drive_folder_name")
        val DRIVE_EMAIL = stringPreferencesKey("drive_email")
        val DRIVE_UPLOAD_MODE = stringPreferencesKey("drive_upload_mode")
        val APPS_SCRIPT_URL = stringPreferencesKey("apps_script_url")
        val APPS_SCRIPT_SECRET = stringPreferencesKey("apps_script_secret")
        val PASTED_FOLDER_LINK = stringPreferencesKey("pasted_folder_link")
    }

    val settingsFlow: Flow<PersistedAppSettings> = context.settingsDataStore.data.map { prefs ->
        val folderId = prefs[Keys.DRIVE_FOLDER_ID]
        val folderName = prefs[Keys.DRIVE_FOLDER_NAME]
        val folder = if (!folderId.isNullOrBlank() && !folderName.isNullOrBlank()) {
            DriveFolder(id = folderId, name = folderName)
        } else {
            null
        }
        val mode = runCatching {
            prefs[Keys.DRIVE_UPLOAD_MODE]?.let { DriveUploadMode.valueOf(it) }
        }.getOrNull() ?: DriveUploadMode.OAUTH_GOOGLE_SIGN_IN

        PersistedAppSettings(
            ftpConfig = FtpServerConfig(
                port = (prefs[Keys.FTP_PORT] ?: 2121).coerceIn(1024, 65535),
                username = prefs[Keys.FTP_USERNAME]?.takeIf { it.isNotBlank() } ?: "sony",
                password = prefs[Keys.FTP_PASSWORD]?.takeIf { it.isNotBlank() } ?: "a7iv2026",
            ),
            retouchSettings = RetouchSettings(
                skinSmoothingPercent = (prefs[Keys.SKIN_SMOOTHING] ?: 55).coerceIn(0, 100),
                autoWhiteBalance = prefs[Keys.AUTO_WHITE_BALANCE] ?: true,
                blemishRemoval = prefs[Keys.BLEMISH_REMOVAL] ?: true,
                delaySeconds = (prefs[Keys.DELAY_SECONDS] ?: 30).coerceIn(0, 300),
            ),
            selectedDriveFolder = folder,
            lastSignedInEmail = prefs[Keys.DRIVE_EMAIL],
            driveUploadMode = mode,
            appsScriptUrl = prefs[Keys.APPS_SCRIPT_URL].orEmpty(),
            appsScriptSecret = prefs[Keys.APPS_SCRIPT_SECRET].orEmpty(),
            pastedFolderLink = prefs[Keys.PASTED_FOLDER_LINK].orEmpty(),
        )
    }

    suspend fun saveFtpConfig(config: FtpServerConfig) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.FTP_PORT] = config.port.coerceIn(1024, 65535)
            prefs[Keys.FTP_USERNAME] = config.username.trim().ifBlank { "sony" }
            prefs[Keys.FTP_PASSWORD] = config.password.trim().ifBlank { "a7iv2026" }
        }
    }

    suspend fun saveRetouchSettings(settings: RetouchSettings) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.SKIN_SMOOTHING] = settings.skinSmoothingPercent.coerceIn(0, 100)
            prefs[Keys.AUTO_WHITE_BALANCE] = settings.autoWhiteBalance
            prefs[Keys.BLEMISH_REMOVAL] = settings.blemishRemoval
            prefs[Keys.DELAY_SECONDS] = settings.delaySeconds.coerceIn(0, 300)
        }
    }

    suspend fun saveSelectedDriveFolder(folder: DriveFolder?) {
        context.settingsDataStore.edit { prefs ->
            if (folder == null) {
                prefs.remove(Keys.DRIVE_FOLDER_ID)
                prefs.remove(Keys.DRIVE_FOLDER_NAME)
            } else {
                prefs[Keys.DRIVE_FOLDER_ID] = folder.id
                prefs[Keys.DRIVE_FOLDER_NAME] = folder.name
            }
        }
    }

    suspend fun saveDriveEmail(email: String?) {
        context.settingsDataStore.edit { prefs ->
            if (email.isNullOrBlank()) {
                prefs.remove(Keys.DRIVE_EMAIL)
            } else {
                prefs[Keys.DRIVE_EMAIL] = email
            }
        }
    }

    suspend fun saveDriveUploadMode(mode: DriveUploadMode) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.DRIVE_UPLOAD_MODE] = mode.name
        }
    }

    suspend fun saveAppsScriptConfig(url: String, secret: String, folderLink: String) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.APPS_SCRIPT_URL] = url.trim()
            prefs[Keys.APPS_SCRIPT_SECRET] = secret.trim()
            prefs[Keys.PASTED_FOLDER_LINK] = folderLink.trim()
        }
    }
}
