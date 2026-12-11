package com.filebridge.karadav

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.filebridge.karadav.data.WebDavClient
import com.filebridge.karadav.data.WebDavItem
import com.filebridge.karadav.ui.theme.LiquidWaveBackgroundView
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            var isDarkTheme by remember { mutableStateOf(true) }
            var currentTab by remember { mutableStateOf("home") }

            // KaraDAV connection state
            var serverUrl by remember { mutableStateOf("http://192.168.1.100:5232") }
            var username by remember { mutableStateOf("admin") }
            var password by remember { mutableStateOf("") }
            var isConnected by remember { mutableStateOf(false) }
            var isConnecting by remember { mutableStateOf(false) }
            var connectionStatus by remember { mutableStateOf("Not connected") }

            // Remote PC Files
            var pcPath by remember { mutableStateOf("/") }
            var pcItems by remember { mutableStateOf<List<WebDavItem>>(emptyList()) }
            var isLoadingPc by remember { mutableStateOf(false) }
            var newFolderName by remember { mutableStateOf("") }
            var showNewFolderDialog by remember { mutableStateOf(false) }

            val coroutineScope = rememberCoroutineScope()
            val webDavClient = remember(serverUrl, username, password) {
                WebDavClient(serverUrl, username, password)
            }

            val loadPcFiles: (String) -> Unit = { path ->
                coroutineScope.launch {
                    isLoadingPc = true
                    try {
                        val items = webDavClient.listDirectory(path)
                        pcItems = items
                        pcPath = path
                        isConnected = true
                        connectionStatus = "Connected to KaraDAV"
                    } catch (e: Exception) {
                        connectionStatus = "Error: ${e.localizedMessage}"
                    } finally {
                        isLoadingPc = false
                    }
                }
            }

            Box(modifier = Modifier.fillMaxSize()) {
                // Liquid Wave Animated Background View
                AndroidView(
                    factory = { ctx ->
                        LiquidWaveBackgroundView(ctx).apply {
                            this.isLightTheme = !isDarkTheme
                        }
                    },
                    update = { view ->
                        view.isLightTheme = !isDarkTheme
                    },
                    modifier = Modifier.fillMaxSize()
                )

                // Glassmorphic UI Overlay
                Scaffold(
                    containerColor = Color.Transparent,
                    topBar = {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            shape = RoundedCornerShape(24.dp),
                            color = if (isDarkTheme) Color.Black.copy(alpha = 0.5f) else Color.White.copy(alpha = 0.65f),
                            tonalElevation = 8.dp,
                            shadowElevation = 8.dp
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Surface(
                                        modifier = Modifier.size(40.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        color = Color(0xFF00E5FF).copy(alpha = 0.2f)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text("FB", color = if (isDarkTheme) Color.White else Color.Black, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    Column {
                                        Text(
                                            text = "FileBridge",
                                            color = if (isDarkTheme) Color.White else Color.Black,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 18.sp
                                        )
                                        Text(
                                            text = connectionStatus,
                                            color = if (isConnected) Color.Green else Color.Gray,
                                            fontSize = 11.sp
                                        )
                                    }
                                }
                                Button(
                                    onClick = { isDarkTheme = !isDarkTheme },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (isDarkTheme) Color.White.copy(alpha = 0.15f) else Color.Black.copy(alpha = 0.1f)
                                    ),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(if (isDarkTheme) "☀️" else "🌙")
                                }
                            }
                        }
                    },
                    bottomBar = {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            shape = RoundedCornerShape(24.dp),
                            color = if (isDarkTheme) Color.Black.copy(alpha = 0.6f) else Color.White.copy(alpha = 0.75f),
                            tonalElevation = 12.dp
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(8.dp),
                                horizontalArrangement = Arrangement.SpaceEvenly
                            ) {
                                NavigationButton("Home", currentTab == "home") { currentTab = "home" }
                                NavigationButton("PC (DAV)", currentTab == "pc") { currentTab = "pc" }
                                NavigationButton("Phone", currentTab == "phone") { currentTab = "phone" }
                                NavigationButton("Dual", currentTab == "dual") { currentTab = "dual" }
                            }
                        }
                    }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .fillMaxHeight(0.9f),
                            shape = RoundedCornerShape(32.dp),
                            color = if (isDarkTheme) Color.Black.copy(alpha = 0.4f) else Color.White.copy(alpha = 0.5f),
                            tonalElevation = 4.dp
                        ) {
                            when (currentTab) {
                                "home" -> HomeScreen(
                                    serverUrl = serverUrl,
                                    onUrlChange = { serverUrl = it },
                                    username = username,
                                    onUsernameChange = { username = it },
                                    password = password,
                                    onPasswordChange = { password = it },
                                    isConnecting = isConnecting,
                                    onConnect = {
                                        coroutineScope.launch {
                                            isConnecting = true
                                            val ok = webDavClient.testConnection()
                                            isConnected = ok
                                            connectionStatus = if (ok) "Connected to KaraDAV" else "Connection failed"
                                            if (ok) loadPcFiles("/")
                                            isConnecting = false
                                        }
                                    },
                                    isConnected = isConnected,
                                    isDarkTheme = isDarkTheme
                                )
                                "pc" -> PcBrowserScreen(
                                    pcPath = pcPath,
                                    pcItems = pcItems,
                                    isLoading = isLoadingPc,
                                    onItemClick = { item ->
                                        if (item.isCollection) {
                                            loadPcFiles(item.path)
                                        }
                                    },
                                    onRefresh = { loadPcFiles(pcPath) },
                                    onCreateFolder = { showNewFolderDialog = true },
                                    onDelete = { item ->
                                        coroutineScope.launch {
                                            webDavClient.deleteItem(item.path)
                                            loadPcFiles(pcPath)
                                        }
                                    },
                                    isDarkTheme = isDarkTheme
                                )
                                "phone" -> PhoneBrowserScreen(isDarkTheme = isDarkTheme)
                                "dual" -> DualPanelScreen(
                                    pcItems = pcItems,
                                    pcPath = pcPath,
                                    onPcClick = { item -> if (item.isCollection) loadPcFiles(item.path) },
                                    isDarkTheme = isDarkTheme
                                )
                            }
                        }
                    }
                }

                // New Folder Dialog
                if (showNewFolderDialog) {
                    AlertDialog(
                        onDismissRequest = { showNewFolderDialog = false },
                        title = { Text("Create Folder on PC") },
                        text = {
                            OutlinedTextField(
                                value = newFolderName,
                                onValueChange = { newFolderName = it },
                                label = { Text("Folder Name") },
                                singleLine = true
                            )
                        },
                        confirmButton = {
                            Button(onClick = {
                                if (newFolderName.isNotBlank()) {
                                    coroutineScope.launch {
                                        val fullPath = if (pcPath.endsWith("/")) "$pcPath$newFolderName" else "$pcPath/$newFolderName"
                                        webDavClient.makeDirectory(fullPath)
                                        newFolderName = ""
                                        showNewFolderDialog = false
                                        loadPcFiles(pcPath)
                                    }
                                }
                            }) {
                                Text("Create")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showNewFolderDialog = false }) {
                                Text("Cancel")
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun HomeScreen(
    serverUrl: String,
    onUrlChange: (String) -> Unit,
    username: String,
    onUsernameChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    isConnecting: Boolean,
    onConnect: () -> Unit,
    isConnected: Boolean,
    isDarkTheme: Boolean
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("KaraDAV Connection Settings", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = if (isDarkTheme) Color.White else Color.Black)
        
        OutlinedTextField(
            value = serverUrl,
            onValueChange = onUrlChange,
            label = { Text("Server URL (e.g. http://192.168.1.100:5232)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )

        OutlinedTextField(
            value = username,
            onValueChange = onUsernameChange,
            label = { Text("Username") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )

        OutlinedTextField(
            value = password,
            onValueChange = onPasswordChange,
            label = { Text("Password") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )

        Button(
            onClick = onConnect,
            modifier = Modifier.fillMaxWidth(),
            enabled = !isConnecting,
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00E5FF))
        ) {
            Text(if (isConnecting) "Connecting..." else "Test & Connect to PC", color = Color.Black, fontWeight = FontWeight.Bold)
        }

        if (isConnected) {
            Surface(
                color = Color.Green.copy(alpha = 0.2f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Status: Connected to KaraDAV server successfully!", modifier = Modifier.padding(16.dp), color = Color.Green, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
fun PcBrowserScreen(
    pcPath: String,
    pcItems: List<WebDavItem>,
    isLoading: Boolean,
    onItemClick: (WebDavItem) -> Unit,
    onRefresh: () -> Unit,
    onCreateFolder: () -> Unit,
    onDelete: (WebDavItem) -> Unit,
    isDarkTheme: Boolean
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            alignment = Alignment.CenterVertically
        ) {
            Column {
                Text("KaraDAV PC Browser", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = if (isDarkTheme) Color.White else Color.Black)
                Text(pcPath, fontSize = 12.sp, color = Color.Gray)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onCreateFolder, shape = RoundedCornerShape(10.dp)) {
                    Text("+ Folder")
                }
                Button(onClick = onRefresh, shape = RoundedCornerShape(10.dp)) {
                    Text("🔄")
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color(0xFF00E5FF))
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(pcItems) { item ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onItemClick(item) },
                        shape = RoundedCornerShape(16.dp),
                        color = Color.White.copy(alpha = 0.1f)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.name, fontWeight = FontWeight.Medium, color = if (isDarkTheme) Color.White else Color.Black)
                                Text(if (item.isCollection) "Folder" else "${item.size} bytes", fontSize = 11.sp, color = Color.Gray)
                            }
                            TextButton(onClick = { onDelete(item) }) {
                                Text("Delete", color = Color.Red, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PhoneBrowserScreen(isDarkTheme: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text("Phone Local Storage", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = if (isDarkTheme) Color.White else Color.Black)
        Spacer(modifier = Modifier.height(8.dp))
        Text("Browse local documents, photos, and files to upload to KaraDAV.", fontSize = 13.sp, color = Color.Gray)
    }
}

@Composable
fun DualPanelScreen(
    pcItems: List<WebDavItem>,
    pcPath: String,
    onPcClick: (WebDavItem) -> Unit,
    isDarkTheme: Boolean
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Text("Dual-Panel Exchange", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = if (isDarkTheme) Color.White else Color.Black)
        Spacer(modifier = Modifier.height(12.dp))
        Text("PC Path: $pcPath", fontSize = 12.sp, color = Color.Gray)
        Spacer(modifier = Modifier.height(8.dp))
        LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(pcItems) { item ->
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onPcClick(item) },
                    shape = RoundedCornerShape(12.dp),
                    color = Color.White.copy(alpha = 0.08f)
                ) {
                    Text(item.name, modifier = Modifier.padding(12.dp), color = if (isDarkTheme) Color.White else Color.Black)
                }
            }
        }
    }
}

@Composable
fun NavigationButton(text: String, selected: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (selected) Color(0xFF00E5FF).copy(alpha = 0.3f) else Color.Transparent
        ),
        shape = RoundedCornerShape(16.dp)
    ) {
        Text(
            text = text,
            color = if (selected) Color(0xFF00E5FF) else Color.LightGray,
            fontWeight = FontWeight.SemiBold
        )
    }
}
