package com.filebridge.karadav

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.filebridge.karadav.data.*
import com.filebridge.karadav.service.TransferService
import com.filebridge.karadav.ui.threed.*
import kotlinx.coroutines.launch

private val AccentCyan = Color(0xFF00E5FF)
private val AccentEmerald = Color(0xFF00E676)
private val AccentAmber = Color(0xFFFFCA28)
private val AccentRed = Color(0xFFFF5252)
private val GlassSurface = Color(0xFF070D1A).copy(alpha = 0.56f)
private val GlassCard = Color(0xFF0E172A).copy(alpha = 0.64f)
private val GlassBorder = Color.White.copy(alpha = 0.22f)
private val TextPrimary = Color.White
private val TextSecondary = Color(0xFFB8C7DC)

private val DarkColorScheme = darkColorScheme(
    primary = AccentCyan,
    onPrimary = Color(0xFF03131A),
    secondary = AccentEmerald,
    background = Color(0xFF05070E),
    surface = Color(0xFF0E1525),
    onBackground = TextPrimary,
    onSurface = TextPrimary,
    surfaceVariant = Color(0xFF182235),
    onSurfaceVariant = TextSecondary,
    error = AccentRed
)

enum class AppTab(val title: String) {
    HOME("Главная"),
    PHONE("Телефон"),
    DUAL("Панели"),
    PC("ПК"),
    TRANSFERS("Передачи")
}

class MainActivity : ComponentActivity() {
    private var requestedTabState = mutableStateOf<AppTab?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        handleOpenTabIntent(intent)
        addOnNewIntentListener { newIntent ->
            handleOpenTabIntent(newIntent)
        }

        setContent {
            MaterialTheme(colorScheme = DarkColorScheme) {
                FileBridgeApp(
                    requestedTab = requestedTabState.value,
                    onRequestedTabConsumed = { requestedTabState.value = null }
                )
            }
        }
    }

    private fun handleOpenTabIntent(intent: Intent?) {
        if (intent?.getStringExtra(TransferService.EXTRA_OPEN_TAB) == "TRANSFERS") {
            requestedTabState.value = AppTab.TRANSFERS
        }
    }
}

@Composable
fun FileBridgeApp(
    requestedTab: AppTab? = null,
    onRequestedTabConsumed: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settingsRepo = remember { SettingsRepository(context) }
    val localManager = remember { LocalFileManager(context) }

    var savedSettings by remember { mutableStateOf(settingsRepo.load()) }

    var serverUrl by remember { mutableStateOf(savedSettings.serverUrl) }
    var startFolder by remember { mutableStateOf(savedSettings.startFolder) }
    var username by remember { mutableStateOf(savedSettings.username) }
    var password by remember { mutableStateOf(savedSettings.password) }
    var allowInsecureSsl by remember { mutableStateOf(savedSettings.allowInsecureSsl) }

    var isConnected by remember { mutableStateOf(false) }
    var isConnecting by remember { mutableStateOf(false) }
    var connectionMessage by remember { mutableStateOf("Не подключено") }

    var activeTab by remember { mutableStateOf(AppTab.HOME) }

    var pcCurrentPath by remember { mutableStateOf(savedSettings.startFolder.ifBlank { "/" }) }
    var pcItems by remember { mutableStateOf<List<WebDavItem>>(emptyList()) }
    var isLoadingPc by remember { mutableStateOf(false) }
    var pcError by remember { mutableStateOf<String?>(null) }

    var safRootUri by remember { mutableStateOf(savedSettings.localFolderUri?.let { Uri.parse(it) }) }
    var safSubPath by remember { mutableStateOf<List<String>>(emptyList()) }
    val defaultSandboxDir = remember { localManager.getDefaultSandboxDir() }
    var localFileDir by remember { mutableStateOf(defaultSandboxDir) }
    var localItems by remember { mutableStateOf<List<LocalItem>>(emptyList()) }
    var isLoadingLocal by remember { mutableStateOf(false) }

    val transfers by TransferRepository.tasks.collectAsState()
    val operationLogs by TransferRepository.logs.collectAsState()

    var showNewPcFolderDialog by remember { mutableStateOf(false) }
    var showNewLocalFolderDialog by remember { mutableStateOf(false) }
    var itemToDeletePc by remember { mutableStateOf<WebDavItem?>(null) }
    var itemToRenamePc by remember { mutableStateOf<WebDavItem?>(null) }
    var itemToDeleteLocal by remember { mutableStateOf<LocalItem?>(null) }

    var isPcSelectionMode by remember { mutableStateOf(false) }
    var selectedPcPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var itemsToBatchDeletePc by remember { mutableStateOf<List<WebDavItem>>(emptyList()) }

    var isLocalSelectionMode by remember { mutableStateOf(false) }
    var selectedLocalIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var itemsToBatchDeleteLocal by remember { mutableStateOf<List<LocalItem>>(emptyList()) }

    var isBatchDeleting by remember { mutableStateOf(false) }

    val webDavClient = remember(serverUrl, username, password, allowInsecureSsl) {
        WebDavClient(serverUrl, username, password, allowInsecureSsl)
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { }

    LaunchedEffect(requestedTab) {
        if (requestedTab != null) {
            activeTab = requestedTab
            onRequestedTabConsumed()
        }
    }

    fun logEvent(msg: String) {
        TransferRepository.log(msg)
    }

    fun startBackgroundTransferService() {
        val currentSettings = ConnectionSettings(
            serverUrl = serverUrl.trim(),
            startFolder = startFolder.trim().ifEmpty { "/" },
            username = username,
            password = password,
            allowInsecureSsl = allowInsecureSsl,
            localFolderUri = safRootUri?.toString()
        )
        savedSettings = currentSettings
        settingsRepo.save(currentSettings)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        val serviceIntent = Intent(context, TransferService::class.java).apply {
            action = TransferService.ACTION_START_QUEUE
        }
        ContextCompat.startForegroundService(context, serviceIntent)
    }

    fun refreshLocalFiles() {
        selectedLocalIds = emptySet()
        isLocalSelectionMode = false
        scope.launch {
            isLoadingLocal = true
            localItems = try {
                val uri = safRootUri
                if (uri != null) {
                    localManager.listSafDirectory(uri, safSubPath)
                } else {
                    localManager.listFileDirectory(localFileDir)
                }
            } catch (_: Exception) {
                emptyList()
            }
            isLoadingLocal = false
        }
    }

    fun loadPcDirectory(path: String) {
        selectedPcPaths = emptySet()
        isPcSelectionMode = false
        scope.launch {
            isLoadingPc = true
            pcError = null
            val result = webDavClient.listDirectory(path)
            result.onSuccess { list ->
                pcItems = list
                pcCurrentPath = if (path.startsWith("/")) path else "/$path"
                isConnected = true
                connectionMessage = "Подключено к KaraDAV"
            }.onFailure { err ->
                pcError = err.message ?: "Не удалось загрузить каталог"
                isConnected = false
                connectionMessage = pcError ?: "Ошибка подключения"
            }
            isLoadingPc = false
        }
    }

    fun connectAndSave() {
        val updated = ConnectionSettings(
            serverUrl = serverUrl.trim(),
            startFolder = startFolder.trim().ifEmpty { "/" },
            username = username,
            password = password,
            allowInsecureSsl = allowInsecureSsl,
            localFolderUri = safRootUri?.toString()
        )
        savedSettings = updated
        settingsRepo.save(updated)

        scope.launch {
            isConnecting = true
            connectionMessage = "Подключение..."
            val res = webDavClient.testConnection(updated.startFolder)
            isConnected = res.success
            connectionMessage = res.message
            if (res.success) {
                logEvent("Подключено к ${updated.serverUrl}")
                loadPcDirectory(updated.startFolder)
                Toast.makeText(context, "Подключено к KaraDAV", Toast.LENGTH_SHORT).show()
            } else {
                logEvent("Ошибка подключения: ${res.message}")
                Toast.makeText(context, res.message, Toast.LENGTH_LONG).show()
            }
            isConnecting = false
        }
    }

    fun enqueueUriUploadToPc(uri: Uri, targetDirPath: String, startServiceNow: Boolean = true) {
        val (name, size) = localManager.getUriFileInfo(uri)
        val taskId = "up_${System.currentTimeMillis()}_${name.hashCode()}_${(0..999).random()}"
        val task = TransferTask(
            id = taskId,
            fileName = name,
            direction = TransferDirection.UPLOAD,
            directionLabel = "Выгрузка на ПК ($targetDirPath)",
            totalBytes = size,
            status = TransferStatus.QUEUED,
            detailMessage = "В очереди"
        )
        TransferRepository.enqueue(
            TransferJobRequest.UploadUri(
                taskId = taskId,
                uri = uri,
                fileName = name,
                contentLength = size,
                targetDirPath = targetDirPath
            ),
            task
        )
        if (startServiceNow) {
            startBackgroundTransferService()
            Toast.makeText(context, "Выгрузка в фоне: $name", Toast.LENGTH_SHORT).show()
        }
    }

    fun uploadLocalItemToPc(item: LocalItem, targetDirPath: String, startServiceNow: Boolean = true) {
        if (item.isDirectory) {
            Toast.makeText(context, "Откройте папку и выберите файлы для отправки", Toast.LENGTH_SHORT).show()
            return
        }
        val taskId = "up_${System.currentTimeMillis()}_${item.name.hashCode()}_${(0..999).random()}"
        val task = TransferTask(
            id = taskId,
            fileName = item.name,
            direction = TransferDirection.UPLOAD,
            directionLabel = "Выгрузка на ПК ($targetDirPath)",
            totalBytes = item.size,
            status = TransferStatus.QUEUED,
            detailMessage = "В очереди"
        )
        TransferRepository.enqueue(
            TransferJobRequest.UploadLocalItem(
                taskId = taskId,
                item = item,
                targetDirPath = targetDirPath
            ),
            task
        )
        if (startServiceNow) {
            startBackgroundTransferService()
            Toast.makeText(context, "Выгрузка в фоне: ${item.name}", Toast.LENGTH_SHORT).show()
        }
    }

    fun downloadPcItemToPhone(
        item: WebDavItem,
        extraSubFolders: List<String> = emptyList(),
        startServiceNow: Boolean = true
    ) {
        if (item.isCollection) return
        val taskId = "dl_${System.currentTimeMillis()}_${item.name.hashCode()}_${(0..999).random()}"
        val folderSuffix = if (extraSubFolders.isNotEmpty()) " (${extraSubFolders.joinToString("/")})" else ""
        val task = TransferTask(
            id = taskId,
            fileName = item.name,
            direction = TransferDirection.DOWNLOAD,
            directionLabel = "Загрузка с ПК$folderSuffix",
            totalBytes = item.size,
            status = TransferStatus.QUEUED,
            detailMessage = "В очереди"
        )
        TransferRepository.enqueue(
            TransferJobRequest.DownloadWebDavItem(
                taskId = taskId,
                item = item,
                safRootUri = safRootUri,
                safSubPath = safSubPath,
                fallbackDir = localFileDir,
                extraSubFolders = extraSubFolders
            ),
            task
        )
        if (startServiceNow) {
            startBackgroundTransferService()
            Toast.makeText(context, "Загрузка в фоне: ${item.name}", Toast.LENGTH_SHORT).show()
        }
    }

    fun uploadLocalDirectoryToPc(dirItem: LocalItem, targetPcDirPath: String) {
        if (!isConnected) {
            Toast.makeText(context, "Сначала подключитесь к серверу KaraDAV", Toast.LENGTH_SHORT).show()
            return
        }
        scope.launch {
            val cleanBaseTarget = targetPcDirPath.trimEnd('/').ifEmpty { "/" }
            val rootFolderOnPc = if (cleanBaseTarget == "/") "/${dirItem.name}" else "$cleanBaseTarget/${dirItem.name}"
            val mkRoot = webDavClient.makeDirectory(cleanBaseTarget, dirItem.name)
            if (mkRoot.isFailure) {
                // Continue if folder already exists (e.g. 405 Method Not Allowed from KaraDAV)
                val check = webDavClient.listDirectory(rootFolderOnPc)
                if (check.isFailure) {
                    Toast.makeText(context, mkRoot.exceptionOrNull()?.message ?: "Не удалось создать папку на ПК", Toast.LENGTH_LONG).show()
                    return@launch
                }
            }

            val collected = localManager.collectLocalDirectoryFiles(dirItem, safRootUri, safSubPath)
            collected.subDirectories.sortedBy { it.size }.forEach { relFolders ->
                val parentRel = if (relFolders.size <= 1) {
                    rootFolderOnPc
                } else {
                    "$rootFolderOnPc/${relFolders.dropLast(1).joinToString("/")}"
                }
                webDavClient.makeDirectory(parentRel, relFolders.last())
            }

            if (collected.files.isEmpty()) {
                logEvent("Скопирована пустая папка на ПК: ${dirItem.name}")
                loadPcDirectory(pcCurrentPath)
                Toast.makeText(context, "Папка «${dirItem.name}» создана на ПК", Toast.LENGTH_SHORT).show()
            } else {
                collected.files.forEach { (relFolders, fileItem) ->
                    val destDir = if (relFolders.isEmpty()) {
                        rootFolderOnPc
                    } else {
                        "$rootFolderOnPc/${relFolders.joinToString("/")}"
                    }
                    uploadLocalItemToPc(fileItem, destDir, startServiceNow = false)
                }
                startBackgroundTransferService()
                logEvent("Папка «${dirItem.name}» → ПК (${collected.files.size} файл.)")
                Toast.makeText(context, "Папка «${dirItem.name}»: в очереди ${collected.files.size} файл.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    suspend fun collectRemoteDirectoryRecursive(
        dirItem: WebDavItem
    ): Pair<List<List<String>>, List<Pair<List<String>, WebDavItem>>> {
        val subDirs = mutableListOf<List<String>>()
        val files = mutableListOf<Pair<List<String>, WebDavItem>>()

        suspend fun walk(relPath: String, relFolders: List<String>) {
            val res = webDavClient.listDirectory(relPath)
            val children = res.getOrNull() ?: return
            for (child in children) {
                if (child.isCollection) {
                    val nextFolders = relFolders + child.name
                    subDirs.add(nextFolders)
                    walk(child.relativePath, nextFolders)
                } else {
                    files.add(relFolders to child)
                }
            }
        }
        walk(dirItem.relativePath, emptyList())
        return subDirs to files
    }

    fun downloadPcDirectoryToPhone(dirItem: WebDavItem, baseTargetSubFolders: List<String> = emptyList()) {
        scope.launch {
            val (subDirs, files) = collectRemoteDirectoryRecursive(dirItem)
            val rootSub = baseTargetSubFolders + dirItem.name
            if (files.isEmpty()) {
                var parent = localFileDir
                rootSub.forEachIndexed { idx, seg ->
                    localManager.createLocalFolder(safRootUri, safSubPath + rootSub.take(idx), parent, seg)
                    parent = java.io.File(parent, seg)
                }
                subDirs.forEach { rel ->
                    var subParent = parent
                    rel.forEachIndexed { idx, seg ->
                        val fullPrefix = rootSub + rel.take(idx)
                        localManager.createLocalFolder(safRootUri, safSubPath + fullPrefix, subParent, seg)
                        subParent = java.io.File(subParent, seg)
                    }
                }
                refreshLocalFiles()
                Toast.makeText(context, "Папка «${dirItem.name}» создана на телефоне", Toast.LENGTH_SHORT).show()
            } else {
                files.forEach { (relFolders, remoteFile) ->
                    downloadPcItemToPhone(
                        item = remoteFile,
                        extraSubFolders = rootSub + relFolders,
                        startServiceNow = false
                    )
                }
                startBackgroundTransferService()
                logEvent("Папка «${dirItem.name}» ← ПК (${files.size} файл.)")
                Toast.makeText(context, "Папка «${dirItem.name}»: в очереди ${files.size} файл.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val pickFilesForUploadLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            if (!isConnected) {
                Toast.makeText(context, "Сначала подключитесь к серверу KaraDAV", Toast.LENGTH_SHORT).show()
            } else {
                uris.forEach { uri -> enqueueUriUploadToPc(uri, pcCurrentPath, startServiceNow = false) }
                startBackgroundTransferService()
                val msg = if (uris.size == 1) "Выгрузка запущена в фоне" else "Добавлено в очередь на ПК: ${uris.size}"
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    val pickLocalFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Exception) {
            }
            safRootUri = uri
            safSubPath = emptyList()
            val updated = savedSettings.copy(localFolderUri = uri.toString())
            savedSettings = updated
            settingsRepo.save(updated)
            refreshLocalFiles()
        }
    }

    LaunchedEffect(Unit) {
        TransferRepository.refreshEvents.collect { target ->
            when (target) {
                RefreshTarget.PC -> loadPcDirectory(pcCurrentPath)
                RefreshTarget.LOCAL -> refreshLocalFiles()
            }
        }
    }

    LaunchedEffect(Unit) {
        refreshLocalFiles()
        if (serverUrl.isNotBlank()) {
            val res = webDavClient.testConnection(startFolder)
            isConnected = res.success
            connectionMessage = res.message
            if (res.success) {
                loadPcDirectory(startFolder)
            }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    var glViewRef by remember { mutableStateOf<FileBridge3DView?>(null) }

    DisposableEffect(lifecycleOwner, glViewRef) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> glViewRef?.onResume()
                Lifecycle.Event.ON_PAUSE -> glViewRef?.onPause()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(isConnected, transfers, activeTab) {
        val runningTasks = transfers.filter { it.status == TransferStatus.IN_PROGRESS }
        val pausedTasks = transfers.filter { it.status == TransferStatus.PAUSED }
        val queuedTasks = transfers.filter { it.status == TransferStatus.QUEUED }

        val prevMode = FileBridge3DController.mode
        val nextMode = when {
            runningTasks.isNotEmpty() -> {
                if (runningTasks.first().direction == TransferDirection.UPLOAD) {
                    Scene3DMode.UPLOADING
                } else {
                    Scene3DMode.DOWNLOADING
                }
            }
            pausedTasks.isNotEmpty() -> Scene3DMode.PAUSED
            isConnected -> Scene3DMode.CONNECTED
            else -> Scene3DMode.DISCONNECTED
        }

        val totalSpeed = runningTasks.sumOf { it.speedBytesPerSec }
        val knownTotal = runningTasks.filter { it.totalBytes > 0L }.sumOf { it.totalBytes }
        val knownDone = runningTasks.filter { it.totalBytes > 0L }.sumOf { it.transferredBytes.coerceAtMost(it.totalBytes) }

        FileBridge3DController.mode = nextMode
        FileBridge3DController.isHomeViewport = (activeTab == AppTab.HOME)
        FileBridge3DController.activeCount = runningTasks.size + queuedTasks.size
        FileBridge3DController.speedNormalized = if (runningTasks.isNotEmpty()) {
            (totalSpeed.toFloat() / (22f * 1024f * 1024f)).coerceIn(0.15f, 1f)
        } else 0f
        FileBridge3DController.progress = if (knownTotal > 0L) {
            (knownDone.toFloat() / knownTotal.toFloat()).coerceIn(0f, 1f)
        } else 0f

        if (prevMode != nextMode && (nextMode == Scene3DMode.CONNECTED || nextMode == Scene3DMode.UPLOADING || nextMode == Scene3DMode.DOWNLOADING)) {
            FileBridge3DController.triggerPulse()
        }
    }

    val dragDropState = rememberDragDropState()

    LaunchedEffect(activeTab) {
        if (dragDropState.isDragging) {
            dragDropState.endDrag()
        }
    }

    val handleDrop: (DragPayload, DropZoneRegistration) -> Unit = { payload, zone ->
        when (payload) {
            is DragPayload.Local -> when (zone.kind) {
                DropTargetKind.PC_PANEL -> {
                    if (!isConnected) {
                        Toast.makeText(context, "Сначала подключитесь к KaraDAV", Toast.LENGTH_SHORT).show()
                    } else {
                        FileBridge3DController.triggerDropBurst(targetIsPc = true)
                        if (payload.item.isDirectory) {
                            uploadLocalDirectoryToPc(payload.item, pcCurrentPath)
                        } else {
                            uploadLocalItemToPc(payload.item, pcCurrentPath)
                        }
                    }
                }
                DropTargetKind.PC_FOLDER -> {
                    if (!isConnected) {
                        Toast.makeText(context, "Сначала подключитесь к KaraDAV", Toast.LENGTH_SHORT).show()
                    } else {
                        val destPcDir = zone.webDavItem?.relativePath ?: pcCurrentPath
                        FileBridge3DController.triggerDropBurst(targetIsPc = true)
                        if (payload.item.isDirectory) {
                            uploadLocalDirectoryToPc(payload.item, destPcDir)
                        } else {
                            uploadLocalItemToPc(payload.item, destPcDir)
                        }
                    }
                }
                DropTargetKind.PHONE_FOLDER, DropTargetKind.PHONE_PARENT -> {
                    val moveToParent = zone.kind == DropTargetKind.PHONE_PARENT
                    val destFolderName = zone.localItem?.name
                    FileBridge3DController.triggerDropBurst(targetIsPc = false)
                    scope.launch {
                        val ok = localManager.moveLocalItem(
                            item = payload.item,
                            destFolderName = destFolderName,
                            moveToParent = moveToParent,
                            safRootUri = safRootUri,
                            safSubPath = safSubPath,
                            currentFileDir = localFileDir
                        )
                        if (ok) {
                            val targetLabel = if (moveToParent) "родительскую папку" else "«$destFolderName»"
                            logEvent("Перемещено на телефоне: ${payload.item.name} → $targetLabel")
                            refreshLocalFiles()
                            Toast.makeText(context, "Перемещено в $targetLabel", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(context, "Не удалось переместить (возможно, файл уже есть)", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                else -> {}
            }

            is DragPayload.Remote -> when (zone.kind) {
                DropTargetKind.PHONE_PANEL -> {
                    FileBridge3DController.triggerDropBurst(targetIsPc = false)
                    if (payload.item.isCollection) {
                        downloadPcDirectoryToPhone(payload.item)
                    } else {
                        downloadPcItemToPhone(payload.item)
                    }
                }
                DropTargetKind.PHONE_FOLDER -> {
                    val destSub = zone.localItem?.let { listOf(it.name) } ?: emptyList()
                    FileBridge3DController.triggerDropBurst(targetIsPc = false)
                    if (payload.item.isCollection) {
                        downloadPcDirectoryToPhone(payload.item, destSub)
                    } else {
                        downloadPcItemToPhone(payload.item, extraSubFolders = destSub)
                    }
                }
                DropTargetKind.PC_FOLDER, DropTargetKind.PC_PARENT -> {
                    val destDir = if (zone.kind == DropTargetKind.PC_PARENT) {
                        val trimmed = pcCurrentPath.trimEnd('/')
                        trimmed.substringBeforeLast('/', "").ifEmpty { "/" }
                    } else {
                        zone.webDavItem?.relativePath ?: pcCurrentPath
                    }
                    FileBridge3DController.triggerDropBurst(targetIsPc = true)
                    scope.launch {
                        val res = webDavClient.moveItem(payload.item, destDir)
                        res.onSuccess {
                            logEvent("Перемещено на ПК: ${payload.item.name} → $destDir")
                            loadPcDirectory(pcCurrentPath)
                            Toast.makeText(context, "Перемещено в «${zone.label}»", Toast.LENGTH_SHORT).show()
                        }.onFailure { err ->
                            Toast.makeText(context, err.message ?: "Ошибка перемещения", Toast.LENGTH_LONG).show()
                        }
                    }
                }
                else -> {}
            }
        }
    }

    val tiltParallax = rememberDeviceTiltParallax()

    val activeStageTask = transfers.firstOrNull { it.status == TransferStatus.IN_PROGRESS }
        ?: transfers.firstOrNull { it.status == TransferStatus.PAUSED }
        ?: transfers.firstOrNull { it.status == TransferStatus.QUEUED }

    CompositionLocalProvider(LocalTiltParallax provides tiltParallax) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                dragDropState.rootOriginInRoot = coords.positionInRoot()
            }
    ) {
        AndroidView(
            factory = { ctx ->
                FileBridge3DView(ctx).also { glViewRef = it }
            },
            update = { view ->
                glViewRef = view
            },
            modifier = Modifier.fillMaxSize()
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xFF030712).copy(alpha = 0.24f),
                            Color.Transparent,
                            Color(0xFF030712).copy(alpha = 0.34f)
                        )
                    )
                )
        )

        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                Spatial3DCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    cornerRadius = 22.dp,
                    depth = 5.dp,
                    accentColor = if (isConnected) AccentCyan else AccentRed,
                    containerColor = GlassSurface,
                    isHighlighted = isConnected
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Surface(
                                modifier = Modifier
                                    .size(42.dp)
                                    .graphicsLayer {
                                        cameraDistance = 12f * density
                                        rotationY = 12f
                                        rotationX = -5f
                                    },
                                shape = RoundedCornerShape(13.dp),
                                color = AccentCyan.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.55f))
                            ) {
                                Image(
                                    painter = painterResource(id = R.drawable.app_icon),
                                    contentDescription = "Иконка FileBridge",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(RoundedCornerShape(13.dp))
                                )
                            }
                            Column {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "FileBridge",
                                        color = TextPrimary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 18.sp
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = AccentCyan.copy(alpha = 0.18f),
                                        border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.45f))
                                    ) {
                                        Text(
                                            text = "3D",
                                            color = AccentCyan,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Surface(
                                        modifier = Modifier.size(8.dp),
                                        shape = CircleShape,
                                        color = if (isConnected) AccentEmerald else AccentRed
                                    ) {}
                                    Text(
                                        text = connectionMessage,
                                        color = if (isConnected) AccentEmerald else TextSecondary,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        if (activeTab == AppTab.PC || activeTab == AppTab.DUAL) {
                            IconButton(
                                onClick = { loadPcDirectory(pcCurrentPath) }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Обновить",
                                    tint = AccentCyan
                                )
                            }
                        } else if (activeTab == AppTab.HOME) {
                            IconButton(
                                onClick = { FileBridge3DController.resetOrbit() }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CenterFocusStrong,
                                    contentDescription = "Сброс 3D-камеры",
                                    tint = AccentCyan
                                )
                            }
                        }
                    }
                }
            },
            bottomBar = {
                val activeTask = activeStageTask
                val pendingCount = transfers.count {
                    it.status == TransferStatus.IN_PROGRESS ||
                        it.status == TransferStatus.QUEUED ||
                        it.status == TransferStatus.PAUSED
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (activeTab != AppTab.TRANSFERS && activeTask != null) {
                        ActiveTransferMiniBanner(
                            task = activeTask,
                            totalActiveCount = pendingCount,
                            onClick = { activeTab = AppTab.TRANSFERS },
                            onTogglePauseCurrent = {
                                if (activeTask.status == TransferStatus.PAUSED) {
                                    TransferRepository.resumeTask(activeTask.id)
                                } else {
                                    TransferRepository.pauseTask(activeTask.id)
                                }
                            },
                            onCancelCurrent = { TransferRepository.cancelTask(activeTask.id) }
                        )
                    }

                    Spatial3DCard(
                        modifier = Modifier.fillMaxWidth(),
                        cornerRadius = 24.dp,
                        depth = 5.dp,
                        accentColor = AccentCyan,
                        containerColor = GlassSurface
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            AppTab.entries.forEach { tab ->
                                val selected = activeTab == tab
                                val activeTransfersCount = if (tab == AppTab.TRANSFERS) pendingCount else 0

                                val tabLift by animateFloatAsState(
                                    targetValue = if (selected) -4f else 0f,
                                    label = "tabLift"
                                )
                                val tabScale by animateFloatAsState(
                                    targetValue = if (selected) 1.05f else 0.96f,
                                    label = "tabScale"
                                )

                                val icon = when (tab) {
                                    AppTab.HOME -> Icons.Default.Home
                                    AppTab.PHONE -> Icons.Default.Smartphone
                                    AppTab.DUAL -> Icons.Default.ViewAgenda
                                    AppTab.PC -> Icons.Default.Computer
                                    AppTab.TRANSFERS -> Icons.Default.SwapVert
                                }

                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .graphicsLayer {
                                            cameraDistance = 10f * density
                                            translationY = tabLift
                                            scaleX = tabScale
                                            scaleY = tabScale
                                            rotationX = if (selected) 8f else 0f
                                        }
                                        .clip(RoundedCornerShape(18.dp))
                                        .clickable { activeTab = tab },
                                    color = if (selected) AccentCyan.copy(alpha = 0.22f) else Color.Transparent,
                                    border = if (selected) BorderStroke(1.dp, AccentCyan.copy(alpha = 0.50f)) else null,
                                    shape = RoundedCornerShape(18.dp)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(vertical = 8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Box {
                                            Icon(
                                                imageVector = icon,
                                                contentDescription = tab.title,
                                                tint = if (selected) AccentCyan else TextSecondary,
                                                modifier = Modifier.size(21.dp)
                                            )
                                            if (activeTransfersCount > 0) {
                                                Surface(
                                                    modifier = Modifier
                                                        .align(Alignment.TopEnd)
                                                        .offset(x = 6.dp, y = (-4).dp),
                                                    shape = CircleShape,
                                                    color = AccentEmerald
                                                ) {
                                                    Text(
                                                        text = activeTransfersCount.toString(),
                                                        color = Color.Black,
                                                        fontSize = 9.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 4.dp)
                                                    )
                                                }
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = tab.title,
                                            color = if (selected) AccentCyan else TextSecondary,
                                            fontSize = 11.sp,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = 14.dp)
            ) {
                val containerShape = RoundedCornerShape(28.dp)
                val containerColor = if (activeTab == AppTab.HOME) Color.Transparent else GlassSurface
                val containerBorder = if (activeTab == AppTab.HOME) null else BorderStroke(1.dp, GlassBorder)

                Surface(
                    modifier = Modifier.fillMaxSize(),
                    shape = containerShape,
                    color = containerColor,
                    border = containerBorder
                ) {
                    when (activeTab) {
                        AppTab.HOME -> HomeScreen(
                            serverUrl = serverUrl,
                            onUrlChange = { serverUrl = it },
                            startFolder = startFolder,
                            onStartFolderChange = { startFolder = it },
                            username = username,
                            onUsernameChange = { username = it },
                            password = password,
                            onPasswordChange = { password = it },
                            allowInsecureSsl = allowInsecureSsl,
                            onAllowInsecureSslChange = { allowInsecureSsl = it },
                            isConnecting = isConnecting,
                            isConnected = isConnected,
                            connectionMessage = connectionMessage,
                            onConnect = { connectAndSave() },
                            storageStats = remember { localManager.getStorageStats() },
                            activeTransfers = transfers.count {
                                it.status == TransferStatus.IN_PROGRESS ||
                                    it.status == TransferStatus.QUEUED ||
                                    it.status == TransferStatus.PAUSED
                            },
                            completedTransfers = transfers.count { it.status == TransferStatus.COMPLETED },
                            activeStageTask = activeStageTask,
                            logs = operationLogs,
                            onOpenPc = { activeTab = AppTab.PC },
                            onOpenPhone = { activeTab = AppTab.PHONE },
                            onOpenDual = { activeTab = AppTab.DUAL }
                        )

                        AppTab.PC -> PcBrowserScreen(
                            isConnected = isConnected,
                            pcPath = pcCurrentPath,
                            pcItems = pcItems,
                            isLoading = isLoadingPc || isBatchDeleting,
                            errorMessage = pcError,
                            isSelectionMode = isPcSelectionMode,
                            selectedPaths = selectedPcPaths,
                            dragDropState = dragDropState,
                            onDrop = handleDrop,
                            onToggleSelectionMode = {
                                if (isPcSelectionMode) {
                                    isPcSelectionMode = false
                                    selectedPcPaths = emptySet()
                                } else {
                                    isPcSelectionMode = true
                                }
                            },
                            onToggleSelectItem = { item ->
                                isPcSelectionMode = true
                                selectedPcPaths = if (selectedPcPaths.contains(item.relativePath)) {
                                    selectedPcPaths - item.relativePath
                                } else {
                                    selectedPcPaths + item.relativePath
                                }
                            },
                            onSelectAll = {
                                isPcSelectionMode = true
                                selectedPcPaths = pcItems.map { it.relativePath }.toSet()
                            },
                            onClearSelection = {
                                selectedPcPaths = emptySet()
                                isPcSelectionMode = false
                            },
                            onBatchDownload = {
                                val selectedFiles = pcItems.filter { selectedPcPaths.contains(it.relativePath) && !it.isCollection }
                                if (selectedFiles.isEmpty()) {
                                    Toast.makeText(context, "Выберите хотя бы один файл для скачивания", Toast.LENGTH_SHORT).show()
                                } else {
                                    selectedFiles.forEach { downloadPcItemToPhone(it, startServiceNow = false) }
                                    startBackgroundTransferService()
                                    selectedPcPaths = emptySet()
                                    isPcSelectionMode = false
                                    Toast.makeText(context, "В очереди загрузки: ${selectedFiles.size}", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onBatchDelete = {
                                val targets = pcItems.filter { selectedPcPaths.contains(it.relativePath) }
                                if (targets.isNotEmpty()) {
                                    itemsToBatchDeletePc = targets
                                }
                            },
                            onGoUp = {
                                val trimmed = pcCurrentPath.trimEnd('/')
                                val parent = trimmed.substringBeforeLast('/', "")
                                loadPcDirectory(if (parent.isEmpty()) "/" else parent)
                            },
                            onRefresh = { loadPcDirectory(pcCurrentPath) },
                            onOpenFolder = { item -> loadPcDirectory(item.relativePath) },
                            onCreateFolder = { showNewPcFolderDialog = true },
                            onUploadFiles = { pickFilesForUploadLauncher.launch(arrayOf("*/*")) },
                            onDownloadItem = { item -> downloadPcItemToPhone(item) },
                            onRenameItem = { item -> itemToRenamePc = item },
                            onDeleteItem = { item -> itemToDeletePc = item },
                            onGoToSettings = { activeTab = AppTab.HOME }
                        )

                        AppTab.PHONE -> PhoneBrowserScreen(
                            localPathLabel = if (safRootUri != null) {
                                if (safSubPath.isEmpty()) "Выбранная папка телефона" else "Папка/${safSubPath.joinToString("/")}"
                            } else {
                                "Внутренняя папка FileBridge"
                            },
                            canGoUp = if (safRootUri != null) safSubPath.isNotEmpty() else localFileDir != defaultSandboxDir,
                            items = localItems,
                            isLoading = isLoadingLocal || isBatchDeleting,
                            isPcConnected = isConnected,
                            isSelectionMode = isLocalSelectionMode,
                            selectedIds = selectedLocalIds,
                            dragDropState = dragDropState,
                            onDrop = handleDrop,
                            onToggleSelectionMode = {
                                if (isLocalSelectionMode) {
                                    isLocalSelectionMode = false
                                    selectedLocalIds = emptySet()
                                } else {
                                    isLocalSelectionMode = true
                                }
                            },
                            onToggleSelectItem = { item ->
                                isLocalSelectionMode = true
                                selectedLocalIds = if (selectedLocalIds.contains(item.id)) {
                                    selectedLocalIds - item.id
                                } else {
                                    selectedLocalIds + item.id
                                }
                            },
                            onSelectAll = {
                                isLocalSelectionMode = true
                                selectedLocalIds = localItems.map { it.id }.toSet()
                            },
                            onClearSelection = {
                                selectedLocalIds = emptySet()
                                isLocalSelectionMode = false
                            },
                            onBatchUploadToPc = {
                                val selectedFiles = localItems.filter { selectedLocalIds.contains(it.id) && !it.isDirectory }
                                if (!isConnected) {
                                    Toast.makeText(context, "Сначала подключитесь к серверу KaraDAV", Toast.LENGTH_SHORT).show()
                                } else if (selectedFiles.isEmpty()) {
                                    Toast.makeText(context, "Выберите хотя бы один файл для отправки", Toast.LENGTH_SHORT).show()
                                } else {
                                    selectedFiles.forEach { uploadLocalItemToPc(it, pcCurrentPath, startServiceNow = false) }
                                    startBackgroundTransferService()
                                    selectedLocalIds = emptySet()
                                    isLocalSelectionMode = false
                                    Toast.makeText(context, "В очереди на ПК: ${selectedFiles.size}", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onBatchDelete = {
                                val targets = localItems.filter { selectedLocalIds.contains(it.id) }
                                if (targets.isNotEmpty()) {
                                    itemsToBatchDeleteLocal = targets
                                }
                            },
                            onPickFolder = { pickLocalFolderLauncher.launch(null) },
                            onUseDefaultFolder = {
                                safRootUri = null
                                safSubPath = emptyList()
                                localFileDir = defaultSandboxDir
                                val updated = savedSettings.copy(localFolderUri = null)
                                savedSettings = updated
                                settingsRepo.save(updated)
                                refreshLocalFiles()
                            },
                            onGoUp = {
                                if (safRootUri != null && safSubPath.isNotEmpty()) {
                                    safSubPath = safSubPath.dropLast(1)
                                    refreshLocalFiles()
                                } else if (localFileDir != defaultSandboxDir) {
                                    localFileDir = localFileDir.parentFile ?: defaultSandboxDir
                                    refreshLocalFiles()
                                }
                            },
                            onOpenFolder = { item ->
                                if (safRootUri != null) {
                                    safSubPath = safSubPath + item.name
                                    refreshLocalFiles()
                                } else if (item.file != null) {
                                    localFileDir = item.file
                                    refreshLocalFiles()
                                }
                            },
                            onCreateFolder = { showNewLocalFolderDialog = true },
                            onRefresh = { refreshLocalFiles() },
                            onUploadToPc = { item -> uploadLocalItemToPc(item, pcCurrentPath) },
                            onUploadFromSystemPicker = { pickFilesForUploadLauncher.launch(arrayOf("*/*")) },
                            onDeleteItem = { item -> itemToDeleteLocal = item }
                        )

                        AppTab.DUAL -> DualPanelScreen(
                            localItems = localItems,
                            localPathLabel = if (safRootUri != null) {
                                if (safSubPath.isEmpty()) "Телефон (корень)" else safSubPath.joinToString("/")
                            } else "Папка FileBridge",
                            localCanGoUp = if (safRootUri != null) safSubPath.isNotEmpty() else localFileDir != defaultSandboxDir,
                            onLocalGoUp = {
                                if (safRootUri != null && safSubPath.isNotEmpty()) {
                                    safSubPath = safSubPath.dropLast(1)
                                    refreshLocalFiles()
                                } else if (localFileDir != defaultSandboxDir) {
                                    localFileDir = localFileDir.parentFile ?: defaultSandboxDir
                                    refreshLocalFiles()
                                }
                            },
                            onLocalOpenFolder = { item ->
                                if (safRootUri != null) {
                                    safSubPath = safSubPath + item.name
                                    refreshLocalFiles()
                                } else if (item.file != null) {
                                    localFileDir = item.file
                                    refreshLocalFiles()
                                }
                            },
                            onSendToPc = { item ->
                                if (!isConnected) {
                                    Toast.makeText(context, "Сначала подключитесь к ПК", Toast.LENGTH_SHORT).show()
                                } else {
                                    uploadLocalItemToPc(item, pcCurrentPath)
                                }
                            },
                            pcItems = pcItems,
                            pcPath = pcCurrentPath,
                            isPcConnected = isConnected,
                            onPcGoUp = {
                                val trimmed = pcCurrentPath.trimEnd('/')
                                val parent = trimmed.substringBeforeLast('/', "")
                                loadPcDirectory(if (parent.isEmpty()) "/" else parent)
                            },
                            onPcOpenFolder = { item -> loadPcDirectory(item.relativePath) },
                            onPullToPhone = { item -> downloadPcItemToPhone(item) },
                            dragDropState = dragDropState,
                            onDrop = handleDrop
                        )

                        AppTab.TRANSFERS -> TransfersScreen(
                            transfers = transfers,
                            onPauseTask = { taskId -> TransferRepository.pauseTask(taskId) },
                            onResumeTask = { taskId -> TransferRepository.resumeTask(taskId) },
                            onPauseAll = { TransferRepository.pauseAllActive() },
                            onResumeAll = { TransferRepository.resumeAllPaused() },
                            onCancelTask = { taskId -> TransferRepository.cancelTask(taskId) },
                            onCancelAll = { TransferRepository.cancelAllActive() },
                            onClearCompleted = { TransferRepository.clearFinished() }
                        )
                    }
                }
            }
        }

        if (showNewPcFolderDialog) {
            FolderNameDialog(
                title = "Новая папка на ПК",
                subtitle = "Будет создана в $pcCurrentPath",
                onDismiss = { showNewPcFolderDialog = false },
                onConfirm = { name ->
                    showNewPcFolderDialog = false
                    scope.launch {
                        val res = webDavClient.makeDirectory(pcCurrentPath, name)
                        res.onSuccess {
                            logEvent("Создана папка на ПК: $name")
                            loadPcDirectory(pcCurrentPath)
                            Toast.makeText(context, "Папка «$name» создана", Toast.LENGTH_SHORT).show()
                        }.onFailure { err ->
                            Toast.makeText(context, err.message ?: "Ошибка создания папки", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            )
        }

        if (showNewLocalFolderDialog) {
            FolderNameDialog(
                title = "Новая папка на телефоне",
                subtitle = "Создание каталога в локальном хранилище",
                onDismiss = { showNewLocalFolderDialog = false },
                onConfirm = { name ->
                    showNewLocalFolderDialog = false
                    scope.launch {
                        val ok = localManager.createLocalFolder(safRootUri, safSubPath, localFileDir, name)
                        if (ok) {
                            logEvent("Создана папка на телефоне: $name")
                            refreshLocalFiles()
                        } else {
                            Toast.makeText(context, "Не удалось создать папку", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            )
        }

        itemToRenamePc?.let { target ->
            FolderNameDialog(
                title = "Переименовать",
                subtitle = "Текущее имя: ${target.name}",
                initialValue = target.name,
                confirmLabel = "Сохранить",
                onDismiss = { itemToRenamePc = null },
                onConfirm = { newName ->
                    itemToRenamePc = null
                    scope.launch {
                        val res = webDavClient.renameItem(target, newName)
                        res.onSuccess {
                            logEvent("Переименовано на ПК: ${target.name} → $newName")
                            loadPcDirectory(pcCurrentPath)
                        }.onFailure { err ->
                            Toast.makeText(context, err.message ?: "Ошибка переименования", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            )
        }

        itemToDeletePc?.let { target ->
            ConfirmDeleteDialog(
                itemName = target.name,
                locationLabel = "на ПК (KaraDAV)",
                onDismiss = { itemToDeletePc = null },
                onConfirm = {
                    itemToDeletePc = null
                    scope.launch {
                        val res = webDavClient.deleteItem(target)
                        res.onSuccess {
                            logEvent("Удалено с ПК: ${target.name}")
                            loadPcDirectory(pcCurrentPath)
                            Toast.makeText(context, "Удалено: ${target.name}", Toast.LENGTH_SHORT).show()
                        }.onFailure { err ->
                            Toast.makeText(context, err.message ?: "Ошибка удаления", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            )
        }

        itemToDeleteLocal?.let { target ->
            ConfirmDeleteDialog(
                itemName = target.name,
                locationLabel = "на телефоне",
                onDismiss = { itemToDeleteLocal = null },
                onConfirm = {
                    itemToDeleteLocal = null
                    scope.launch {
                        val ok = localManager.deleteLocalItem(target)
                        if (ok) {
                            logEvent("Удалено с телефона: ${target.name}")
                            refreshLocalFiles()
                        } else {
                            Toast.makeText(context, "Не удалось удалить файл", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            )
        }

        if (itemsToBatchDeletePc.isNotEmpty()) {
            val targets = itemsToBatchDeletePc
            ConfirmBatchDeleteDialog(
                count = targets.size,
                locationLabel = "на ПК (KaraDAV)",
                onDismiss = { itemsToBatchDeletePc = emptyList() },
                onConfirm = {
                    itemsToBatchDeletePc = emptyList()
                    scope.launch {
                        isBatchDeleting = true
                        var deleted = 0
                        var failed = 0
                        targets.forEach { item ->
                            val res = webDavClient.deleteItem(item)
                            if (res.isSuccess) deleted++ else failed++
                        }
                        isBatchDeleting = false
                        selectedPcPaths = emptySet()
                        isPcSelectionMode = false
                        logEvent("Пакетное удаление на ПК: удалено $deleted, ошибок $failed")
                        loadPcDirectory(pcCurrentPath)
                        val msg = if (failed == 0) {
                            "Удалено с ПК: $deleted"
                        } else {
                            "Удалено: $deleted, ошибок: $failed"
                        }
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                }
            )
        }

        if (itemsToBatchDeleteLocal.isNotEmpty()) {
            val targets = itemsToBatchDeleteLocal
            ConfirmBatchDeleteDialog(
                count = targets.size,
                locationLabel = "на телефоне",
                onDismiss = { itemsToBatchDeleteLocal = emptyList() },
                onConfirm = {
                    itemsToBatchDeleteLocal = emptyList()
                    scope.launch {
                        isBatchDeleting = true
                        var deleted = 0
                        var failed = 0
                        targets.forEach { item ->
                            if (localManager.deleteLocalItem(item)) deleted++ else failed++
                        }
                        isBatchDeleting = false
                        selectedLocalIds = emptySet()
                        isLocalSelectionMode = false
                        logEvent("Пакетное удаление на телефоне: удалено $deleted, ошибок $failed")
                        refreshLocalFiles()
                        val msg = if (failed == 0) {
                            "Удалено с телефона: $deleted"
                        } else {
                            "Удалено: $deleted, ошибок: $failed"
                        }
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                }
            )
        }

        DragGhostOverlay(state = dragDropState)
    }
    }
}

@Composable
private fun glassTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = TextPrimary,
    unfocusedTextColor = TextPrimary,
    cursorColor = AccentCyan,
    focusedBorderColor = AccentCyan,
    unfocusedBorderColor = Color.White.copy(alpha = 0.35f),
    focusedLabelColor = AccentCyan,
    unfocusedLabelColor = TextSecondary,
    focusedContainerColor = Color(0xFF0A1220).copy(alpha = 0.55f),
    unfocusedContainerColor = Color(0xFF0A1220).copy(alpha = 0.45f)
)

@Composable
fun InteractiveBridge3DStage(
    isConnected: Boolean,
    activeTask: TransferTask?,
    modifier: Modifier = Modifier
) {
    val isPaused = activeTask?.status == TransferStatus.PAUSED
    val isRunning = activeTask?.status == TransferStatus.IN_PROGRESS
    val stageAccent = when {
        isPaused -> AccentAmber
        isRunning && activeTask?.direction == TransferDirection.UPLOAD -> AccentEmerald
        isConnected || isRunning -> AccentCyan
        else -> AccentRed
    }
    val modeLabel = when {
        isRunning && activeTask?.direction == TransferDirection.UPLOAD -> "3D МОСТ • ВЫГРУЗКА"
        isRunning -> "3D МОСТ • ЗАГРУЗКА"
        isPaused -> "3D МОСТ • ПАУЗА"
        isConnected -> "3D МОСТ • В СЕТИ"
        else -> "3D МОСТ • ОЖИДАНИЕ"
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(206.dp)
            .clip(RoundedCornerShape(24.dp))
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    FileBridge3DController.addOrbitDrag(dragAmount.x, dragAmount.y)
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { FileBridge3DController.triggerPulse() },
                    onDoubleTap = { FileBridge3DController.resetOrbit() }
                )
            },
        shape = RoundedCornerShape(24.dp),
        color = Color.Transparent,
        border = BorderStroke(
            1.dp,
            Brush.linearGradient(
                listOf(
                    stageAccent.copy(alpha = 0.75f),
                    Color.White.copy(alpha = 0.25f),
                    stageAccent.copy(alpha = 0.35f)
                )
            )
        )
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Top HUD bar over the open 3D viewport
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF060C18).copy(alpha = 0.68f),
                    border = BorderStroke(1.dp, stageAccent.copy(alpha = 0.55f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            modifier = Modifier.size(7.dp),
                            shape = CircleShape,
                            color = stageAccent
                        ) {}
                        Text(
                            text = modeLabel,
                            color = stageAccent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF060C18).copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                    modifier = Modifier.clickable { FileBridge3DController.resetOrbit() }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CenterFocusStrong,
                            contentDescription = "Сброс камеры",
                            tint = TextSecondary,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = "Центр",
                            color = TextSecondary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            // Bottom HUD bar showing live 3D bridge telemetry or touch hint
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .padding(10.dp),
                shape = RoundedCornerShape(14.dp),
                color = Color(0xFF060C18).copy(alpha = 0.68f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isRunning && activeTask != null) {
                        Text(
                            text = activeTask.fileName,
                            color = TextPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = formatSpeedWithMbps(activeTask.speedBytesPerSec),
                            color = stageAccent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    } else {
                        Text(
                            text = "Смартфон ↔ ПК KaraDAV",
                            color = TextPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Свайп — вращать 3D • 2× тап — сброс",
                            color = TextSecondary,
                            fontSize = 10.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun HomeScreen(
    serverUrl: String,
    onUrlChange: (String) -> Unit,
    startFolder: String,
    onStartFolderChange: (String) -> Unit,
    username: String,
    onUsernameChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    allowInsecureSsl: Boolean,
    onAllowInsecureSslChange: (Boolean) -> Unit,
    isConnecting: Boolean,
    isConnected: Boolean,
    connectionMessage: String,
    onConnect: () -> Unit,
    storageStats: StorageStats,
    activeTransfers: Int,
    completedTransfers: Int,
    activeStageTask: TransferTask?,
    logs: List<String>,
    onOpenPc: () -> Unit,
    onOpenPhone: () -> Unit,
    onOpenDual: () -> Unit
) {
    var passwordVisible by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        InteractiveBridge3DStage(
            isConnected = isConnected,
            activeTask = activeStageTask
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Spatial3DCard(
                modifier = Modifier.weight(1f),
                cornerRadius = 18.dp,
                depth = 5.dp,
                accentColor = AccentCyan,
                containerColor = GlassCard,
                tiltY = 2.5f,
                onClick = onOpenPhone
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.Smartphone, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(18.dp))
                        Text("Память", color = TextSecondary, fontSize = 12.sp)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = formatBytes(storageStats.freeBytes),
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    Text(
                        text = "свободно из ${formatBytes(storageStats.totalBytes)}",
                        color = TextSecondary,
                        fontSize = 11.sp
                    )
                }
            }

            Spatial3DCard(
                modifier = Modifier.weight(1f),
                cornerRadius = 18.dp,
                depth = 5.dp,
                accentColor = if (isConnected) AccentEmerald else AccentRed,
                containerColor = GlassCard,
                isHighlighted = isConnected,
                tiltY = -2.5f,
                onClick = onOpenPc
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.Computer, contentDescription = null, tint = AccentEmerald, modifier = Modifier.size(18.dp))
                        Text("KaraDAV ПК", color = TextSecondary, fontSize = 12.sp)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (isConnected) "В сети" else "Отключён",
                        color = if (isConnected) AccentEmerald else AccentRed,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    Text(
                        text = "Передач: $activeTransfers актив., $completedTransfers гот.",
                        color = TextSecondary,
                        fontSize = 11.sp
                    )
                }
            }
        }

        Spatial3DCard(
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = 18.dp,
            depth = 5.dp,
            accentColor = AccentCyan,
            containerColor = AccentCyan.copy(alpha = 0.14f),
            isHighlighted = true,
            onClick = onOpenDual
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Двухпанельный режим", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text("Быстрый обмен между телефоном и ПК", color = TextSecondary, fontSize = 12.sp)
                }
                Icon(Icons.Default.ViewAgenda, contentDescription = null, tint = AccentCyan)
            }
        }

        Spatial3DCard(
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = 22.dp,
            depth = 6.dp,
            accentColor = AccentCyan,
            containerColor = GlassCard
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Настройка KaraDAV (WebDAV)",
                    color = TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )

                OutlinedTextField(
                    value = serverUrl,
                    onValueChange = onUrlChange,
                    label = { Text("Адрес сервера (URL)") },
                    placeholder = { Text("http://192.168.0.40:8081/files/demo", color = Color.Gray) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    colors = glassTextFieldColors(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
                )

                OutlinedTextField(
                    value = startFolder,
                    onValueChange = onStartFolderChange,
                    label = { Text("Папка на сервере") },
                    placeholder = { Text("/", color = Color.Gray) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    colors = glassTextFieldColors()
                )

                OutlinedTextField(
                    value = username,
                    onValueChange = onUsernameChange,
                    label = { Text("Логин (если требуется)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    colors = glassTextFieldColors()
                )

                OutlinedTextField(
                    value = password,
                    onValueChange = onPasswordChange,
                    label = { Text("Пароль (если требуется)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                imageVector = if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = "Показать пароль",
                                tint = TextSecondary
                            )
                        }
                    },
                    colors = glassTextFieldColors()
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onAllowInsecureSslChange(!allowInsecureSsl) },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = allowInsecureSsl,
                        onCheckedChange = onAllowInsecureSslChange,
                        colors = CheckboxDefaults.colors(
                            checkedColor = AccentCyan,
                            uncheckedColor = TextSecondary,
                            checkmarkColor = Color.Black
                        )
                    )
                    Text(
                        text = "Разрешить самоподписанный HTTPS (SSL)",
                        color = TextPrimary,
                        fontSize = 13.sp
                    )
                }

                Spatial3DButton(
                    onClick = onConnect,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isConnecting,
                    containerColor = AccentCyan,
                    depthColor = Color(0xFF007E99),
                    cornerRadius = 15.dp,
                    depth = 4.dp,
                    height = 48.dp
                ) {
                    if (isConnecting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = Color(0xFF04141C),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(
                        text = if (isConnecting) "Подключение..." else "Проверить и сохранить",
                        color = Color(0xFF04141C),
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                }

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = if (isConnected) AccentEmerald.copy(alpha = 0.15f) else AccentRed.copy(alpha = 0.15f),
                    border = BorderStroke(1.dp, if (isConnected) AccentEmerald.copy(alpha = 0.4f) else AccentRed.copy(alpha = 0.4f))
                ) {
                    Text(
                        text = connectionMessage,
                        color = if (isConnected) AccentEmerald else Color(0xFFFF8A80),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }

        if (logs.isNotEmpty()) {
            Spatial3DCard(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = 18.dp,
                depth = 4.dp,
                accentColor = AccentCyan,
                containerColor = GlassCard
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Последние операции", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    logs.take(5).forEach { entry ->
                        Text("• $entry", color = TextSecondary, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PcBrowserScreen(
    isConnected: Boolean,
    pcPath: String,
    pcItems: List<WebDavItem>,
    isLoading: Boolean,
    errorMessage: String?,
    isSelectionMode: Boolean,
    selectedPaths: Set<String>,
    dragDropState: DragDropState,
    onDrop: (DragPayload, DropZoneRegistration) -> Unit,
    onToggleSelectionMode: () -> Unit,
    onToggleSelectItem: (WebDavItem) -> Unit,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onBatchDownload: () -> Unit,
    onBatchDelete: () -> Unit,
    onGoUp: () -> Unit,
    onRefresh: () -> Unit,
    onOpenFolder: (WebDavItem) -> Unit,
    onCreateFolder: () -> Unit,
    onUploadFiles: () -> Unit,
    onDownloadItem: (WebDavItem) -> Unit,
    onRenameItem: (WebDavItem) -> Unit,
    onDeleteItem: (WebDavItem) -> Unit,
    onGoToSettings: () -> Unit
) {
    val activeSelection = isSelectionMode || selectedPaths.isNotEmpty()
    val allSelected = pcItems.isNotEmpty() && selectedPaths.size == pcItems.size
    val selectedFilesCount = pcItems.count { selectedPaths.contains(it.relativePath) && !it.isCollection }
    val isDraggingRemote = dragDropState.isDragging && dragDropState.activePayload is DragPayload.Remote

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                if (pcPath != "/") {
                    IconButton(onClick = onGoUp) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад", tint = AccentCyan)
                    }
                }
                Column {
                    Text("Файлы на ПК (KaraDAV)", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(pcPath, color = TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (pcItems.isNotEmpty()) {
                    FilledTonalIconButton(
                        onClick = onToggleSelectionMode,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = if (activeSelection) AccentCyan.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.12f),
                            contentColor = if (activeSelection) AccentCyan else TextPrimary
                        )
                    ) {
                        Icon(Icons.Default.SelectAll, contentDescription = "Выделить")
                    }
                }
                FilledTonalIconButton(
                    onClick = onCreateFolder,
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = AccentCyan.copy(alpha = 0.18f),
                        contentColor = AccentCyan
                    )
                ) {
                    Icon(Icons.Default.CreateNewFolder, contentDescription = "Создать папку")
                }
                FilledTonalIconButton(
                    onClick = onUploadFiles,
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = AccentEmerald.copy(alpha = 0.18f),
                        contentColor = AccentEmerald
                    )
                ) {
                    Icon(Icons.Default.UploadFile, contentDescription = "Загрузить на ПК")
                }
                FilledTonalIconButton(
                    onClick = onRefresh,
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = Color.White.copy(alpha = 0.12f),
                        contentColor = TextPrimary
                    )
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = "Обновить")
                }
            }
        }

        if (isDraggingRemote && pcPath != "/") {
            Spacer(modifier = Modifier.height(8.dp))
            val parentHovered = dragDropState.isZoneHovered("pc_parent_drop")
            Spatial3DCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .dropZoneTarget(
                        state = dragDropState,
                        id = "pc_parent_drop",
                        kind = DropTargetKind.PC_PARENT,
                        label = ".."
                    ),
                cornerRadius = 14.dp,
                depth = 4.dp,
                accentColor = AccentAmber,
                containerColor = if (parentHovered) AccentAmber.copy(alpha = 0.28f) else AccentAmber.copy(alpha = 0.12f),
                isHighlighted = parentHovered
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.ArrowUpward, contentDescription = null, tint = AccentAmber, modifier = Modifier.size(18.dp))
                    Text(
                        text = "Переместить на уровень выше (..)",
                        color = AccentAmber,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        if (activeSelection && pcItems.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            SelectionActionBar(
                selectedCount = selectedPaths.size,
                allSelected = allSelected,
                primaryTransferLabel = if (selectedFilesCount > 0) "Скачать ($selectedFilesCount)" else null,
                primaryTransferIcon = Icons.Default.Download,
                onToggleSelectAll = {
                    if (allSelected) onClearSelection() else onSelectAll()
                },
                onPrimaryTransfer = onBatchDownload,
                onDeleteSelected = onBatchDelete,
                onCancel = onClearSelection
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (!isConnected && errorMessage != null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Default.CloudOff, contentDescription = null, tint = AccentRed, modifier = Modifier.size(48.dp))
                    Text(errorMessage, color = TextPrimary, fontSize = 14.sp)
                    Button(
                        onClick = onGoToSettings,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.Black)
                    ) {
                        Text("Настроить подключение", fontWeight = FontWeight.Bold)
                    }
                }
            }
        } else if (isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = AccentCyan)
            }
        } else if (pcItems.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(48.dp))
                    Text("Папка пуста", color = TextSecondary, fontSize = 15.sp)
                    Button(
                        onClick = onUploadFiles,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.Black)
                    ) {
                        Text("Загрузить файлы с телефона", fontWeight = FontWeight.Bold)
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(pcItems, key = { it.relativePath }) { item ->
                    var menuExpanded by remember { mutableStateOf(false) }
                    val isSelected = selectedPaths.contains(item.relativePath)
                    val dropZoneId = "pc_dir_${item.relativePath}"
                    val isDropHovered = item.isCollection && dragDropState.isZoneHovered(dropZoneId)

                    val typeVisual = resolveFileTypeVisual(item.name, item.isCollection)

                    Spatial3DCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .let { mod ->
                                if (item.isCollection) {
                                    mod.dropZoneTarget(
                                        state = dragDropState,
                                        id = dropZoneId,
                                        kind = DropTargetKind.PC_FOLDER,
                                        label = item.name,
                                        webDavItem = item
                                    )
                                } else mod
                            },
                        cornerRadius = 16.dp,
                        depth = 4.dp,
                        accentColor = when {
                            isDropHovered -> AccentAmber
                            isSelected -> AccentCyan
                            else -> typeVisual.color
                        },
                        containerColor = when {
                            isDropHovered -> AccentAmber.copy(alpha = 0.24f)
                            isSelected -> AccentCyan.copy(alpha = 0.18f)
                            else -> GlassCard
                        },
                        isHighlighted = isSelected || isDropHovered,
                        onClick = {
                            if (activeSelection) {
                                onToggleSelectItem(item)
                            } else if (item.isCollection) {
                                onOpenFolder(item)
                            } else {
                                onDownloadItem(item)
                            }
                        },
                        onLongClick = { onToggleSelectItem(item) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (activeSelection) {
                                Checkbox(
                                    checked = isSelected,
                                    onCheckedChange = { onToggleSelectItem(item) },
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = AccentCyan,
                                        uncheckedColor = TextSecondary,
                                        checkmarkColor = Color.Black
                                    )
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                            } else {
                                Icon(
                                    imageVector = Icons.Default.DragIndicator,
                                    contentDescription = "Перетащить",
                                    tint = TextSecondary.copy(alpha = 0.65f),
                                    modifier = Modifier
                                        .dragHandleSource(
                                            state = dragDropState,
                                            payloadKey = item.relativePath,
                                            payloadProvider = { DragPayload.Remote(item) },
                                            onDrop = onDrop,
                                            afterLongPress = false
                                        )
                                        .padding(end = 8.dp)
                                        .size(20.dp)
                                )
                            }

                            FileTypeIconBadge(
                                fileName = item.name,
                                isDirectory = item.isCollection,
                                badgeSize = 36.dp,
                                iconSize = 20.dp,
                                cornerRadius = 11.dp
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.name,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (item.isCollection) "Папка" else "${typeVisual.label} • ${formatBytes(item.size)}",
                                    color = if (item.isCollection) typeVisual.color.copy(alpha = 0.85f) else TextSecondary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            if (!activeSelection) {
                                if (!item.isCollection) {
                                    IconButton(onClick = { onDownloadItem(item) }) {
                                        Icon(Icons.Default.Download, contentDescription = "Скачать", tint = AccentEmerald)
                                    }
                                }

                                Box {
                                    IconButton(onClick = { menuExpanded = true }) {
                                        Icon(Icons.Default.MoreVert, contentDescription = "Действия", tint = TextSecondary)
                                    }
                                    DropdownMenu(
                                        expanded = menuExpanded,
                                        onDismissRequest = { menuExpanded = false }
                                    ) {
                                        if (!item.isCollection) {
                                            DropdownMenuItem(
                                                text = { Text("Скачать на телефон") },
                                                leadingIcon = { Icon(Icons.Default.Download, contentDescription = null) },
                                                onClick = {
                                                    menuExpanded = false
                                                    onDownloadItem(item)
                                                }
                                            )
                                        }
                                        DropdownMenuItem(
                                            text = { Text("Выделить") },
                                            leadingIcon = { Icon(Icons.Default.SelectAll, contentDescription = null) },
                                            onClick = {
                                                menuExpanded = false
                                                onToggleSelectItem(item)
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Переименовать") },
                                            leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                                            onClick = {
                                                menuExpanded = false
                                                onRenameItem(item)
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Удалить", color = AccentRed) },
                                            leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = AccentRed) },
                                            onClick = {
                                                menuExpanded = false
                                                onDeleteItem(item)
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhoneBrowserScreen(
    localPathLabel: String,
    canGoUp: Boolean,
    items: List<LocalItem>,
    isLoading: Boolean,
    isPcConnected: Boolean,
    isSelectionMode: Boolean,
    selectedIds: Set<String>,
    dragDropState: DragDropState,
    onDrop: (DragPayload, DropZoneRegistration) -> Unit,
    onToggleSelectionMode: () -> Unit,
    onToggleSelectItem: (LocalItem) -> Unit,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onBatchUploadToPc: () -> Unit,
    onBatchDelete: () -> Unit,
    onPickFolder: () -> Unit,
    onUseDefaultFolder: () -> Unit,
    onGoUp: () -> Unit,
    onOpenFolder: (LocalItem) -> Unit,
    onCreateFolder: () -> Unit,
    onRefresh: () -> Unit,
    onUploadToPc: (LocalItem) -> Unit,
    onUploadFromSystemPicker: () -> Unit,
    onDeleteItem: (LocalItem) -> Unit
) {
    val activeSelection = isSelectionMode || selectedIds.isNotEmpty()
    val allSelected = items.isNotEmpty() && selectedIds.size == items.size
    val selectedFilesCount = items.count { selectedIds.contains(it.id) && !it.isDirectory }
    val isDraggingLocal = dragDropState.isDragging && dragDropState.activePayload is DragPayload.Local

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                if (canGoUp) {
                    IconButton(onClick = onGoUp) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад", tint = AccentCyan)
                    }
                }
                Column {
                    Text("Файлы телефона", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(localPathLabel, color = TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (items.isNotEmpty()) {
                    FilledTonalIconButton(
                        onClick = onToggleSelectionMode,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = if (activeSelection) AccentCyan.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.12f),
                            contentColor = if (activeSelection) AccentCyan else TextPrimary
                        )
                    ) {
                        Icon(Icons.Default.SelectAll, contentDescription = "Выделить")
                    }
                }
                FilledTonalIconButton(
                    onClick = onCreateFolder,
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = AccentCyan.copy(alpha = 0.18f),
                        contentColor = AccentCyan
                    )
                ) {
                    Icon(Icons.Default.CreateNewFolder, contentDescription = "Создать папку")
                }
                FilledTonalIconButton(
                    onClick = onRefresh,
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = Color.White.copy(alpha = 0.12f),
                        contentColor = TextPrimary
                    )
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = "Обновить")
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (isDraggingLocal && canGoUp) {
            val parentHovered = dragDropState.isZoneHovered("phone_parent_drop")
            Spatial3DCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .dropZoneTarget(
                        state = dragDropState,
                        id = "phone_parent_drop",
                        kind = DropTargetKind.PHONE_PARENT,
                        label = ".."
                    ),
                cornerRadius = 14.dp,
                depth = 4.dp,
                accentColor = AccentAmber,
                containerColor = if (parentHovered) AccentAmber.copy(alpha = 0.28f) else AccentAmber.copy(alpha = 0.12f),
                isHighlighted = parentHovered
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.ArrowUpward, contentDescription = null, tint = AccentAmber, modifier = Modifier.size(18.dp))
                    Text(
                        text = "Переместить на уровень выше (..)",
                        color = AccentAmber,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        if (activeSelection && items.isNotEmpty()) {
            SelectionActionBar(
                selectedCount = selectedIds.size,
                allSelected = allSelected,
                primaryTransferLabel = if (selectedFilesCount > 0 && isPcConnected) "На ПК ($selectedFilesCount)" else null,
                primaryTransferIcon = Icons.Default.Upload,
                onToggleSelectAll = {
                    if (allSelected) onClearSelection() else onSelectAll()
                },
                onPrimaryTransfer = onBatchUploadToPc,
                onDeleteSelected = onBatchDelete,
                onCancel = onClearSelection
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onPickFolder,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.5f))
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Выбрать папку", color = TextPrimary, fontSize = 12.sp, maxLines = 1)
                }
                OutlinedButton(
                    onClick = onUploadFromSystemPicker,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, AccentEmerald.copy(alpha = 0.5f))
                ) {
                    Icon(Icons.Default.Upload, contentDescription = null, tint = AccentEmerald, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Отправить файл", color = TextPrimary, fontSize = 12.sp, maxLines = 1)
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = AccentCyan)
            }
        } else if (items.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(44.dp))
                    Text("В этой папке пока пусто", color = TextSecondary, fontSize = 14.sp)
                    TextButton(onClick = onUseDefaultFolder) {
                        Text("Сбросить на папку FileBridge", color = AccentCyan, fontSize = 12.sp)
                    }
                }
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(items, key = { it.id }) { item ->
                    val isSelected = selectedIds.contains(item.id)
                    val dropZoneId = "phone_dir_${item.id}"
                    val isDropHovered = item.isDirectory && dragDropState.isZoneHovered(dropZoneId)

                    val typeVisual = resolveFileTypeVisual(item.name, item.isDirectory)

                    Spatial3DCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .let { mod ->
                                if (item.isDirectory) {
                                    mod.dropZoneTarget(
                                        state = dragDropState,
                                        id = dropZoneId,
                                        kind = DropTargetKind.PHONE_FOLDER,
                                        label = item.name,
                                        localItem = item
                                    )
                                } else mod
                            },
                        cornerRadius = 16.dp,
                        depth = 4.dp,
                        accentColor = when {
                            isDropHovered -> AccentAmber
                            isSelected -> AccentCyan
                            else -> typeVisual.color
                        },
                        containerColor = when {
                            isDropHovered -> AccentAmber.copy(alpha = 0.24f)
                            isSelected -> AccentCyan.copy(alpha = 0.18f)
                            else -> GlassCard
                        },
                        isHighlighted = isSelected || isDropHovered,
                        onClick = {
                            if (activeSelection) {
                                onToggleSelectItem(item)
                            } else if (item.isDirectory) {
                                onOpenFolder(item)
                            }
                        },
                        onLongClick = { onToggleSelectItem(item) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (activeSelection) {
                                Checkbox(
                                    checked = isSelected,
                                    onCheckedChange = { onToggleSelectItem(item) },
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = AccentCyan,
                                        uncheckedColor = TextSecondary,
                                        checkmarkColor = Color.Black
                                    )
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                            } else {
                                Icon(
                                    imageVector = Icons.Default.DragIndicator,
                                    contentDescription = "Перетащить",
                                    tint = TextSecondary.copy(alpha = 0.65f),
                                    modifier = Modifier
                                        .dragHandleSource(
                                            state = dragDropState,
                                            payloadKey = item.id,
                                            payloadProvider = { DragPayload.Local(item) },
                                            onDrop = onDrop,
                                            afterLongPress = false
                                        )
                                        .padding(end = 8.dp)
                                        .size(20.dp)
                                )
                            }

                            FileTypeIconBadge(
                                fileName = item.name,
                                isDirectory = item.isDirectory,
                                badgeSize = 36.dp,
                                iconSize = 20.dp,
                                cornerRadius = 11.dp
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.name,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (item.isDirectory) "Папка" else "${typeVisual.label} • ${formatBytes(item.size)}",
                                    color = if (item.isDirectory) typeVisual.color.copy(alpha = 0.85f) else TextSecondary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            if (!activeSelection) {
                                if (!item.isDirectory) {
                                    IconButton(
                                        onClick = { onUploadToPc(item) },
                                        enabled = isPcConnected
                                    ) {
                                        Icon(
                                            Icons.Default.Upload,
                                            contentDescription = "Отправить на ПК",
                                            tint = if (isPcConnected) AccentEmerald else Color.Gray
                                        )
                                    }
                                }
                                IconButton(onClick = { onDeleteItem(item) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Удалить", tint = AccentRed)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectionActionBar(
    selectedCount: Int,
    allSelected: Boolean,
    primaryTransferLabel: String?,
    primaryTransferIcon: androidx.compose.ui.graphics.vector.ImageVector,
    onToggleSelectAll: () -> Unit,
    onPrimaryTransfer: () -> Unit,
    onDeleteSelected: () -> Unit,
    onCancel: () -> Unit
) {
    Spatial3DCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 16.dp,
        depth = 4.dp,
        accentColor = AccentCyan,
        containerColor = AccentCyan.copy(alpha = 0.14f),
        isHighlighted = true
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (selectedCount == 0) "Выберите файлы или папки" else "Выбрано: $selectedCount",
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onToggleSelectAll,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = if (allSelected) "Снять все" else "Выбрать все",
                            color = AccentCyan,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    IconButton(onClick = onCancel, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Закрыть выделение", tint = TextSecondary, modifier = Modifier.size(18.dp))
                    }
                }
            }

            if (selectedCount > 0) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (primaryTransferLabel != null) {
                        Spatial3DButton(
                            onClick = onPrimaryTransfer,
                            modifier = Modifier.weight(1f),
                            containerColor = AccentEmerald,
                            depthColor = Color(0xFF008F4A),
                            cornerRadius = 12.dp,
                            depth = 3.dp,
                            height = 38.dp,
                            contentPadding = PaddingValues(horizontal = 10.dp)
                        ) {
                            Icon(primaryTransferIcon, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(primaryTransferLabel, color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                    Spatial3DButton(
                        onClick = onDeleteSelected,
                        modifier = Modifier.weight(1f),
                        containerColor = AccentRed,
                        depthColor = Color(0xFF9E1F1F),
                        cornerRadius = 12.dp,
                        depth = 3.dp,
                        height = 38.dp,
                        contentPadding = PaddingValues(horizontal = 10.dp)
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Удалить ($selectedCount)", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
fun DualPanelScreen(
    localItems: List<LocalItem>,
    localPathLabel: String,
    localCanGoUp: Boolean,
    onLocalGoUp: () -> Unit,
    onLocalOpenFolder: (LocalItem) -> Unit,
    onSendToPc: (LocalItem) -> Unit,
    pcItems: List<WebDavItem>,
    pcPath: String,
    isPcConnected: Boolean,
    onPcGoUp: () -> Unit,
    onPcOpenFolder: (WebDavItem) -> Unit,
    onPullToPhone: (WebDavItem) -> Unit,
    dragDropState: DragDropState,
    onDrop: (DragPayload, DropZoneRegistration) -> Unit
) {
    val phonePanelHovered = dragDropState.isZoneHovered("dual_phone_panel")
    val pcPanelHovered = dragDropState.isZoneHovered("dual_pc_panel")
    val isDraggingLocal = dragDropState.isDragging && dragDropState.activePayload is DragPayload.Local
    val isDraggingRemote = dragDropState.isDragging && dragDropState.activePayload is DragPayload.Remote

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Spatial3DCard(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .dropZoneTarget(
                    state = dragDropState,
                    id = "dual_phone_panel",
                    kind = DropTargetKind.PHONE_PANEL,
                    label = localPathLabel
                ),
            cornerRadius = 18.dp,
            depth = 4.dp,
            accentColor = AccentCyan,
            containerColor = if (phonePanelHovered) AccentCyan.copy(alpha = 0.20f) else GlassCard,
            isHighlighted = phonePanelHovered,
            fillMaxHeight = true
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        if (localCanGoUp) {
                            IconButton(onClick = onLocalGoUp, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад", tint = AccentCyan, modifier = Modifier.size(18.dp))
                            }
                        }
                        Icon(Icons.Default.Smartphone, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Телефон: $localPathLabel", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (phonePanelHovered) {
                        Text("↓ Скачать сюда", color = AccentCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                if (isDraggingLocal && localCanGoUp) {
                    val parentHovered = dragDropState.isZoneHovered("dual_phone_parent")
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                            .dropZoneTarget(
                                state = dragDropState,
                                id = "dual_phone_parent",
                                kind = DropTargetKind.PHONE_PARENT,
                                label = ".."
                            ),
                        shape = RoundedCornerShape(10.dp),
                        color = if (parentHovered) AccentAmber.copy(alpha = 0.28f) else AccentAmber.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, AccentAmber.copy(alpha = if (parentHovered) 0.9f else 0.45f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Default.ArrowUpward, contentDescription = null, tint = AccentAmber, modifier = Modifier.size(14.dp))
                            Text("Переместить вверх (..)", color = AccentAmber, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                if (localItems.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = if (isDraggingRemote) "Отпустите файл или папку здесь" else "Папка пуста — перетащите сюда файлы с ПК",
                            color = if (isDraggingRemote) AccentCyan else TextSecondary,
                            fontSize = 12.sp
                        )
                    }
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(localItems, key = { it.id }) { item ->
                            val folderZoneId = "dual_phone_dir_${item.id}"
                            val folderHovered = item.isDirectory && dragDropState.isZoneHovered(folderZoneId)

                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .let { mod ->
                                        if (item.isDirectory) {
                                            mod.dropZoneTarget(
                                                state = dragDropState,
                                                id = folderZoneId,
                                                kind = DropTargetKind.PHONE_FOLDER,
                                                label = item.name,
                                                localItem = item
                                            )
                                        } else mod
                                    }
                                    .clip(RoundedCornerShape(10.dp))
                                    .dragHandleSource(
                                        state = dragDropState,
                                        payloadKey = "row_local_${item.id}",
                                        payloadProvider = { DragPayload.Local(item) },
                                        onDrop = onDrop,
                                        afterLongPress = true
                                    )
                                    .clickable { if (item.isDirectory) onLocalOpenFolder(item) },
                                shape = RoundedCornerShape(10.dp),
                                color = if (folderHovered) AccentAmber.copy(alpha = 0.24f) else Color.Transparent,
                                border = if (folderHovered) BorderStroke(1.dp, AccentAmber) else null
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 6.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DragIndicator,
                                        contentDescription = "Перетащить",
                                        tint = TextSecondary.copy(alpha = 0.65f),
                                        modifier = Modifier
                                            .dragHandleSource(
                                                state = dragDropState,
                                                payloadKey = "grip_local_${item.id}",
                                                payloadProvider = { DragPayload.Local(item) },
                                                onDrop = onDrop,
                                                afterLongPress = false
                                            )
                                            .padding(end = 6.dp)
                                            .size(18.dp)
                                    )
                                    FileTypeIconBadge(
                                        fileName = item.name,
                                        isDirectory = item.isDirectory,
                                        badgeSize = 26.dp,
                                        iconSize = 15.dp,
                                        cornerRadius = 8.dp
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(item.name, color = TextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (!item.isDirectory) {
                                        TextButton(onClick = { onSendToPc(item) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                                            Text("На ПК →", color = AccentEmerald, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Spatial3DCard(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .dropZoneTarget(
                    state = dragDropState,
                    id = "dual_pc_panel",
                    kind = DropTargetKind.PC_PANEL,
                    label = if (pcPath == "/") "ПК (корень)" else pcPath
                ),
            cornerRadius = 18.dp,
            depth = 4.dp,
            accentColor = AccentEmerald,
            containerColor = if (pcPanelHovered) AccentEmerald.copy(alpha = 0.20f) else GlassCard,
            isHighlighted = pcPanelHovered,
            fillMaxHeight = true
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        if (pcPath != "/") {
                            IconButton(onClick = onPcGoUp, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад", tint = AccentEmerald, modifier = Modifier.size(18.dp))
                            }
                        }
                        Icon(Icons.Default.Computer, contentDescription = null, tint = AccentEmerald, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("ПК (KaraDAV): $pcPath", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (pcPanelHovered) {
                        Text("↑ Выгрузить сюда", color = AccentEmerald, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                if (isDraggingRemote && pcPath != "/") {
                    val parentHovered = dragDropState.isZoneHovered("dual_pc_parent")
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                            .dropZoneTarget(
                                state = dragDropState,
                                id = "dual_pc_parent",
                                kind = DropTargetKind.PC_PARENT,
                                label = ".."
                            ),
                        shape = RoundedCornerShape(10.dp),
                        color = if (parentHovered) AccentAmber.copy(alpha = 0.28f) else AccentAmber.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, AccentAmber.copy(alpha = if (parentHovered) 0.9f else 0.45f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Default.ArrowUpward, contentDescription = null, tint = AccentAmber, modifier = Modifier.size(14.dp))
                            Text("Переместить вверх (..)", color = AccentAmber, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                if (!isPcConnected) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Нет подключения к ПК", color = TextSecondary, fontSize = 13.sp)
                    }
                } else if (pcItems.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = if (isDraggingLocal) "Отпустите файл или папку здесь" else "Папка пуста — перетащите сюда с телефона",
                            color = if (isDraggingLocal) AccentEmerald else TextSecondary,
                            fontSize = 12.sp
                        )
                    }
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(pcItems, key = { it.relativePath }) { item ->
                            val folderZoneId = "dual_pc_dir_${item.relativePath}"
                            val folderHovered = item.isCollection && dragDropState.isZoneHovered(folderZoneId)

                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .let { mod ->
                                        if (item.isCollection) {
                                            mod.dropZoneTarget(
                                                state = dragDropState,
                                                id = folderZoneId,
                                                kind = DropTargetKind.PC_FOLDER,
                                                label = item.name,
                                                webDavItem = item
                                            )
                                        } else mod
                                    }
                                    .clip(RoundedCornerShape(10.dp))
                                    .dragHandleSource(
                                        state = dragDropState,
                                        payloadKey = "row_pc_${item.relativePath}",
                                        payloadProvider = { DragPayload.Remote(item) },
                                        onDrop = onDrop,
                                        afterLongPress = true
                                    )
                                    .clickable { if (item.isCollection) onPcOpenFolder(item) },
                                shape = RoundedCornerShape(10.dp),
                                color = if (folderHovered) AccentAmber.copy(alpha = 0.24f) else Color.Transparent,
                                border = if (folderHovered) BorderStroke(1.dp, AccentAmber) else null
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 6.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DragIndicator,
                                        contentDescription = "Перетащить",
                                        tint = TextSecondary.copy(alpha = 0.65f),
                                        modifier = Modifier
                                            .dragHandleSource(
                                                state = dragDropState,
                                                payloadKey = "grip_pc_${item.relativePath}",
                                                payloadProvider = { DragPayload.Remote(item) },
                                                onDrop = onDrop,
                                                afterLongPress = false
                                            )
                                            .padding(end = 6.dp)
                                            .size(18.dp)
                                    )
                                    FileTypeIconBadge(
                                        fileName = item.name,
                                        isDirectory = item.isCollection,
                                        badgeSize = 26.dp,
                                        iconSize = 15.dp,
                                        cornerRadius = 8.dp
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(item.name, color = TextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (!item.isCollection) {
                                        TextButton(onClick = { onPullToPhone(item) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                                            Text("← На телефон", color = AccentCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ActiveTransferMiniBanner(
    task: TransferTask,
    totalActiveCount: Int,
    onClick: () -> Unit,
    onTogglePauseCurrent: () -> Unit,
    onCancelCurrent: () -> Unit
) {
    val isPaused = task.status == TransferStatus.PAUSED
    val hasKnownSize = task.totalBytes > 0L
    val progress = if (hasKnownSize) {
        (task.transferredBytes.toFloat() / task.totalBytes.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val percentText = if (hasKnownSize) "${(progress * 100).toInt()}%" else "..."
    val accent = when {
        isPaused -> AccentAmber
        task.direction == TransferDirection.UPLOAD -> AccentEmerald
        else -> AccentCyan
    }
    val verb = when {
        isPaused -> "Пауза"
        task.direction == TransferDirection.UPLOAD -> "Выгрузка"
        else -> "Загрузка"
    }
    val queueBadge = if (totalActiveCount > 1) " (+${totalActiveCount - 1})" else ""

    Spatial3DCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 18.dp,
        depth = 4.dp,
        accentColor = accent,
        containerColor = GlassSurface,
        isHighlighted = true,
        onClick = onClick
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    FileTypeIconBadge(
                        fileName = task.fileName,
                        isDirectory = false,
                        badgeSize = 26.dp,
                        iconSize = 15.dp,
                        cornerRadius = 8.dp
                    )
                    Icon(
                        imageVector = when {
                            isPaused -> Icons.Default.Pause
                            task.direction == TransferDirection.UPLOAD -> Icons.Default.Upload
                            else -> Icons.Default.Download
                        },
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "$verb: ${task.fileName}$queueBadge",
                        color = TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = percentText,
                    color = accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.width(4.dp))
                IconButton(
                    onClick = onTogglePauseCurrent,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                        contentDescription = if (isPaused) "Продолжить" else "Пауза",
                        tint = if (isPaused) AccentEmerald else AccentAmber,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = onCancelCurrent,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Отменить",
                        tint = AccentRed,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }

            if (hasKnownSize) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = accent,
                    trackColor = Color.White.copy(alpha = 0.14f)
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = accent,
                    trackColor = Color.White.copy(alpha = 0.14f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val speedText = when {
                    isPaused -> "На паузе"
                    task.status == TransferStatus.QUEUED -> "В очереди..."
                    else -> formatSpeedWithMbps(task.speedBytesPerSec)
                }
                Text(
                    text = speedText,
                    color = accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
                val sizeAndEta = when {
                    isPaused && hasKnownSize -> "${formatBytes(task.transferredBytes)}/${formatBytes(task.totalBytes)}"
                    isPaused -> formatBytes(task.transferredBytes)
                    hasKnownSize -> "${formatBytes(task.transferredBytes)}/${formatBytes(task.totalBytes)} • ${formatEta(task.etaSeconds)}"
                    else -> "${formatBytes(task.transferredBytes)} • ${formatEta(task.etaSeconds)}"
                }
                Text(
                    text = sizeAndEta,
                    color = TextSecondary,
                    fontSize = 11.sp,
                    maxLines = 1
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TransfersScreen(
    transfers: List<TransferTask>,
    onPauseTask: (String) -> Unit,
    onResumeTask: (String) -> Unit,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    onCancelTask: (String) -> Unit,
    onCancelAll: () -> Unit,
    onClearCompleted: () -> Unit
) {
    val activeOrPaused = transfers.filter {
        it.status == TransferStatus.IN_PROGRESS ||
            it.status == TransferStatus.QUEUED ||
            it.status == TransferStatus.PAUSED
    }
    val hasRunningOrQueued = activeOrPaused.any {
        it.status == TransferStatus.IN_PROGRESS || it.status == TransferStatus.QUEUED
    }
    val hasPaused = activeOrPaused.any { it.status == TransferStatus.PAUSED }
    val allPaused = activeOrPaused.isNotEmpty() && !hasRunningOrQueued && hasPaused
    val hasFinished = transfers.any {
        it.status != TransferStatus.IN_PROGRESS &&
            it.status != TransferStatus.QUEUED &&
            it.status != TransferStatus.PAUSED
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Очередь передач", color = TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            if (hasFinished) {
                TextButton(onClick = onClearCompleted, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text("Очистить", color = AccentCyan, fontSize = 12.sp)
                }
            }
        }

        if (activeOrPaused.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            val totalKnown = activeOrPaused.filter { it.totalBytes > 0L }.sumOf { it.totalBytes }
            val doneKnown = activeOrPaused.filter { it.totalBytes > 0L }.sumOf { it.transferredBytes.coerceAtMost(it.totalBytes) }
            val overallPercent = if (totalKnown > 0L) ((doneKnown * 100L) / totalKnown).toInt().coerceIn(0, 100) else null
            val currentRunning = activeOrPaused.firstOrNull { it.status == TransferStatus.IN_PROGRESS }
            val totalRemainingBytes = (totalKnown - doneKnown).coerceAtLeast(0L)
            val overallEtaSec = if (currentRunning != null && currentRunning.speedBytesPerSec > 0L && totalKnown > 0L) {
                (totalRemainingBytes / currentRunning.speedBytesPerSec).coerceAtLeast(1L)
            } else null
            val summaryAccent = if (allPaused) AccentAmber else AccentCyan

            Spatial3DCard(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = 16.dp,
                depth = 5.dp,
                accentColor = summaryAccent,
                containerColor = summaryAccent.copy(alpha = 0.14f),
                isHighlighted = true
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (allPaused) {
                                "На паузе • задач: ${activeOrPaused.size}"
                            } else {
                                "Работает в фоне • задач: ${activeOrPaused.size}"
                            },
                            color = TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        if (overallPercent != null) {
                            Text(
                                text = "$overallPercent%",
                                color = summaryAccent,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    if (currentRunning != null) {
                        Text(
                            text = "Скорость: ${formatSpeedWithMbps(currentRunning.speedBytesPerSec)}",
                            color = AccentCyan,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    } else if (allPaused) {
                        Text(
                            text = "Передача приостановлена — нажмите «Возобновить»",
                            color = AccentAmber,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    if (totalKnown > 0L) {
                        LinearProgressIndicator(
                            progress = { (doneKnown.toFloat() / totalKnown.toFloat()).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = summaryAccent,
                            trackColor = Color.White.copy(alpha = 0.14f)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${formatBytes(doneKnown)} из ${formatBytes(totalKnown)}",
                                color = TextSecondary,
                                fontSize = 11.sp
                            )
                            Text(
                                text = when {
                                    allPaused -> "На паузе"
                                    overallEtaSec != null -> "Осталось ${formatEta(overallEtaSec)}"
                                    else -> "Осталось: расчёт..."
                                },
                                color = TextSecondary,
                                fontSize = 11.sp
                            )
                        }
                    }
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (hasRunningOrQueued) {
                            OutlinedButton(
                                onClick = onPauseAll,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, AccentAmber.copy(alpha = 0.65f)),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                modifier = Modifier.height(30.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Pause,
                                    contentDescription = null,
                                    tint = AccentAmber,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Пауза всё", color = AccentAmber, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        if (hasPaused) {
                            OutlinedButton(
                                onClick = onResumeAll,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, AccentEmerald.copy(alpha = 0.65f)),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                modifier = Modifier.height(30.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    tint = AccentEmerald,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Продолжить всё", color = AccentEmerald, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        OutlinedButton(
                            onClick = onCancelAll,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, AccentRed.copy(alpha = 0.65f)),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.height(30.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = null,
                                tint = AccentRed,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Отменить всё", color = AccentRed, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (transfers.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.SwapVert, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(44.dp))
                    Text("Активных передач нет", color = TextSecondary, fontSize = 14.sp)
                    Text(
                        text = "Передача продолжается в фоне даже при сворачивании приложения",
                        color = TextSecondary.copy(alpha = 0.75f),
                        fontSize = 12.sp
                    )
                }
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(transfers, key = { it.id }) { task ->
                    val hasKnownSize = task.totalBytes > 0L
                    val progress = if (hasKnownSize) {
                        (task.transferredBytes.toFloat() / task.totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else 0f
                    val percentInt = (progress * 100).toInt().coerceIn(0, 100)

                    val statusColor = when (task.status) {
                        TransferStatus.QUEUED -> AccentAmber
                        TransferStatus.IN_PROGRESS -> AccentCyan
                        TransferStatus.PAUSED -> AccentAmber
                        TransferStatus.COMPLETED -> AccentEmerald
                        TransferStatus.ERROR -> AccentRed
                        TransferStatus.CANCELLED -> TextSecondary
                    }
                    val statusLabel = when (task.status) {
                        TransferStatus.QUEUED -> "В очереди"
                        TransferStatus.IN_PROGRESS -> if (hasKnownSize) "$percentInt%" else "Передача"
                        TransferStatus.PAUSED -> if (hasKnownSize) "Пауза • $percentInt%" else "Пауза"
                        TransferStatus.COMPLETED -> "Готово • 100%"
                        TransferStatus.ERROR -> "Ошибка"
                        TransferStatus.CANCELLED -> "Отменено"
                    }

                    val canPauseOrCancel = task.status == TransferStatus.IN_PROGRESS ||
                        task.status == TransferStatus.QUEUED ||
                        task.status == TransferStatus.PAUSED

                    Spatial3DCard(
                        modifier = Modifier.fillMaxWidth(),
                        cornerRadius = 16.dp,
                        depth = 4.dp,
                        accentColor = statusColor,
                        containerColor = GlassCard,
                        isHighlighted = task.status == TransferStatus.IN_PROGRESS || task.status == TransferStatus.PAUSED
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    FileTypeIconBadge(
                                        fileName = task.fileName,
                                        isDirectory = false,
                                        badgeSize = 32.dp,
                                        iconSize = 18.dp,
                                        cornerRadius = 10.dp
                                    )
                                    Icon(
                                        imageVector = if (task.direction == TransferDirection.UPLOAD) Icons.Default.Upload else Icons.Default.Download,
                                        contentDescription = null,
                                        tint = if (task.direction == TransferDirection.UPLOAD) AccentEmerald else AccentCyan,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = task.fileName,
                                            color = TextPrimary,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 14.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(task.directionLabel, color = TextSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }

                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = statusLabel,
                                    color = statusColor,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            when (task.status) {
                                TransferStatus.IN_PROGRESS -> {
                                    if (hasKnownSize) {
                                        LinearProgressIndicator(
                                            progress = { progress },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(6.dp)
                                                .clip(RoundedCornerShape(3.dp)),
                                            color = statusColor,
                                            trackColor = Color.White.copy(alpha = 0.12f)
                                        )
                                    } else {
                                        LinearProgressIndicator(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(6.dp)
                                                .clip(RoundedCornerShape(3.dp)),
                                            color = statusColor,
                                            trackColor = Color.White.copy(alpha = 0.12f)
                                        )
                                    }
                                }
                                TransferStatus.QUEUED -> {
                                    LinearProgressIndicator(
                                        progress = { 0f },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(6.dp)
                                            .clip(RoundedCornerShape(3.dp)),
                                        color = statusColor,
                                        trackColor = Color.White.copy(alpha = 0.12f)
                                    )
                                }
                                else -> {
                                    LinearProgressIndicator(
                                        progress = { if (task.status == TransferStatus.COMPLETED) 1f else progress },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(6.dp)
                                            .clip(RoundedCornerShape(3.dp)),
                                        color = statusColor,
                                        trackColor = Color.White.copy(alpha = 0.12f)
                                    )
                                }
                            }

                            val sizeStr = if (hasKnownSize) {
                                "${formatBytes(task.transferredBytes)} из ${formatBytes(task.totalBytes)}"
                            } else {
                                formatBytes(task.transferredBytes)
                            }

                            when (task.status) {
                                TransferStatus.IN_PROGRESS -> {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Скорость: ${formatSpeedWithMbps(task.speedBytesPerSec)}",
                                            color = if (task.direction == TransferDirection.UPLOAD) AccentEmerald else AccentCyan,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "Осталось ${formatEta(task.etaSeconds)}",
                                            color = TextPrimary,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                    Text(
                                        text = sizeStr,
                                        color = TextSecondary,
                                        fontSize = 11.sp
                                    )
                                }
                                TransferStatus.PAUSED -> {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(text = sizeStr, color = TextSecondary, fontSize = 11.sp)
                                        Text(text = "Приостановлено", color = AccentAmber, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                    }
                                }
                                TransferStatus.QUEUED -> {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(text = sizeStr, color = TextSecondary, fontSize = 11.sp)
                                        Text(text = "Ожидает очереди", color = AccentAmber, fontSize = 11.sp)
                                    }
                                }
                                TransferStatus.COMPLETED -> {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        val avgText = if (task.speedBytesPerSec > 0L) {
                                            "$sizeStr • ${formatSpeedWithMbps(task.speedBytesPerSec)}"
                                        } else sizeStr
                                        Text(
                                            text = avgText,
                                            color = TextSecondary,
                                            fontSize = 11.sp,
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (task.detailMessage.isNotEmpty()) {
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = task.detailMessage,
                                                color = statusColor,
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                                else -> {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(text = sizeStr, color = TextSecondary, fontSize = 11.sp)
                                        if (task.detailMessage.isNotEmpty()) {
                                            Text(
                                                text = task.detailMessage,
                                                color = statusColor,
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }

                            if (canPauseOrCancel) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val isTaskPaused = task.status == TransferStatus.PAUSED
                                    OutlinedButton(
                                        onClick = {
                                            if (isTaskPaused) onResumeTask(task.id) else onPauseTask(task.id)
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(
                                            1.dp,
                                            (if (isTaskPaused) AccentEmerald else AccentAmber).copy(alpha = 0.65f)
                                        ),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                        modifier = Modifier.height(30.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (isTaskPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                            contentDescription = null,
                                            tint = if (isTaskPaused) AccentEmerald else AccentAmber,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = if (isTaskPaused) "Продолжить" else "Пауза",
                                            color = if (isTaskPaused) AccentEmerald else AccentAmber,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    OutlinedButton(
                                        onClick = { onCancelTask(task.id) },
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, AccentRed.copy(alpha = 0.65f)),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                        modifier = Modifier.height(30.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = null,
                                            tint = AccentRed,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Отменить", color = AccentRed, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun FolderNameDialog(
    title: String,
    subtitle: String,
    initialValue: String = "",
    confirmLabel: String = "Создать",
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember { mutableStateOf(initialValue) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF101829),
        titleContentColor = TextPrimary,
        textContentColor = TextSecondary,
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(subtitle, fontSize = 12.sp)
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Название") },
                    singleLine = true,
                    colors = glassTextFieldColors()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { if (name.isNotBlank()) onConfirm(name.trim()) },
                colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.Black)
            ) {
                Text(confirmLabel, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена", color = TextSecondary)
            }
        }
    )
}

@Composable
fun ConfirmDeleteDialog(
    itemName: String,
    locationLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF101829),
        titleContentColor = TextPrimary,
        textContentColor = TextSecondary,
        title = { Text("Удалить объект?", fontWeight = FontWeight.Bold) },
        text = { Text("Вы действительно хотите удалить «$itemName» $locationLabel?") },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = AccentRed, contentColor = Color.White)
            ) {
                Text("Удалить", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена", color = TextSecondary)
            }
        }
    )
}

@Composable
fun ConfirmBatchDeleteDialog(
    count: Int,
    locationLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF101829),
        titleContentColor = TextPrimary,
        textContentColor = TextSecondary,
        title = { Text("Пакетное удаление", fontWeight = FontWeight.Bold) },
        text = { Text("Вы действительно хотите удалить выбранные объекты ($count шт.) $locationLabel? Это действие нельзя отменить.") },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = AccentRed, contentColor = Color.White)
            ) {
                Text("Удалить ($count)", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена", color = TextSecondary)
            }
        }
    )
}
