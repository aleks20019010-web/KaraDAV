package com.filebridge.karadav.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.Process
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.filebridge.karadav.MainActivity
import com.filebridge.karadav.R
import com.filebridge.karadav.data.ConnectionSettings
import com.filebridge.karadav.data.LocalFileManager
import com.filebridge.karadav.data.RefreshTarget
import com.filebridge.karadav.data.SettingsRepository
import com.filebridge.karadav.data.TransferDirection
import com.filebridge.karadav.data.TransferJobRequest
import com.filebridge.karadav.data.TransferRepository
import com.filebridge.karadav.data.TransferStatus
import com.filebridge.karadav.data.WebDavClient
import com.filebridge.karadav.data.formatBytes
import com.filebridge.karadav.data.formatEta
import com.filebridge.karadav.data.formatSpeed
import com.filebridge.karadav.data.formatSpeedWithMbps
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.CancellationException

class TransferService : Service() {

    companion object {
        const val CHANNEL_PROGRESS = "filebridge_transfer_progress"
        const val CHANNEL_DONE = "filebridge_transfer_done"
        const val NOTIFICATION_ID_PROGRESS = 1001
        const val NOTIFICATION_ID_DONE = 1002

        const val ACTION_START_QUEUE = "com.filebridge.karadav.action.START_QUEUE"
        const val ACTION_CANCEL_ALL = "com.filebridge.karadav.action.CANCEL_ALL"
        const val ACTION_PAUSE_ALL = "com.filebridge.karadav.action.PAUSE_ALL"
        const val ACTION_RESUME_ALL = "com.filebridge.karadav.action.RESUME_ALL"
        const val EXTRA_OPEN_TAB = "open_tab"
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var notificationManager: NotificationManager
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var appIconBitmap: Bitmap? = null

    private var cachedSettingsKey: ConnectionSettings? = null
    private var cachedWebDavClient: WebDavClient? = null

    @Volatile
    private var isWorkerRunning = false
    private var lastNotificationUpdateMs = 0L

    private var batchCompleted = 0
    private var batchFailed = 0
    private var batchCancelled = 0
    private var lastFileNameForSummary = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        appIconBitmap = try {
            BitmapFactory.decodeResource(resources, R.drawable.app_icon)
        } catch (_: Exception) {
            null
        }
        createNotificationChannels()
        startQueueWorker()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL_ALL -> {
                TransferRepository.cancelAllActive()
                TransferRepository.log("Передачи отменены из уведомления")
                return START_NOT_STICKY
            }
            ACTION_PAUSE_ALL -> {
                TransferRepository.pauseAllActive()
                TransferRepository.log("Передачи поставлены на паузу")
                refreshNotificationFromRepository()
                return START_NOT_STICKY
            }
            ACTION_RESUME_ALL -> {
                TransferRepository.resumeAllPaused()
                TransferRepository.log("Передачи возобновлены")
                refreshNotificationFromRepository()
                return START_NOT_STICKY
            }
        }

        // Immediately enter foreground on start to satisfy Android 8+/14 foreground timing contract
        promoteToForeground(buildInitialNotification())
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val progressChannel = NotificationChannel(
                CHANNEL_PROGRESS,
                "Передача файлов",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Прогресс загрузки и выгрузки файлов в фоне"
                setShowBadge(false)
            }

            val doneChannel = NotificationChannel(
                CHANNEL_DONE,
                "Завершение передач",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Уведомления о завершении обмена файлами"
            }

            notificationManager.createNotificationChannel(progressChannel)
            notificationManager.createNotificationChannel(doneChannel)
        }
    }

    private fun promoteToForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID_PROGRESS,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID_PROGRESS, notification)
        }
    }

    private fun acquireWakeLock() {
        try {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FileBridge::TransferWakeLock").apply {
                    setReferenceCounted(false)
                }
            }
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(30 * 60 * 1000L)
            }
            if (wifiLock == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm?.createWifiLock(mode, "FileBridge::TransferWifiLock")?.apply {
                    setReferenceCounted(false)
                }
            }
            if (wifiLock?.isHeld == false) {
                wifiLock?.acquire()
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
            if (wifiLock?.isHeld == true) {
                wifiLock?.release()
            }
        } catch (_: Exception) {
        }
    }

    private fun getOrCreateClient(settings: ConnectionSettings): WebDavClient {
        val key = settings.copy(localFolderUri = null, startFolder = "/")
        val existing = cachedWebDavClient
        if (existing != null && cachedSettingsKey == key) {
            return existing
        }
        val created = WebDavClient(
            serverUrl = settings.serverUrl,
            username = settings.username,
            password = settings.password,
            allowInsecureSsl = settings.allowInsecureSsl
        )
        cachedSettingsKey = key
        cachedWebDavClient = created
        return created
    }

    private fun startQueueWorker() {
        if (isWorkerRunning) return
        isWorkerRunning = true

        serviceScope.launch {
            val semaphore = kotlinx.coroutines.sync.Semaphore(3)
            val activeJobs = mutableListOf<kotlinx.coroutines.Job>()

            while (true) {
                val request = TransferRepository.jobQueue.receive()
                acquireWakeLock()
                
                val job = serviceScope.launch {
                    while (TransferRepository.isPaused(request.taskId) && !TransferRepository.isCancelled(request.taskId)) {
                        kotlinx.coroutines.delay(200L)
                    }
                    semaphore.acquire()
                    try {
                        processSingleRequest(request)
                    } finally {
                        semaphore.release()
                    }
                }
                activeJobs.add(job)
                activeJobs.removeAll { !it.isActive }

                // Drain any additional immediately available requests
                while (true) {
                    val nextRequest = TransferRepository.jobQueue.tryReceive().getOrNull() ?: break
                    val nextJob = serviceScope.launch {
                        while (TransferRepository.isPaused(nextRequest.taskId) && !TransferRepository.isCancelled(nextRequest.taskId)) {
                            kotlinx.coroutines.delay(200L)
                        }
                        semaphore.acquire()
                        try {
                            processSingleRequest(nextRequest)
                        } finally {
                            semaphore.release()
                        }
                    }
                    activeJobs.add(nextJob)
                }

                // If queue is temporarily empty, wait until all active batch jobs finish
                if (TransferRepository.jobQueue.isEmpty) {
                    kotlinx.coroutines.joinAll(*activeJobs.toTypedArray())
                    activeJobs.clear()
                    releaseWakeLock()
                    postCompletionNotificationIfNeeded()
                    ServiceCompat.stopForeground(this@TransferService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    isWorkerRunning = false
                    break
                }
            }
        }
    }

    private suspend fun processSingleRequest(request: TransferJobRequest) {
        if (TransferRepository.isCancelled(request.taskId)) {
            batchCancelled++
            return
        }

        val settings = SettingsRepository(this).load()
        val webDavClient = getOrCreateClient(settings)
        val localManager = LocalFileManager(this)

        val fileName = when (request) {
            is TransferJobRequest.UploadUri -> request.fileName
            is TransferJobRequest.UploadLocalItem -> request.item.name
            is TransferJobRequest.DownloadWebDavItem -> request.item.name
        }
        val direction = when (request) {
            is TransferJobRequest.UploadUri,
            is TransferJobRequest.UploadLocalItem -> TransferDirection.UPLOAD
            is TransferJobRequest.DownloadWebDavItem -> TransferDirection.DOWNLOAD
        }
        lastFileNameForSummary = fileName

        TransferRepository.updateTask(request.taskId) {
            it.copy(status = TransferStatus.IN_PROGRESS, detailMessage = "Подготовка...")
        }
        updateProgressNotification(
            fileName = fileName,
            direction = direction,
            transferred = 0L,
            total = when (request) {
                is TransferJobRequest.UploadUri -> request.contentLength
                is TransferJobRequest.UploadLocalItem -> request.item.size
                is TransferJobRequest.DownloadWebDavItem -> request.item.size
            },
            speedBytesPerSec = 0L,
            etaSeconds = null,
            force = true
        )

        var transferStartTimeMs = 0L
        var lastSampleTimeMs = 0L
        var lastSampleBytes = 0L
        var smoothedSpeed = 0.0
        var pausedSinceMs = 0L
        var totalPausedDurationMs = 0L
        var latestTransferred = 0L
        var latestTotal = when (request) {
            is TransferJobRequest.UploadUri -> request.contentLength
            is TransferJobRequest.UploadLocalItem -> request.item.size
            is TransferJobRequest.DownloadWebDavItem -> request.item.size
        }

        val onPauseChanged: (Boolean) -> Unit = { paused ->
            val now = System.currentTimeMillis()
            if (paused) {
                if (pausedSinceMs == 0L) pausedSinceMs = now
                lastSampleTimeMs = 0L
                smoothedSpeed = 0.0
                updateProgressNotification(
                    fileName = fileName,
                    direction = direction,
                    transferred = latestTransferred,
                    total = latestTotal,
                    speedBytesPerSec = 0L,
                    etaSeconds = null,
                    force = true
                )
            } else {
                if (pausedSinceMs > 0L) {
                    totalPausedDurationMs += (now - pausedSinceMs).coerceAtLeast(0L)
                    pausedSinceMs = 0L
                }
                lastSampleTimeMs = now
                lastSampleBytes = latestTransferred
                updateProgressNotification(
                    fileName = fileName,
                    direction = direction,
                    transferred = latestTransferred,
                    total = latestTotal,
                    speedBytesPerSec = 0L,
                    etaSeconds = null,
                    force = true
                )
            }
        }

        val onProgress: (Long, Long) -> Unit = { transferred, total ->
            latestTransferred = transferred
            if (total > 0L) latestTotal = total
            val now = System.currentTimeMillis()
            if (transferStartTimeMs == 0L && transferred > 0L) {
                transferStartTimeMs = now
                lastSampleTimeMs = now
                lastSampleBytes = transferred
            }

            val dtMs = now - lastSampleTimeMs
            if (lastSampleTimeMs > 0L && dtMs >= 250L) {
                val deltaBytes = (transferred - lastSampleBytes).coerceAtLeast(0L)
                val instantSpeed = (deltaBytes * 1000.0) / dtMs.toDouble()
                smoothedSpeed = if (smoothedSpeed <= 0.0) {
                    instantSpeed
                } else {
                    smoothedSpeed * 0.55 + instantSpeed * 0.45
                }
                lastSampleTimeMs = now
                lastSampleBytes = transferred
            } else if (smoothedSpeed <= 0.0 && transferStartTimeMs > 0L && transferred > 0L) {
                val elapsed = (now - transferStartTimeMs - totalPausedDurationMs).coerceAtLeast(50L)
                smoothedSpeed = (transferred * 1000.0) / elapsed.toDouble()
            }

            val speedLong = smoothedSpeed.toLong().coerceAtLeast(0L)
            val etaSec: Long? = if (total > 0L && speedLong > 0L && transferred < total) {
                ((total - transferred) / speedLong).coerceAtLeast(1L)
            } else if (total > 0L && transferred >= total) {
                0L
            } else {
                null
            }

            TransferRepository.updateTask(request.taskId) { task ->
                if (task.status == TransferStatus.CANCELLED || task.status == TransferStatus.PAUSED) task
                else task.copy(
                    transferredBytes = transferred,
                    totalBytes = if (total > 0L) total else task.totalBytes,
                    speedBytesPerSec = speedLong,
                    etaSeconds = etaSec,
                    status = TransferStatus.IN_PROGRESS,
                    detailMessage = ""
                )
            }

            updateProgressNotification(
                fileName = fileName,
                direction = direction,
                transferred = transferred,
                total = total,
                speedBytesPerSec = speedLong,
                etaSeconds = etaSec,
                force = false
            )
        }

        var savedLocationLabel = ""
        var cleanupDownloadOnAbort: (() -> Unit)? = null
        val prevPriority = try {
            Process.getThreadPriority(Process.myTid())
        } catch (_: Exception) {
            Process.THREAD_PRIORITY_DEFAULT
        }
        val result: Result<Unit> = try {
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_FOREGROUND)
            } catch (_: Exception) {
            }
            when (request) {
                is TransferJobRequest.UploadUri -> {
                    webDavClient.uploadFile(
                        targetDirRelPath = request.targetDirPath,
                        fileName = request.fileName,
                        contentLength = request.contentLength,
                        openInputStream = { contentResolver.openInputStream(request.uri) },
                        onProgress = onProgress,
                        shouldCancel = { TransferRepository.isCancelled(request.taskId) },
                        isPaused = { TransferRepository.isPaused(request.taskId) },
                        onPauseChanged = onPauseChanged,
                        onCancelReady = { cancelAction ->
                            TransferRepository.registerCancelHook(request.taskId, cancelAction)
                        }
                    )
                }

                is TransferJobRequest.UploadLocalItem -> {
                    webDavClient.uploadFile(
                        targetDirRelPath = request.targetDirPath,
                        fileName = request.item.name,
                        contentLength = request.item.size,
                        openInputStream = { localManager.openInputStream(request.item) },
                        onProgress = onProgress,
                        shouldCancel = { TransferRepository.isCancelled(request.taskId) },
                        isPaused = { TransferRepository.isPaused(request.taskId) },
                        onPauseChanged = onPauseChanged,
                        onCancelReady = { cancelAction ->
                            TransferRepository.registerCancelHook(request.taskId, cancelAction)
                        }
                    )
                }

                is TransferJobRequest.DownloadWebDavItem -> {
                    webDavClient.downloadFile(
                        item = request.item,
                        openOutputStream = {
                            val target = localManager.openDownloadOutputStream(
                                fileName = request.item.name,
                                safRootUri = request.safRootUri,
                                safSubPath = request.safSubPath,
                                fallbackDir = request.fallbackDir,
                                extraSubFolders = request.extraSubFolders
                            )
                            savedLocationLabel = target.displayPath
                            cleanupDownloadOnAbort = target.cleanupOnAbort
                            target.outputStream
                        },
                        onProgress = onProgress,
                        shouldCancel = { TransferRepository.isCancelled(request.taskId) },
                        isPaused = { TransferRepository.isPaused(request.taskId) },
                        onPauseChanged = onPauseChanged,
                        onCancelReady = { cancelAction ->
                            TransferRepository.registerCancelHook(request.taskId, cancelAction)
                        }
                    )
                }
            }
        } finally {
            try {
                Process.setThreadPriority(prevPriority)
            } catch (_: Exception) {
            }
        }

        TransferRepository.unregisterCancelHook(request.taskId)

        result.onSuccess {
            batchCompleted++
            val elapsedMs = if (transferStartTimeMs > 0L) {
                (System.currentTimeMillis() - transferStartTimeMs - totalPausedDurationMs).coerceAtLeast(100L)
            } else 100L
            TransferRepository.updateTask(request.taskId) { task ->
                val finalTotal = if (task.totalBytes > 0L) task.totalBytes else task.transferredBytes.coerceAtLeast(1L)
                val avgSpeed = ((finalTotal * 1000L) / elapsedMs).coerceAtLeast(task.speedBytesPerSec)
                task.copy(
                    transferredBytes = finalTotal,
                    totalBytes = finalTotal,
                    speedBytesPerSec = avgSpeed,
                    etaSeconds = 0L,
                    status = TransferStatus.COMPLETED,
                    detailMessage = if (direction == TransferDirection.UPLOAD) {
                        "Загружено на ПК"
                    } else {
                        "Сохранено: $savedLocationLabel"
                    }
                )
            }
            if (direction == TransferDirection.UPLOAD) {
                TransferRepository.log("Выгружен на ПК: $fileName")
                TransferRepository.requestRefresh(RefreshTarget.PC)
            } else {
                TransferRepository.log("Загружен с ПК: $fileName")
                TransferRepository.requestRefresh(RefreshTarget.LOCAL)
            }
        }.onFailure { err ->
            cleanupDownloadOnAbort?.invoke()
            if (err is CancellationException || TransferRepository.isCancelled(request.taskId)) {
                batchCancelled++
                TransferRepository.updateTask(request.taskId) {
                    it.copy(
                        status = TransferStatus.CANCELLED,
                        speedBytesPerSec = 0L,
                        etaSeconds = null,
                        detailMessage = "Отменено пользователем"
                    )
                }
                TransferRepository.log("Отменено: $fileName")
            } else {
                batchFailed++
                val msg = err.message ?: "Ошибка передачи"
                TransferRepository.updateTask(request.taskId) {
                    it.copy(
                        status = TransferStatus.ERROR,
                        speedBytesPerSec = 0L,
                        etaSeconds = null,
                        detailMessage = msg
                    )
                }
                TransferRepository.log("Ошибка ($fileName): $msg")
            }
        }
    }

    private fun openTransfersPendingIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_TAB, "TRANSFERS")
        }
        return PendingIntent.getActivity(
            this,
            101,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun cancelAllPendingIntent(): PendingIntent {
        val intent = Intent(this, TransferService::class.java).apply {
            action = ACTION_CANCEL_ALL
        }
        return PendingIntent.getService(
            this,
            102,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun pauseAllPendingIntent(): PendingIntent {
        val intent = Intent(this, TransferService::class.java).apply {
            action = ACTION_PAUSE_ALL
        }
        return PendingIntent.getService(
            this,
            103,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun resumeAllPendingIntent(): PendingIntent {
        val intent = Intent(this, TransferService::class.java).apply {
            action = ACTION_RESUME_ALL
        }
        return PendingIntent.getService(
            this,
            104,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun refreshNotificationFromRepository() {
        val tasks = TransferRepository.tasks.value
        val activeTask = tasks.firstOrNull { it.status == TransferStatus.IN_PROGRESS }
            ?: tasks.firstOrNull { it.status == TransferStatus.PAUSED }
            ?: tasks.firstOrNull { it.status == TransferStatus.QUEUED }
            ?: return
        updateProgressNotification(
            fileName = activeTask.fileName,
            direction = activeTask.direction,
            transferred = activeTask.transferredBytes,
            total = activeTask.totalBytes,
            speedBytesPerSec = activeTask.speedBytesPerSec,
            etaSeconds = activeTask.etaSeconds,
            force = true
        )
    }

    private fun buildInitialNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setLargeIcon(appIconBitmap)
            .setContentTitle("FileBridge — передача файлов")
            .setContentText("Подготовка очереди...")
            .setProgress(100, 0, true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openTransfersPendingIntent())
            .addAction(android.R.drawable.ic_media_pause, "Пауза", pauseAllPendingIntent())
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Отменить", cancelAllPendingIntent())
            .build()
    }

    private fun updateProgressNotification(
        fileName: String,
        direction: TransferDirection,
        transferred: Long,
        total: Long,
        speedBytesPerSec: Long,
        etaSeconds: Long?,
        force: Boolean
    ) {
        val now = System.currentTimeMillis()
        if (!force && now - lastNotificationUpdateMs < 550L) return
        lastNotificationUpdateMs = now

        val allTasks = TransferRepository.tasks.value
        val pendingTasks = allTasks.filter {
            it.status == TransferStatus.IN_PROGRESS ||
                it.status == TransferStatus.QUEUED ||
                it.status == TransferStatus.PAUSED
        }
        val activeOrQueued = pendingTasks.size
        val allPaused = pendingTasks.isNotEmpty() && pendingTasks.all { it.status == TransferStatus.PAUSED }

        val percent = if (total > 0L) ((transferred * 100L) / total).toInt().coerceIn(0, 100) else 0
        val directionVerb = if (allPaused) {
            "На паузе"
        } else if (direction == TransferDirection.UPLOAD) {
            "Выгрузка"
        } else {
            "Загрузка"
        }
        val queueSuffix = if (activeOrQueued > 1) " (ещё в очереди: ${activeOrQueued - 1})" else ""
        val title = if (total > 0L) {
            "$directionVerb: $fileName ($percent%)"
        } else {
            "$directionVerb: $fileName"
        }

        val etaText = if (allPaused) "пауза" else formatEta(etaSeconds)
        val speedShort = when {
            allPaused -> "На паузе"
            speedBytesPerSec > 0L -> formatSpeed(speedBytesPerSec)
            else -> "подсчёт..."
        }
        val speedFull = if (allPaused) "На паузе" else formatSpeedWithMbps(speedBytesPerSec)
        val sizeText = if (total > 0L) {
            "${formatBytes(transferred)} / ${formatBytes(total)}"
        } else {
            formatBytes(transferred)
        }
        val bodyLine = "$speedShort • $sizeText • $etaText"
        val bigText = buildString {
            append(if (allPaused) "Статус: На паузе\n" else "Скорость: $speedFull\n")
            append("Объём: $sizeText\n")
            append("Осталось: $etaText")
            if (queueSuffix.isNotEmpty()) append("\n${queueSuffix.replace(" (", "").replace(")", "")}")
        }

        val smallIcon = if (allPaused) {
            android.R.drawable.ic_media_pause
        } else if (direction == TransferDirection.UPLOAD) {
            android.R.drawable.stat_sys_upload
        } else {
            android.R.drawable.stat_sys_download
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(smallIcon)
            .setLargeIcon(appIconBitmap)
            .setContentTitle(title)
            .setContentText(bodyLine)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setProgress(100, percent, total <= 0L)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openTransfersPendingIntent())

        if (allPaused) {
            builder.addAction(android.R.drawable.ic_media_play, "Продолжить", resumeAllPendingIntent())
        } else {
            builder.addAction(android.R.drawable.ic_media_pause, "Пауза", pauseAllPendingIntent())
        }
        builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Отменить", cancelAllPendingIntent())

        notificationManager.notify(NOTIFICATION_ID_PROGRESS, builder.build())
    }

    private fun postCompletionNotificationIfNeeded() {
        val totalProcessed = batchCompleted + batchFailed + batchCancelled
        if (totalProcessed == 0) return

        val (title, text) = when {
            batchFailed == 0 && batchCancelled == 0 && batchCompleted == 1 -> {
                "Передача завершена" to "Файл «$lastFileNameForSummary» успешно передан"
            }
            batchFailed == 0 && batchCancelled == 0 -> {
                "Передачи завершены" to "Успешно передано файлов: $batchCompleted"
            }
            batchCompleted == 0 && batchFailed == 0 && batchCancelled > 0 -> {
                "Передача отменена" to "Отменено задач: $batchCancelled"
            }
            else -> {
                "Обмен файлами завершён" to "Готово: $batchCompleted, ошибок: $batchFailed, отменено: $batchCancelled"
            }
        }

        val doneIcon = if (batchFailed > 0) {
            android.R.drawable.stat_notify_error
        } else {
            android.R.drawable.stat_sys_download_done
        }

        val notification = NotificationCompat.Builder(this, CHANNEL_DONE)
            .setSmallIcon(doneIcon)
            .setLargeIcon(appIconBitmap)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(openTransfersPendingIntent())
            .build()

        notificationManager.notify(NOTIFICATION_ID_DONE, notification)
    }
}
