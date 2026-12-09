package com.example.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.datastore.preferences.core.edit
import com.example.model.ConversionOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File

private val Context.converterDataStore by androidx.datastore.preferences.preferencesDataStore(
    name = "rvz_converter_settings",
)

data class SavedOutputFolderState(
    val folderUri: Uri?,
    val folderLabel: String,
    val folderPath: String,
    val useAppSubfolder: Boolean,
    val verifyIntegrity: Boolean,
    val isSetupCompleted: Boolean,
    val permissionLost: Boolean = false,
)

object OutputFolderPreferences {
    const val DEFAULT_FOLDER_LABEL = "App-Exportverzeichnis (RVZ Converter)"

    private val KEY_TARGET_FOLDER_URI = androidx.datastore.preferences.core.stringPreferencesKey("target_folder_uri")
    private val KEY_TARGET_FOLDER_LABEL = androidx.datastore.preferences.core.stringPreferencesKey("target_folder_label")
    private val KEY_TARGET_FOLDER_PATH = androidx.datastore.preferences.core.stringPreferencesKey("target_folder_path")
    private val KEY_USE_APP_SUBFOLDER = androidx.datastore.preferences.core.booleanPreferencesKey("use_app_subfolder")
    private val KEY_VERIFY_INTEGRITY = androidx.datastore.preferences.core.booleanPreferencesKey("verify_integrity")
    private val KEY_FOLDER_SETUP_COMPLETED = androidx.datastore.preferences.core.booleanPreferencesKey("folder_setup_completed")

    suspend fun load(context: Context): SavedOutputFolderState = withContext(Dispatchers.IO) {
        val prefs = context.converterDataStore.data.first()
        val setupCompleted = prefs[KEY_FOLDER_SETUP_COMPLETED] ?: false
        val savedUriString = prefs[KEY_TARGET_FOLDER_URI]
        val savedLabel = prefs[KEY_TARGET_FOLDER_LABEL]
        val useSubfolder = prefs[KEY_USE_APP_SUBFOLDER] ?: true
        val verifyIntegrity = prefs[KEY_VERIFY_INTEGRITY] ?: true

        if (savedUriString.isNullOrBlank()) {
            val defaultPath = resolveReadableFolderPath(
                context = context,
                treeUri = null,
                useAppSubfolder = true,
            )
            return@withContext SavedOutputFolderState(
                folderUri = null,
                folderLabel = DEFAULT_FOLDER_LABEL,
                folderPath = defaultPath,
                useAppSubfolder = true,
                verifyIntegrity = verifyIntegrity,
                isSetupCompleted = setupCompleted,
                permissionLost = false,
            )
        }

        val parsedUri = runCatching { Uri.parse(savedUriString) }.getOrNull()
        val hasPersistedGrant = parsedUri != null && context.contentResolver.persistedUriPermissions.any { perm ->
            perm.uri == parsedUri && perm.isWritePermission
        }

        if (hasPersistedGrant && parsedUri != null) {
            val resolvedPath = prefs[KEY_TARGET_FOLDER_PATH]?.takeIf { it.isNotBlank() }
                ?: resolveReadableFolderPath(context, parsedUri, useSubfolder)
            SavedOutputFolderState(
                folderUri = parsedUri,
                folderLabel = savedLabel?.takeIf { it.isNotBlank() } ?: DEFAULT_FOLDER_LABEL,
                folderPath = resolvedPath,
                useAppSubfolder = useSubfolder,
                verifyIntegrity = verifyIntegrity,
                isSetupCompleted = true,
                permissionLost = false,
            )
        } else {
            val defaultPath = resolveReadableFolderPath(context, null, useAppSubfolder = true)
            SavedOutputFolderState(
                folderUri = null,
                folderLabel = DEFAULT_FOLDER_LABEL,
                folderPath = defaultPath,
                useAppSubfolder = true,
                verifyIntegrity = verifyIntegrity,
                isSetupCompleted = false,
                permissionLost = true,
            )
        }
    }

    suspend fun saveCustomFolder(
        context: Context,
        treeUri: Uri,
        label: String,
        path: String,
        useAppSubfolder: Boolean,
    ) {
        context.converterDataStore.edit { prefs ->
            prefs[KEY_TARGET_FOLDER_URI] = treeUri.toString()
            prefs[KEY_TARGET_FOLDER_LABEL] = label
            prefs[KEY_TARGET_FOLDER_PATH] = path
            prefs[KEY_USE_APP_SUBFOLDER] = useAppSubfolder
            prefs[KEY_FOLDER_SETUP_COMPLETED] = true
        }
    }

    suspend fun saveDefaultAppFolder(context: Context): String {
        val defaultPath = resolveReadableFolderPath(context, null, useAppSubfolder = true)
        File(defaultPath).mkdirs()
        context.converterDataStore.edit { prefs ->
            prefs.remove(KEY_TARGET_FOLDER_URI)
            prefs[KEY_TARGET_FOLDER_LABEL] = DEFAULT_FOLDER_LABEL
            prefs[KEY_TARGET_FOLDER_PATH] = defaultPath
            prefs[KEY_USE_APP_SUBFOLDER] = true
            prefs[KEY_FOLDER_SETUP_COMPLETED] = true
        }
        return defaultPath
    }

    suspend fun saveVerifyIntegrity(context: Context, enabled: Boolean) {
        context.converterDataStore.edit { prefs ->
            prefs[KEY_VERIFY_INTEGRITY] = enabled
        }
    }

    fun isSameAsAppSubfolderName(
        context: Context,
        treeUri: Uri,
        subfolderName: String = ConversionOptions.APP_OUTPUT_SUBFOLDER_NAME,
    ): Boolean {
        val name = queryTreeDisplayName(context, treeUri)
        return name.equals(subfolderName, ignoreCase = true)
    }

    fun queryTreeDisplayName(context: Context, treeUri: Uri): String {
        val resolver = context.contentResolver
        val treeDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
        if (treeDocId != null) {
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
            runCatching {
                resolver.query(
                    docUri,
                    arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val name = cursor.getString(0)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        }
        return treeUri.lastPathSegment?.substringAfterLast(':') ?: "Ausgewählter Ordner"
    }

    fun resolveReadableFolderPath(
        context: Context,
        treeUri: Uri?,
        useAppSubfolder: Boolean,
        subfolderName: String = ConversionOptions.APP_OUTPUT_SUBFOLDER_NAME,
    ): String {
        if (treeUri == null) {
            val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
            val folderName = if (useAppSubfolder) subfolderName else "exports"
            return File(baseDir, folderName).absolutePath
        }

        val treeDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
        val authority = treeUri.authority.orEmpty()
        val basePath = when {
            authority == "com.android.externalstorage.documents" && treeDocId != null -> {
                val volume = treeDocId.substringBefore(':', "")
                val rel = treeDocId.substringAfter(':', "").trimStart('/')
                when {
                    volume.equals("primary", ignoreCase = true) -> {
                        if (rel.isEmpty()) "/storage/emulated/0" else "/storage/emulated/0/$rel"
                    }
                    volume.equals("home", ignoreCase = true) -> {
                        if (rel.isEmpty()) "/storage/emulated/0/Documents" else "/storage/emulated/0/Documents/$rel"
                    }
                    volume.isNotEmpty() -> {
                        if (rel.isEmpty()) "/storage/$volume" else "/storage/$volume/$rel"
                    }
                    else -> "/storage/${treeDocId.replace(':', '/')}"
                }
            }
            authority == "com.android.providers.downloads.documents" -> {
                val name = queryTreeDisplayName(context, treeUri)
                "/storage/emulated/0/Download/$name"
            }
            treeDocId != null -> "/${treeDocId.replace(':', '/')}"
            else -> treeUri.path ?: queryTreeDisplayName(context, treeUri)
        }.trimEnd('/')

        val alreadyEndsWithSubfolder = basePath.endsWith("/$subfolderName", ignoreCase = true) ||
            queryTreeDisplayName(context, treeUri).equals(subfolderName, ignoreCase = true)

        return if (useAppSubfolder && !alreadyEndsWithSubfolder) {
            "$basePath/$subfolderName"
        } else {
            basePath
        }
    }

    /**
     * Finds or creates the dedicated subfolder (e.g. "RVZ Converter") inside the selected SAF tree.
     * Returns the target directory document URI ready for DocumentsContract.createDocument().
     */
    fun ensureAppSubfolderDocumentUri(
        context: Context,
        treeUri: Uri,
        subfolderName: String = ConversionOptions.APP_OUTPUT_SUBFOLDER_NAME,
    ): Uri {
        val resolver = context.contentResolver
        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)

        if (queryTreeDisplayName(context, treeUri).equals(subfolderName, ignoreCase = true)) {
            return rootDocUri
        }

        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )

        runCatching {
            resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                while (cursor.moveToNext()) {
                    val mime = cursor.getString(mimeCol) ?: ""
                    val name = cursor.getString(nameCol) ?: ""
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR &&
                        name.equals(subfolderName, ignoreCase = true)
                    ) {
                        val existingId = cursor.getString(idCol)
                        return DocumentsContract.buildDocumentUriUsingTree(treeUri, existingId)
                    }
                }
            }
        }

        return DocumentsContract.createDocument(
            resolver,
            rootDocUri,
            DocumentsContract.Document.MIME_TYPE_DIR,
            subfolderName,
        ) ?: error("Unterordner '$subfolderName' konnte im gewählten Speicherort nicht erstellt werden.")
    }
}
