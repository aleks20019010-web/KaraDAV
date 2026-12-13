package com.filebridge.karadav.data

import android.net.Uri
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

enum class TransferStatus {
    QUEUED,
    IN_PROGRESS,
    PAUSED,
    COMPLETED,
    ERROR,
    CANCELLED
}

enum class TransferDirection {
    UPLOAD,
    DOWNLOAD
}

enum class RefreshTarget {
    PC,
    LOCAL
}

data class TransferTask(
    val id: String,
    val fileName: String,
    val direction: TransferDirection,
    val directionLabel: String,
    val totalBytes: Long,
    val transferredBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long? = null,
    val status: TransferStatus = TransferStatus.QUEUED,
    val detailMessage: String = ""
)

sealed class TransferJobRequest {
    abstract val taskId: String

    data class UploadUri(
        override val taskId: String,
        val uri: Uri,
        val fileName: String,
        val contentLength: Long,
        val targetDirPath: String
    ) : TransferJobRequest()

    data class UploadLocalItem(
        override val taskId: String,
        val item: LocalItem,
        val targetDirPath: String
    ) : TransferJobRequest()

    data class DownloadWebDavItem(
        override val taskId: String,
        val item: WebDavItem,
        val safRootUri: Uri?,
        val safSubPath: List<String>,
        val fallbackDir: File,
        val extraSubFolders: List<String> = emptyList()
    ) : TransferJobRequest()
}

object TransferRepository {
    private val _tasks = MutableStateFlow<List<TransferTask>>(emptyList())
    val tasks = _tasks.asStateFlow()

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs = _logs.asStateFlow()

    private val _refreshEvents = MutableSharedFlow<RefreshTarget>(extraBufferCapacity = 16)
    val refreshEvents = _refreshEvents.asSharedFlow()

    val jobQueue = Channel<TransferJobRequest>(Channel.UNLIMITED)

    private val cancelledIds = ConcurrentHashMap<String, Boolean>()
    private val pausedIds = ConcurrentHashMap<String, Boolean>()
    private val cancelHooks = ConcurrentHashMap<String, () -> Unit>()

    fun enqueue(request: TransferJobRequest, task: TransferTask) {
        cancelledIds.remove(task.id)
        pausedIds.remove(task.id)
        _tasks.update { listOf(task) + it }
        jobQueue.trySend(request)
    }

    fun updateTask(taskId: String, transform: (TransferTask) -> TransferTask) {
        _tasks.update { list ->
            list.map { if (it.id == taskId) transform(it) else it }
        }
    }

    fun registerCancelHook(taskId: String, hook: () -> Unit) {
        cancelHooks[taskId] = hook
        if (isCancelled(taskId)) {
            try {
                hook()
            } catch (_: Exception) {
            }
        }
    }

    fun unregisterCancelHook(taskId: String) {
        cancelHooks.remove(taskId)
    }

    fun isCancelled(taskId: String): Boolean = cancelledIds[taskId] == true

    fun isPaused(taskId: String): Boolean = pausedIds[taskId] == true

    fun pauseTask(taskId: String) {
        if (isCancelled(taskId)) return
        pausedIds[taskId] = true
        updateTask(taskId) { task ->
            if (task.status == TransferStatus.QUEUED || task.status == TransferStatus.IN_PROGRESS) {
                task.copy(
                    status = TransferStatus.PAUSED,
                    speedBytesPerSec = 0L,
                    etaSeconds = null,
                    detailMessage = "На паузе"
                )
            } else {
                task
            }
        }
    }

    fun resumeTask(taskId: String) {
        if (isCancelled(taskId)) return
        pausedIds.remove(taskId)
        updateTask(taskId) { task ->
            if (task.status == TransferStatus.PAUSED) {
                val restoredStatus = if (task.transferredBytes > 0L) TransferStatus.IN_PROGRESS else TransferStatus.QUEUED
                task.copy(
                    status = restoredStatus,
                    detailMessage = if (restoredStatus == TransferStatus.QUEUED) "В очереди" else "Возобновление..."
                )
            } else {
                task
            }
        }
    }

    fun pauseAllActive() {
        val activeIds = _tasks.value
            .filter { it.status == TransferStatus.QUEUED || it.status == TransferStatus.IN_PROGRESS }
            .map { it.id }
        activeIds.forEach { pauseTask(it) }
    }

    fun resumeAllPaused() {
        val paused = _tasks.value
            .filter { it.status == TransferStatus.PAUSED }
            .map { it.id }
        paused.forEach { resumeTask(it) }
    }

    fun cancelTask(taskId: String) {
        pausedIds.remove(taskId)
        cancelledIds[taskId] = true
        try {
            cancelHooks[taskId]?.invoke()
        } catch (_: Exception) {
        }
        updateTask(taskId) { task ->
            if (task.status == TransferStatus.QUEUED ||
                task.status == TransferStatus.IN_PROGRESS ||
                task.status == TransferStatus.PAUSED
            ) {
                task.copy(
                    status = TransferStatus.CANCELLED,
                    speedBytesPerSec = 0L,
                    etaSeconds = null,
                    detailMessage = "Отменено пользователем"
                )
            } else {
                task
            }
        }
    }

    fun cancelAllActive() {
        val activeIds = _tasks.value
            .filter {
                it.status == TransferStatus.QUEUED ||
                    it.status == TransferStatus.IN_PROGRESS ||
                    it.status == TransferStatus.PAUSED
            }
            .map { it.id }
        activeIds.forEach { cancelTask(it) }
    }

    fun clearFinished() {
        _tasks.update { list ->
            list.filter {
                it.status == TransferStatus.QUEUED ||
                    it.status == TransferStatus.IN_PROGRESS ||
                    it.status == TransferStatus.PAUSED
            }
        }
    }

    fun log(msg: String) {
        _logs.update { (listOf(msg) + it).take(30) }
    }

    fun requestRefresh(target: RefreshTarget) {
        _refreshEvents.tryEmit(target)
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 Б"
    val units = arrayOf("Б", "КБ", "МБ", "ГБ", "ТБ")
    var value = bytes.toDouble()
    var unitIdx = 0
    while (value >= 1024.0 && unitIdx < units.lastIndex) {
        value /= 1024.0
        unitIdx++
    }
    return String.format(Locale.getDefault(), "%.1f %s", value, units[unitIdx])
}

fun formatSpeed(bytesPerSec: Long): String {
    if (bytesPerSec <= 0L) return "0 Б/с"
    return "${formatBytes(bytesPerSec)}/с"
}

fun formatSpeedWithMbps(bytesPerSec: Long): String {
    if (bytesPerSec <= 0L) return "подсчёт..."
    val mbps = (bytesPerSec * 8.0) / 1_000_000.0
    val mbpsText = if (mbps >= 10.0) {
        String.format(Locale.getDefault(), "%.0f Мбит/с", mbps)
    } else {
        String.format(Locale.getDefault(), "%.1f Мбит/с", mbps)
    }
    return "${formatBytes(bytesPerSec)}/с ($mbpsText)"
}

fun formatEta(etaSeconds: Long?): String {
    if (etaSeconds == null || etaSeconds < 0L) return "расчёт..."
    if (etaSeconds < 60L) return "~$etaSeconds сек"
    val hours = etaSeconds / 3600L
    val mins = (etaSeconds % 3600L) / 60L
    val secs = etaSeconds % 60L
    return when {
        hours > 0L -> "~$hours ч ${String.format(Locale.getDefault(), "%02d", mins)} мин"
        else -> "~$mins мин ${String.format(Locale.getDefault(), "%02d", secs)} сек"
    }
}
