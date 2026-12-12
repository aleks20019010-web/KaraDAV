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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import com.filebridge.karadav.data.*
import com.filebridge.karadav.service.TransferService
import com.filebridge.karadav.ui.theme.LiquidWaveBackgroundView
import kotlinx.coroutines.launch

private val AccentCyan = Color(0xFF00E5FF)
private val AccentEmerald = Color(0xFF00E676)
private val AccentAmber = Color(0xFFFFCA28)
private val AccentRed = Color(0xFFFF5252)
private val GlassSurface = Color(0xFF0A101D).copy(alpha = 0.72f)
private val GlassCard = Color(0xFF121A2B).copy(alpha = 0.75f)
private val GlassBorder = Color.White.copy(alpha = 0.16f)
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

    fun downloadPcItemToPhone(item: WebDavItem, startServiceNow: Boolean = true) {
        if (item.isCollection) return
        val taskId = "dl_${System.currentTimeMillis()}_${item.name.hashCode()}_${(0..999).random()}"
        val task = TransferTask(
            id = taskId,
            fileName = item.name,
            direction = TransferDirection.DOWNLOAD,
            directionLabel = "Загрузка с ПК",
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
                fallbackDir = localFileDir
            ),
            task
        )
        if (startServiceNow) {
            startBackgroundTransferService()
            Toast.makeText(context, "Загрузка в фоне: ${item.name}", Toast.LENGTH_SHORT).show()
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

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = { ctx ->
                LiquidWaveBackgroundView(ctx).apply {
                    isLightTheme = false
                }
            },
            update = { view ->
                view.isLightTheme = false
            },
            modifier = Modifier.fillMaxSize()
        )

        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    shape = RoundedCornerShape(22.dp),
                    color = GlassSurface,
                    border = BorderStroke(1.dp, GlassBorder)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.app_icon),
                                contentDescription = "Иконка FileBridge",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(RoundedCornerShape(12.dp))
                            )
                            Column {
                                Text(
                                    text = "FileBridge",
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 18.sp
                                )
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
                        }
                    }
                }
            },
            bottomBar = {
                val activeTask = transfers.firstOrNull { it.status == TransferStatus.IN_PROGRESS }
                    ?: transfers.firstOrNull { it.status == TransferStatus.PAUSED }
                    ?: transfers.firstOrNull { it.status == TransferStatus.QUEUED }
                val pendingCount = transfers.count {
                    it.status == TransferStatus.IN_PROGRESS ||
                        it.status == TransferStatus.QUEUED ||
                        it.status == TransferStatus.PAUSED
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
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

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(24.dp),
                        color = GlassSurface,
                        border = BorderStroke(1.dp, GlassBorder)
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
                                        .clip(RoundedCornerShape(18.dp))
                                        .clickable { activeTab = tab },
                                    color = if (selected) AccentCyan.copy(alpha = 0.20f) else Color.Transparent,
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
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    shape = RoundedCornerShape(28.dp),
                    color = GlassSurface,
                    border = BorderStroke(1.dp, GlassBorder)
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
                            onPullToPhone = { item -> downloadPcItemToPhone(item) }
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
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .clickable { onOpenPhone() },
                shape = RoundedCornerShape(18.dp),
                color = GlassCard,
                border = BorderStroke(1.dp, GlassBorder)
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

            Surface(
                modifier = Modifier
                    .weight(1f)
                    .clickable { onOpenPc() },
                shape = RoundedCornerShape(18.dp),
                color = GlassCard,
                border = BorderStroke(1.dp, GlassBorder)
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

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onOpenDual() },
            shape = RoundedCornerShape(18.dp),
            color = AccentCyan.copy(alpha = 0.14f),
            border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.45f))
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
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

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = GlassCard,
            border = BorderStroke(1.dp, GlassBorder)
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

                Button(
                    onClick = onConnect,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    enabled = !isConnecting,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AccentCyan,
                        contentColor = Color(0xFF04141C)
                    )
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
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = GlassCard,
                border = BorderStroke(1.dp, GlassBorder)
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

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .combinedClickable(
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
                            ),
                        shape = RoundedCornerShape(16.dp),
                        color = if (isSelected) AccentCyan.copy(alpha = 0.16f) else GlassCard,
                        border = BorderStroke(1.dp, if (isSelected) AccentCyan else GlassBorder)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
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
                            }

                            Icon(
                                imageVector = if (item.isCollection) Icons.Default.Folder else Icons.Default.InsertDriveFile,
                                contentDescription = null,
                                tint = if (item.isCollection) AccentAmber else AccentCyan,
                                modifier = Modifier.size(28.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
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
                                    text = if (item.isCollection) "Папка" else formatBytes(item.size),
                                    color = TextSecondary,
                                    fontSize = 12.sp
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

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .combinedClickable(
                                onClick = {
                                    if (activeSelection) {
                                        onToggleSelectItem(item)
                                    } else if (item.isDirectory) {
                                        onOpenFolder(item)
                                    }
                                },
                                onLongClick = { onToggleSelectItem(item) }
                            ),
                        shape = RoundedCornerShape(16.dp),
                        color = if (isSelected) AccentCyan.copy(alpha = 0.16f) else GlassCard,
                        border = BorderStroke(1.dp, if (isSelected) AccentCyan else GlassBorder)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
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
                            }

                            Icon(
                                imageVector = if (item.isDirectory) Icons.Default.Folder else Icons.Default.InsertDriveFile,
                                contentDescription = null,
                                tint = if (item.isDirectory) AccentAmber else AccentCyan,
                                modifier = Modifier.size(28.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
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
                                    text = if (item.isDirectory) "Папка" else formatBytes(item.size),
                                    color = TextSecondary,
                                    fontSize = 12.sp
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
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = AccentCyan.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.45f))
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
                        Button(
                            onClick = onPrimaryTransfer,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = Color.Black),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Icon(primaryTransferIcon, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(primaryTransferLabel, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                    Button(
                        onClick = onDeleteSelected,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentRed, contentColor = Color.White),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Удалить ($selectedCount)", fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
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
    onPullToPhone: (WebDavItem) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            shape = RoundedCornerShape(18.dp),
            color = GlassCard,
            border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.35f))
        ) {
            Column(modifier = Modifier.padding(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (localCanGoUp) {
                            IconButton(onClick = onLocalGoUp, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад", tint = AccentCyan, modifier = Modifier.size(18.dp))
                            }
                        }
                        Icon(Icons.Default.Smartphone, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Телефон: $localPathLabel", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(localItems, key = { it.id }) { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { if (item.isDirectory) onLocalOpenFolder(item) }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                if (item.isDirectory) Icons.Default.Folder else Icons.Default.InsertDriveFile,
                                contentDescription = null,
                                tint = if (item.isDirectory) AccentAmber else AccentCyan,
                                modifier = Modifier.size(18.dp)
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

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            shape = RoundedCornerShape(18.dp),
            color = GlassCard,
            border = BorderStroke(1.dp, AccentEmerald.copy(alpha = 0.35f))
        ) {
            Column(modifier = Modifier.padding(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (pcPath != "/") {
                        IconButton(onClick = onPcGoUp, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад", tint = AccentEmerald, modifier = Modifier.size(18.dp))
                        }
                    }
                    Icon(Icons.Default.Computer, contentDescription = null, tint = AccentEmerald, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("ПК (KaraDAV): $pcPath", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(modifier = Modifier.height(6.dp))
                if (!isPcConnected) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Нет подключения к ПК", color = TextSecondary, fontSize = 13.sp)
                    }
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(pcItems, key = { it.relativePath }) { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { if (item.isCollection) onPcOpenFolder(item) }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    if (item.isCollection) Icons.Default.Folder else Icons.Default.InsertDriveFile,
                                    contentDescription = null,
                                    tint = if (item.isCollection) AccentAmber else AccentEmerald,
                                    modifier = Modifier.size(18.dp)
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

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable { onClick() },
        shape = RoundedCornerShape(18.dp),
        color = GlassSurface,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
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
                    Icon(
                        imageVector = when {
                            isPaused -> Icons.Default.Pause
                            task.direction == TransferDirection.UPLOAD -> Icons.Default.Upload
                            else -> Icons.Default.Download
                        },
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(18.dp)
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

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = summaryAccent.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, summaryAccent.copy(alpha = 0.4f))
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

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = GlassCard,
                        border = BorderStroke(
                            1.dp,
                            when (task.status) {
                                TransferStatus.IN_PROGRESS -> AccentCyan.copy(alpha = 0.55f)
                                TransferStatus.PAUSED -> AccentAmber.copy(alpha = 0.5f)
                                else -> GlassBorder
                            }
                        )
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
                                    Icon(
                                        imageVector = if (task.direction == TransferDirection.UPLOAD) Icons.Default.Upload else Icons.Default.Download,
                                        contentDescription = null,
                                        tint = if (task.direction == TransferDirection.UPLOAD) AccentEmerald else AccentCyan,
                                        modifier = Modifier.size(20.dp)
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
