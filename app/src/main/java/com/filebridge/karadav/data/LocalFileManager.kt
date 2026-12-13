package com.filebridge.karadav.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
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

data class RecursiveLocalFiles(
    val subDirectories: List<List<String>>,
    val files: List<Pair<List<String>, LocalItem>>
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

    private fun resolveOrCreateSafDir(rootTreeUri: Uri, subPath: List<String>): DocumentFile? {
        var current = DocumentFile.fromTreeUri(context, rootTreeUri) ?: return null
        for (folderName in subPath) {
            val existing = current.findFile(folderName)?.takeIf { it.isDirectory }
            current = existing ?: current.createDirectory(folderName) ?: return null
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

    suspend fun collectLocalDirectoryFiles(
        dirItem: LocalItem,
        safRootUri: Uri?,
        safSubPath: List<String>
    ): RecursiveLocalFiles = withContext(Dispatchers.IO) {
        val subDirs = mutableListOf<List<String>>()
        val files = mutableListOf<Pair<List<String>, LocalItem>>()

        if (safRootUri != null) {
            val rootDoc = resolveSafDir(safRootUri, safSubPath + dirItem.name)
            fun walkSaf(doc: DocumentFile?, relFolders: List<String>) {
                if (doc == null) return
                doc.listFiles().forEach { child ->
                    val name = child.name ?: return@forEach
                    if (child.isDirectory) {
                        val nextRel = relFolders + name
                        subDirs.add(nextRel)
                        walkSaf(child, nextRel)
                    } else {
                        files.add(
                            relFolders to LocalItem(
                                id = child.uri.toString(),
                                name = name,
                                isDirectory = false,
                                size = child.length(),
                                lastModified = child.lastModified(),
                                uri = child.uri
                            )
                        )
                    }
                }
            }
            walkSaf(rootDoc, emptyList())
        } else if (dirItem.file != null) {
            fun walkFile(dir: File, relFolders: List<String>) {
                val children = dir.listFiles() ?: return
                children.forEach { child ->
                    if (child.isDirectory) {
                        val nextRel = relFolders + child.name
                        subDirs.add(nextRel)
                        walkFile(child, nextRel)
                    } else {
                        files.add(
                            relFolders to LocalItem(
                                id = child.absolutePath,
                                name = child.name,
                                isDirectory = false,
                                size = child.length(),
                                lastModified = child.lastModified(),
                                file = child
                            )
                        )
                    }
                }
            }
            walkFile(dirItem.file, emptyList())
        }
        RecursiveLocalFiles(subDirs, files)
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
                dir.findFile(folderName)?.isDirectory == true || dir.createDirectory(folderName) != null
            } else {
                val target = File(currentFileDir, folderName)
                target.exists() || target.mkdirs()
            }
        } catch (_: Exception) {
            false
        }
    }

    suspend fun moveLocalItem(
        item: LocalItem,
        destFolderName: String?,
        moveToParent: Boolean,
        safRootUri: Uri?,
        safSubPath: List<String>,
        currentFileDir: File
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            if (safRootUri != null && item.uri != null) {
                val srcParentDoc = resolveSafDir(safRootUri, safSubPath) ?: return@withContext false
                val destParentDoc = if (moveToParent) {
                    if (safSubPath.isEmpty()) return@withContext false
                    resolveSafDir(safRootUri, safSubPath.dropLast(1))
                } else {
                    if (destFolderName.isNullOrBlank() || destFolderName == item.name) return@withContext false
                    srcParentDoc.findFile(destFolderName)?.takeIf { it.isDirectory }
                } ?: return@withContext false

                if (item.uri == destParentDoc.uri) return@withContext false

                val moved = try {
                    DocumentsContract.moveDocument(
                        context.contentResolver,
                        item.uri,
                        srcParentDoc.uri,
                        destParentDoc.uri
                    ) != null
                } catch (_: Exception) {
                    false
                }
                if (moved) return@withContext true

                val srcDoc = srcParentDoc.findFile(item.name) ?: return@withContext false
                copySafDocumentRecursive(srcDoc, destParentDoc) && srcDoc.delete()
            } else if (item.file != null) {
                val src = item.file
                val destDir = if (moveToParent) {
                    currentFileDir.parentFile
                } else {
                    destFolderName?.let { File(currentFileDir, it) }
                } ?: return@withContext false

                if (!destDir.exists() || !destDir.isDirectory) return@withContext false
                val srcCanon = src.canonicalPath
                val destCanon = destDir.canonicalPath
                if (destCanon == srcCanon || destCanon.startsWith(srcCanon + File.separator)) {
                    return@withContext false
                }
                val destFile = File(destDir, src.name)
                if (destFile.exists()) return@withContext false

                if (src.renameTo(destFile)) {
                    true
                } else {
                    src.copyRecursively(destFile, overwrite = false) && src.deleteRecursively()
                }
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun copySafDocumentRecursive(src: DocumentFile, destParent: DocumentFile): Boolean {
        val name = src.name ?: return false
        return if (src.isDirectory) {
            val destDir = destParent.findFile(name)?.takeIf { it.isDirectory }
                ?: destParent.createDirectory(name)
                ?: return false
            src.listFiles().all { child -> copySafDocumentRecursive(child, destDir) }
        } else {
            val destFile = destParent.createFile("application/octet-stream", name) ?: return false
            val input = context.contentResolver.openInputStream(src.uri) ?: return false
            val output = context.contentResolver.openOutputStream(destFile.uri)
            if (output == null) {
                input.close()
                return false
            }
            input.use { ins ->
                output.use { outs ->
                    ins.copyTo(outs, bufferSize = 256 * 1024)
                }
            }
            true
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
        fallbackDir: File,
        extraSubFolders: List<String> = emptyList()
    ): DownloadTarget {
        val fullSubPath = safSubPath + extraSubFolders
        if (safRootUri != null) {
            val dir = resolveOrCreateSafDir(safRootUri, fullSubPath)
            if (dir != null) {
                dir.findFile(fileName)?.delete()
                val newFile = dir.createFile("application/octet-stream", fileName)
                if (newFile != null) {
                    val os = context.contentResolver.openOutputStream(newFile.uri)
                    val pathSuffix = if (extraSubFolders.isNotEmpty()) "${extraSubFolders.joinToString("/")}/" else ""
                    return DownloadTarget(
                        outputStream = os,
                        displayPath = "Папка телефона/$pathSuffix$fileName",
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
            val relPath = buildString {
                append("${Environment.DIRECTORY_DOWNLOADS}/FileBridge")
                extraSubFolders.forEach { folder ->
                    if (folder.isNotBlank()) {
                        append("/")
                        append(folder)
                    }
                }
            }
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                put(MediaStore.Downloads.RELATIVE_PATH, relPath)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                val os = context.contentResolver.openOutputStream(uri)
                val folderLabel = if (extraSubFolders.isNotEmpty()) "/${extraSubFolders.joinToString("/")}" else ""
                return DownloadTarget(
                    outputStream = os,
                    displayPath = "Загрузки/FileBridge$folderLabel/$fileName",
                    cleanupOnAbort = {
                        try {
                            context.contentResolver.delete(uri, null, null)
                        } catch (_: Exception) {
                        }
                    }
                )
            }
        }

        var targetDir = fallbackDir
        for (folder in extraSubFolders) {
            if (folder.isNotBlank()) {
                targetDir = File(targetDir, folder)
            }
        }
        if (!targetDir.exists()) targetDir.mkdirs()
        val target = File(targetDir, fileName)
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
