package com.filebridge.karadav.ui.threed

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Immutable
data class FileTypeVisual(
    val icon: ImageVector,
    val color: Color,
    val label: String
)

private val ColorFolder = Color(0xFFFFCA28)
private val ColorImage = Color(0xFF38BDF8)
private val ColorVideo = Color(0xFFC084FC)
private val ColorAudio = Color(0xFFFB7185)
private val ColorArchive = Color(0xFFFB923C)
private val ColorApk = Color(0xFF00E676)
private val ColorPdf = Color(0xFFF87171)
private val ColorDoc = Color(0xFF60A5FA)
private val ColorSheet = Color(0xFF34D399)
private val ColorSlide = Color(0xFFFBBF24)
private val ColorCode = Color(0xFF22D3EE)
private val ColorBinary = Color(0xFF818CF8)
private val ColorGeneric = Color(0xFF94A3B8)

fun resolveFileTypeVisual(fileName: String, isDirectory: Boolean): FileTypeVisual {
    if (isDirectory) {
        return FileTypeVisual(
            icon = Icons.Default.Folder,
            color = ColorFolder,
            label = "Папка"
        )
    }

    val ext = fileName.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "svg", "raw", "dng", "tiff", "ico" ->
            FileTypeVisual(Icons.Default.Image, ColorImage, "Изображение")

        "mp4", "mkv", "avi", "mov", "webm", "m4v", "3gp", "flv", "ts", "wmv" ->
            FileTypeVisual(Icons.Default.Movie, ColorVideo, "Видео")

        "mp3", "flac", "wav", "aac", "ogg", "m4a", "opus", "wma", "mid" ->
            FileTypeVisual(Icons.Default.MusicNote, ColorAudio, "Аудио")

        "zip", "rar", "7z", "tar", "gz", "bz2", "xz", "tgz", "iso" ->
            FileTypeVisual(Icons.Default.FolderZip, ColorArchive, "Архив")

        "apk", "apks", "xapk", "aab" ->
            FileTypeVisual(Icons.Default.Android, ColorApk, "Android APK")

        "pdf" ->
            FileTypeVisual(Icons.Default.PictureAsPdf, ColorPdf, "PDF")

        "doc", "docx", "rtf", "odt", "txt", "md", "log", "epub", "fb2", "djvu" ->
            FileTypeVisual(Icons.Default.Description, ColorDoc, "Документ")

        "xls", "xlsx", "csv", "ods", "tsv" ->
            FileTypeVisual(Icons.Default.TableChart, ColorSheet, "Таблица")

        "ppt", "pptx", "odp", "key" ->
            FileTypeVisual(Icons.Default.Slideshow, ColorSlide, "Презентация")

        "kt", "kts", "java", "py", "js", "ts", "tsx", "jsx", "json", "xml", "html", "htm",
        "css", "scss", "yaml", "yml", "toml", "ini", "conf", "properties", "sql", "c", "cpp",
        "h", "hpp", "rs", "go", "php", "gradle" ->
            FileTypeVisual(Icons.Default.Code, ColorCode, "Код / Конфиг")

        "exe", "msi", "dmg", "deb", "rpm", "sh", "bat", "cmd", "ps1", "bin" ->
            FileTypeVisual(Icons.Default.Terminal, ColorBinary, "Программа")

        else ->
            FileTypeVisual(Icons.Default.InsertDriveFile, ColorGeneric, "Файл")
    }
}

@Composable
fun FileTypeIconBadge(
    fileName: String,
    isDirectory: Boolean,
    modifier: Modifier = Modifier,
    badgeSize: Dp = 36.dp,
    iconSize: Dp = 20.dp,
    cornerRadius: Dp = 11.dp
) {
    val visual = resolveFileTypeVisual(fileName, isDirectory)
    val shape = RoundedCornerShape(cornerRadius)

    Surface(
        modifier = modifier.size(badgeSize),
        shape = shape,
        color = visual.color.copy(alpha = 0.14f),
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.linearGradient(
                listOf(
                    visual.color.copy(alpha = 0.65f),
                    visual.color.copy(alpha = 0.18f)
                )
            )
        )
    ) {
        Box(
            modifier = Modifier
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = 0.10f),
                            Color.Transparent
                        )
                    )
                )
                .padding(2.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = visual.icon,
                contentDescription = visual.label,
                tint = visual.color,
                modifier = Modifier.size(iconSize)
            )
        }
    }
}
