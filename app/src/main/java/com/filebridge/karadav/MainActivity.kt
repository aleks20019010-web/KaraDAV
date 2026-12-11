package com.filebridge.karadav

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.filebridge.karadav.ui.theme.LiquidWaveBackgroundView

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            var isDarkTheme by remember { mutableStateOf(true) }
            var currentTab by remember { mutableStateOf("home") }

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
                            color = if (isDarkTheme) Color.Black.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.6f),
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
                                    // Custom App Icon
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
                                            text = "KaraDAV WebDAV Client",
                                            color = Color.Gray,
                                            fontSize = 12.sp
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
                                    Text(if (isDarkTheme) "☀️ Light" else "🌙 Dark")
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
                            color = if (isDarkTheme) Color.Black.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.7f),
                            tonalElevation = 12.dp
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(8.dp),
                                horizontalArrangement = Arrangement.SpaceEvenly
                            ) {
                                NavigationButton("Home", currentTab == "home") { currentTab = "home" }
                                NavigationButton("Phone", currentTab == "phone") { currentTab = "phone" }
                                NavigationButton("Dual", currentTab == "dual") { currentTab = "dual" }
                                NavigationButton("PC", currentTab == "pc") { currentTab = "pc" }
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
                                .fillMaxHeight(0.85f),
                            shape = RoundedCornerShape(32.dp),
                            color = if (isDarkTheme) Color.Black.copy(alpha = 0.35f) else Color.White.copy(alpha = 0.45f),
                            tonalElevation = 4.dp
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(24.dp),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = "Active Tab: ${currentTab.uppercase()}",
                                    color = if (isDarkTheme) Color.White else Color.Black,
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    text = "FileBridge KaraDAV & Dual-Panel Engine Active",
                                    color = Color.Gray,
                                    fontSize = 14.sp
                                )
                            }
                        }
                    }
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
