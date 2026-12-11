package com.filebridge.karadav.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream

data class LocalItem(
    val id: String,
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val lastModified: Long,
    val uri: Uri? = null,
    val file: File? = null
)

data class StorageStats(
    val freeBytes: Long,
    val totalBytes: Long
)

class LocalFileManager(private val context: Context) {

    fun getStorageStats(): StorageStats {
        return try {
            val stat = StatFs(Environment.getDataDirectory().path)
            val blockSize = stat.blockSizeLong
            val total = stat.blockCountLong * blockSize
            val avail = stat.availableBlocksLong * blockSize
            StorageStats(avail, total)
        } catch (_: Exception) {
            StorageStats(0L, 0L)
        }
    }

    fun getDefaultSandboxDir(): File {
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "FileBridge")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun resolveSafDir(rootTreeUri: Uri, subPath: List<String>): DocumentFile? {
        var current = DocumentFile.fromTreeUri(context, rootTreeUri) ?: return null
        for (folderName in subPath) {
            current = current.findFile(folderName)?.takeIf { it.isDirectory } ?: return null
        }
        return current
    }

    suspend fun listSafDirectory(rootTreeUri: Uri, subPath: List<String>): List<LocalItem> = withContext(Dispatchers.IO) {
        val dir = resolveSafDir(rootTreeUri, subPath) ?: return@withContext emptyList()
        dir.listFiles().mapNotNull { doc ->
            val name = doc.name ?: return@mapNotNull null
            LocalItem(
                id = doc.uri.toString(),
                name = name,
                isDirectory = doc.isDirectory,
                size = if (doc.isDirectory) 0L else doc.length(),
                lastModified = doc.lastModified(),
                uri = doc.uri
            )
        }.sortedWith(compareBy<LocalItem> { !it.isDirectory }.thenBy { it.name.lowercase() })
    }

    suspend fun listFileDirectory(dir: File): List<LocalItem> = withContext(Dispatchers.IO) {
        if (!dir.exists()) dir.mkdirs()
        val files = dir.listFiles() ?: return@withContext emptyList()
        files.map { f ->
            LocalItem(
                id = f.absolutePath,
                name = f.name,
                isDirectory = f.isDirectory,
                size = if (f.isDirectory) 0L else f.length(),
                lastModified = f.lastModified(),
                file = f
            )
        }.sortedWith(compareBy<LocalItem> { !it.isDirectory }.thenBy { it.name.lowercase() })
    }

    suspend fun createLocalFolder(
        safRootUri: Uri?,
        safSubPath: List<String>,
        currentFileDir: File,
        folderName: String
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            if (safRootUri != null) {
                val dir = resolveSafDir(safRootUri, safSubPath) ?: return@withContext false
                dir.createDirectory(folderName) != null
            } else {
                val target = File(currentFileDir, folderName)
                target.mkdirs()
            }
        } catch (_: Exception) {
            false
        }
    }

    suspend fun deleteLocalItem(item: LocalItem): Boolean = withContext(Dispatchers.IO) {
        try {
            if (item.uri != null) {
                val doc = DocumentFile.fromSingleUri(context, item.uri) ?: return@withContext false
                doc.delete()
            } else {
                item.file?.deleteRecursively() ?: false
            }
        } catch (_: Exception) {
            false
        }
    }

    fun getUriFileInfo(uri: Uri): Pair<String, Long> {
        var name = "file_${System.currentTimeMillis()}"
        var size = -1L
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) name = cursor.getString(nameIdx) ?: name
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
            }
        }
        if (size <= 0L) {
            try {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    if (afd.length > 0L) size = afd.length
                }
            } catch (_: Exception) {
            }
        }
        return name to size
    }

    fun openInputStream(item: LocalItem): InputStream? {
        return when {
            item.uri != null -> context.contentResolver.openInputStream(item.uri)
            item.file != null -> FileInputStream(item.file)
            else -> null
        }
    }

    data class DownloadTarget(
        val outputStream: OutputStream?,
        val displayPath: String,
        val cleanupOnAbort: () -> Unit
    )

    fun openDownloadOutputStream(
        fileName: String,
        safRootUri: Uri?,
        safSubPath: List<String>,
        fallbackDir: File
    ): DownloadTarget {
        if (safRootUri != null) {
            val dir = resolveSafDir(safRootUri, safSubPath)
            if (dir != null) {
                dir.findFile(fileName)?.delete()
                val newFile = dir.createFile("application/octet-stream", fileName)
                if (newFile != null) {
                    val os = context.contentResolver.openOutputStream(newFile.uri)
                    return DownloadTarget(
                        outputStream = os,
                        displayPath = "Папка телефона/$fileName",
                        cleanupOnAbort = {
                            try {
                                newFile.delete()
                            } catch (_: Exception) {
                            }
                        }
                    )
                }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/FileBridge")
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                val os = context.contentResolver.openOutputStream(uri)
                return DownloadTarget(
                    outputStream = os,
                    displayPath = "Загрузки/FileBridge/$fileName",
                    cleanupOnAbort = {
                        try {
                            context.contentResolver.delete(uri, null, null)
                        } catch (_: Exception) {
                        }
                    }
                )
            }
        }

        val target = File(fallbackDir, fileName)
        return DownloadTarget(
            outputStream = FileOutputStream(target),
            displayPath = target.absolutePath,
            cleanupOnAbort = {
                try {
                    if (target.exists()) target.delete()
                } catch (_: Exception) {
                }
            }
        )
    }
}
