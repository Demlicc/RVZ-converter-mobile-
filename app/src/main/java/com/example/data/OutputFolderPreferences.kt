package com.example.data

import android.content.Context
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first

private val Context.converterDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "rvz_converter_settings",
)

data class SavedOutputFolderState(
    val folderUri: Uri?,
    val folderLabel: String,
    val isSetupCompleted: Boolean,
    val permissionLost: Boolean = false,
)

object OutputFolderPreferences {
    const val DEFAULT_FOLDER_LABEL = "App-Exportverzeichnis (Standard)"

    private val KEY_TARGET_FOLDER_URI = stringPreferencesKey("target_folder_uri")
    private val KEY_TARGET_FOLDER_LABEL = stringPreferencesKey("target_folder_label")
    private val KEY_FOLDER_SETUP_COMPLETED = booleanPreferencesKey("folder_setup_completed")

    suspend fun load(context: Context): SavedOutputFolderState {
        val prefs = context.converterDataStore.data.first()
        val setupCompleted = prefs[KEY_FOLDER_SETUP_COMPLETED] ?: false
        val savedUriString = prefs[KEY_TARGET_FOLDER_URI]
        val savedLabel = prefs[KEY_TARGET_FOLDER_LABEL]

        if (savedUriString.isNullOrBlank()) {
            return SavedOutputFolderState(
                folderUri = null,
                folderLabel = DEFAULT_FOLDER_LABEL,
                isSetupCompleted = setupCompleted,
                permissionLost = false,
            )
        }

        val parsedUri = runCatching { Uri.parse(savedUriString) }.getOrNull()
        val hasPersistedGrant = parsedUri != null && context.contentResolver.persistedUriPermissions.any { perm ->
            perm.uri == parsedUri && perm.isWritePermission
        }

        return if (hasPersistedGrant) {
            SavedOutputFolderState(
                folderUri = parsedUri,
                folderLabel = savedLabel?.takeIf { it.isNotBlank() } ?: DEFAULT_FOLDER_LABEL,
                isSetupCompleted = true,
                permissionLost = false,
            )
        } else {
            SavedOutputFolderState(
                folderUri = null,
                folderLabel = DEFAULT_FOLDER_LABEL,
                isSetupCompleted = false,
                permissionLost = true,
            )
        }
    }

    suspend fun saveCustomFolder(
        context: Context,
        treeUri: Uri,
        label: String,
    ) {
        context.converterDataStore.edit { prefs ->
            prefs[KEY_TARGET_FOLDER_URI] = treeUri.toString()
            prefs[KEY_TARGET_FOLDER_LABEL] = label
            prefs[KEY_FOLDER_SETUP_COMPLETED] = true
        }
    }

    suspend fun saveDefaultAppFolder(context: Context) {
        context.converterDataStore.edit { prefs ->
            prefs.remove(KEY_TARGET_FOLDER_URI)
            prefs[KEY_TARGET_FOLDER_LABEL] = DEFAULT_FOLDER_LABEL
            prefs[KEY_FOLDER_SETUP_COMPLETED] = true
        }
    }
}
