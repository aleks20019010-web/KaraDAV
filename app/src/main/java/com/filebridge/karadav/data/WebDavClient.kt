package com.filebridge.karadav.data

import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.StringReader
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLDecoder
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class WebDavItem(
    val name: String,
    val relativePath: String,
    val isCollection: Boolean,
    val size: Long,
    val lastModified: String
)

data class ConnectionResult(
    val success: Boolean,
    val message: String
)

class WebDavClient(
    private val serverUrl: String,
    private val username: String,
    private val password: String,
    private val allowInsecureSsl: Boolean = false
) {
    private val client: OkHttpClient = buildHttpClient(allowInsecureSsl, writeTimeoutSec = 60L, readTimeoutSec = 60L)
    private val transferClient: OkHttpClient = buildHttpClient(allowInsecureSsl, writeTimeoutSec = 0L, readTimeoutSec = 120L)

    private fun buildHttpClient(
        allowInsecure: Boolean,
        writeTimeoutSec: Long,
        readTimeoutSec: Long
    ): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(readTimeoutSec, TimeUnit.SECONDS)
            .writeTimeout(writeTimeoutSec, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.SECONDS)
            .connectionPool(ConnectionPool(5, 5, TimeUnit.MINUTES))
            .protocols(listOf(Protocol.HTTP_1_1))
            .addInterceptor { chain ->
                val request = chain.request().newBuilder().removeHeader("Expect").build()
                chain.proceed(request)
            }

        if (allowInsecure) {
            try {
                val trustAllCerts = arrayOf<TrustManager>(
                    object : X509TrustManager {
                        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                        override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
                    }
                )
                val sslContext = SSLContext.getInstance("TLS")
                sslContext.init(null, trustAllCerts, SecureRandom())
                builder.sslSocketFactory(sslContext.socketFactory, trustAllCerts[0] as X509TrustManager)
                builder.hostnameVerifier { _, _ -> true }
            } catch (_: Exception) {
            }
        }
        return builder.build()
    }

    private fun authHeaderValue(): String? {
        return if (username.isNotBlank() || password.isNotBlank()) {
            Credentials.basic(username, password, StandardCharsets.UTF_8)
        } else {
            null
        }
    }

    private fun addAuthHeader(builder: Request.Builder): Request.Builder {
        authHeaderValue()?.let { builder.header("Authorization", it) }
        return builder
    }

    private fun buildTargetUrl(relativePath: String, isDirectory: Boolean): String {
        val trimmed = serverUrl.trim().trimEnd('/')
        val base = trimmed.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Некорректный URL сервера")
        val urlBuilder = base.newBuilder()
        val segments = relativePath.trim('/').split('/').filter { it.isNotEmpty() }
        for (seg in segments) {
            urlBuilder.addPathSegment(seg)
        }
        var url = urlBuilder.build().toString()
        if (isDirectory && !url.endsWith("/")) {
            url += "/"
        }
        return url
    }

    private fun decodeSafe(value: String): String {
        return try {
            URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
        } catch (_: Exception) {
            value
        }
    }

    private fun extractRelativePath(rawHref: String): String {
        val base = serverUrl.trim().trimEnd('/').toHttpUrlOrNull()
        val basePath = base?.encodedPath?.let { decodeSafe(it) }?.trimEnd('/') ?: ""

        val rawPath = if (rawHref.startsWith("http://", ignoreCase = true) || rawHref.startsWith("https://", ignoreCase = true)) {
            try {
                URI(rawHref).rawPath ?: rawHref
            } catch (_: Exception) {
                rawHref
            }
        } else {
            rawHref
        }

        val decodedPath = decodeSafe(rawPath).let { if (it.startsWith("/")) it else "/$it" }
        val withoutBase = if (basePath.isNotEmpty() && decodedPath.startsWith(basePath, ignoreCase = false)) {
            decodedPath.substring(basePath.length)
        } else {
            decodedPath
        }
        val normalized = if (withoutBase.isEmpty()) "/" else if (withoutBase.startsWith("/")) withoutBase else "/$withoutBase"
        return normalized
    }

    private fun mapError(e: Exception): String {
        return when (e) {
            is CancellationException -> e.message ?: "Отменено пользователем"
            is IllegalArgumentException -> e.message ?: "Некорректный адрес сервера"
            is UnknownHostException -> "Сервер не найден. Проверьте IP-адрес или имя хоста"
            is ConnectException -> "Не удалось подключиться к ПК. Проверьте, запущен ли KaraDAV и совпадает ли порт"
            is SocketTimeoutException -> "Превышено время ожидания ответа от сервера"
            is SSLException -> "Ошибка SSL-сертификата. Включите опцию самоподписанного HTTPS"
            is IOException -> if (e.message?.contains("Canceled", ignoreCase = true) == true) {
                "Отменено пользователем"
            } else {
                e.localizedMessage ?: "Ошибка сети"
            }
            else -> e.localizedMessage ?: "Ошибка сети"
        }
    }

    suspend fun testConnection(startFolder: String = "/"): ConnectionResult = withContext(Dispatchers.IO) {
        try {
            val targetUrl = buildTargetUrl(startFolder, isDirectory = true)
            val propfindXml = """<?xml version="1.0" encoding="utf-8" ?>
                <d:propfind xmlns:d="DAV:">
                    <d:prop><d:resourcetype/></d:prop>
                </d:propfind>""".trimIndent()

            val request = addAuthHeader(
                Request.Builder()
                    .url(targetUrl)
                    .method("PROPFIND", propfindXml.toRequestBody("application/xml; charset=utf-8".toMediaType()))
                    .header("Depth", "0")
            ).build()

            client.newCall(request).execute().use { response ->
                when {
                    response.isSuccessful || response.code == 207 -> {
                        ConnectionResult(true, "Подключено к KaraDAV")
                    }
                    response.code == 401 || response.code == 403 -> {
                        ConnectionResult(false, "Ошибка входа (HTTP ${response.code}): неверный логин или пароль")
                    }
                    response.code == 404 -> {
                        ConnectionResult(false, "Путь не найден (HTTP 404): проверьте URL и папку")
                    }
                    response.code == 405 || response.code == 501 -> {
                        // Fallback check with Depth 1 or OPTIONS
                        val optReq = addAuthHeader(Request.Builder().url(targetUrl).method("OPTIONS", null)).build()
                        client.newCall(optReq).execute().use { optResp ->
                            if (optResp.isSuccessful) {
                                ConnectionResult(true, "Подключено к KaraDAV")
                            } else {
                                ConnectionResult(false, "Сервер отклонил запрос (HTTP ${response.code})")
                            }
                        }
                    }
                    else -> {
                        ConnectionResult(false, "Ошибка сервера: HTTP ${response.code}")
                    }
                }
            }
        } catch (e: Exception) {
            ConnectionResult(false, mapError(e))
        }
    }

    suspend fun listDirectory(relativePath: String = "/"): Result<List<WebDavItem>> = withContext(Dispatchers.IO) {
        try {
            val targetUrl = buildTargetUrl(relativePath, isDirectory = true)
            val propfindXml = """<?xml version="1.0" encoding="utf-8" ?>
                <d:propfind xmlns:d="DAV:">
                    <d:prop>
                        <d:resourcetype/>
                        <d:getcontentlength/>
                        <d:getlastmodified/>
                    </d:prop>
                </d:propfind>""".trimIndent()

            val request = addAuthHeader(
                Request.Builder()
                    .url(targetUrl)
                    .method("PROPFIND", propfindXml.toRequestBody("application/xml; charset=utf-8".toMediaType()))
                    .header("Depth", "1")
            ).build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful && response.code != 207) {
                    val msg = when (response.code) {
                        401, 403 -> "Ошибка авторизации (HTTP ${response.code})"
                        404 -> "Папка не найдена (HTTP 404)"
                        else -> "Ошибка сервера: HTTP ${response.code}"
                    }
                    return@withContext Result.failure(Exception(msg))
                }

                val xml = response.body?.string() ?: ""
                val items = parsePropfindXml(xml, relativePath)
                Result.success(items.sortedWith(compareBy<WebDavItem> { !it.isCollection }.thenBy { it.name.lowercase() }))
            }
        } catch (e: Exception) {
            Result.failure(Exception(mapError(e)))
        }
    }

    private fun parsePropfindXml(xmlText: String, currentRelPath: String): List<WebDavItem> {
        val result = mutableListOf<WebDavItem>()
        val normalizedCurrent = currentRelPath.trimEnd('/').ifEmpty { "/" }

        try {
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            parser.setInput(StringReader(xmlText))

            var inResponse = false
            var currentTag = ""
            var href = ""
            var isCollection = false
            var size = 0L
            var lastModified = ""
            var inResourceType = false

            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                val tagName = parser.name?.lowercase() ?: ""
                when (eventType) {
                    XmlPullParser.START_TAG -> {
                        currentTag = tagName
                        when (tagName) {
                            "response" -> {
                                inResponse = true
                                href = ""
                                isCollection = false
                                size = 0L
                                lastModified = ""
                            }
                            "resourcetype" -> if (inResponse) inResourceType = true
                            "collection" -> if (inResponse && inResourceType) isCollection = true
                        }
                    }
                    XmlPullParser.TEXT -> {
                        if (inResponse) {
                            val text = parser.text?.trim() ?: ""
                            if (text.isNotEmpty()) {
                                when (currentTag) {
                                    "href" -> href += text
                                    "getcontentlength" -> size = text.toLongOrNull() ?: size
                                    "getlastmodified" -> lastModified = text
                                }
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        if (tagName == "resourcetype") {
                            inResourceType = false
                        } else if (tagName == "response" && inResponse) {
                            inResponse = false
                            if (href.isNotBlank()) {
                                val itemRelPath = extractRelativePath(href)
                                val normalizedItem = itemRelPath.trimEnd('/').ifEmpty { "/" }
                                if (normalizedItem != normalizedCurrent) {
                                    val name = normalizedItem.substringAfterLast('/')
                                    if (name.isNotEmpty()) {
                                        result.add(
                                            WebDavItem(
                                                name = name,
                                                relativePath = if (isCollection && !itemRelPath.endsWith("/")) "$itemRelPath/" else itemRelPath,
                                                isCollection = isCollection,
                                                size = size,
                                                lastModified = lastModified
                                            )
                                        )
                                    }
                                }
                            }
                        }
                        currentTag = ""
                    }
                }
                eventType = parser.next()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return result
    }

    suspend fun makeDirectory(parentRelPath: String, folderName: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val cleanParent = parentRelPath.trimEnd('/')
            val newRelPath = "$cleanParent/${folderName.trim()}"
            val targetUrl = buildTargetUrl(newRelPath, isDirectory = true)

            val request = addAuthHeader(
                Request.Builder()
                    .url(targetUrl)
                    .method("MKCOL", ByteArray(0).toRequestBody(null))
            ).build()

            client.newCall(request).execute().use { response ->
                if (response.isSuccessful || response.code == 201) {
                    Result.success(Unit)
                } else {
                    Result.failure(Exception("Не удалось создать папку (HTTP ${response.code})"))
                }
            }
        } catch (e: Exception) {
            Result.failure(Exception(mapError(e)))
        }
    }

    suspend fun renameItem(item: WebDavItem, newName: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val sourceUrl = buildTargetUrl(item.relativePath, isDirectory = item.isCollection)
            val parentRel = item.relativePath.trimEnd('/').substringBeforeLast('/', "")
            val destRel = "$parentRel/${newName.trim()}"
            val destUrl = buildTargetUrl(destRel, isDirectory = item.isCollection)

            val request = addAuthHeader(
                Request.Builder()
                    .url(sourceUrl)
                    .method("MOVE", ByteArray(0).toRequestBody(null))
                    .header("Destination", destUrl)
                    .header("Overwrite", "F")
            ).build()

            client.newCall(request).execute().use { response ->
                if (response.isSuccessful || response.code == 201 || response.code == 204) {
                    Result.success(Unit)
                } else {
                    Result.failure(Exception("Ошибка переименования (HTTP ${response.code})"))
                }
            }
        } catch (e: Exception) {
            Result.failure(Exception(mapError(e)))
        }
    }

    suspend fun moveItem(item: WebDavItem, destDirRelPath: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val cleanSource = item.relativePath.trimEnd('/').ifEmpty { "/" }
            val cleanDestDir = destDirRelPath.trimEnd('/').ifEmpty { "/" }
            val currentParent = cleanSource.substringBeforeLast('/', "").ifEmpty { "/" }
            if (cleanDestDir == currentParent) {
                return@withContext Result.success(Unit)
            }
            if (item.isCollection && (cleanDestDir == cleanSource || cleanDestDir.startsWith("$cleanSource/"))) {
                return@withContext Result.failure(Exception("Нельзя переместить папку внутрь самой себя"))
            }

            val sourceUrl = buildTargetUrl(item.relativePath, isDirectory = item.isCollection)
            val destRel = if (cleanDestDir == "/") "/${item.name}" else "$cleanDestDir/${item.name}"
            val destUrl = buildTargetUrl(destRel, isDirectory = item.isCollection)

            val request = addAuthHeader(
                Request.Builder()
                    .url(sourceUrl)
                    .method("MOVE", ByteArray(0).toRequestBody(null))
                    .header("Destination", destUrl)
                    .header("Overwrite", "F")
            ).build()

            client.newCall(request).execute().use { response ->
                if (response.isSuccessful || response.code == 201 || response.code == 204) {
                    Result.success(Unit)
                } else {
                    Result.failure(Exception("Ошибка перемещения (HTTP ${response.code})"))
                }
            }
        } catch (e: Exception) {
            Result.failure(Exception(mapError(e)))
        }
    }

    suspend fun deleteItem(item: WebDavItem): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val targetUrl = buildTargetUrl(item.relativePath, isDirectory = item.isCollection)
            val request = addAuthHeader(
                Request.Builder()
                    .url(targetUrl)
                    .delete()
            ).build()

            client.newCall(request).execute().use { response ->
                if (response.isSuccessful || response.code == 204 || response.code == 200) {
                    Result.success(Unit)
                } else {
                    Result.failure(Exception("Не удалось удалить (HTTP ${response.code})"))
                }
            }
        } catch (e: Exception) {
            Result.failure(Exception(mapError(e)))
        }
    }

    private data class RawHttpResponseHeaders(
        val statusCode: Int,
        val headers: Map<String, String>
    )

    private fun readHttpStatusAndHeaders(input: InputStream): RawHttpResponseHeaders {
        while (true) {
            val headerBuf = ByteArrayOutputStream(1024)
            var prev3 = -1
            var prev2 = -1
            var prev1 = -1
            while (true) {
                val b = input.read()
                if (b == -1) {
                    throw IOException("Сервер закрыл соединение до отправки HTTP-заголовков")
                }
                headerBuf.write(b)
                if (headerBuf.size() > 64 * 1024) {
                    throw IOException("Слишком большой HTTP-заголовок ответа")
                }
                if (prev3 == '\r'.code && prev2 == '\n'.code && prev1 == '\r'.code && b == '\n'.code) {
                    break
                }
                if (prev1 == '\n'.code && b == '\n'.code) {
                    break
                }
                prev3 = prev2
                prev2 = prev1
                prev1 = b
            }

            val headerText = headerBuf.toString(StandardCharsets.ISO_8859_1.name())
            val lines = headerText.split("\r\n", "\n").filter { it.isNotEmpty() }
            if (lines.isEmpty()) {
                throw IOException("Пустой HTTP-ответ от сервера")
            }

            val statusParts = lines[0].trim().split(' ', limit = 3)
            val statusCode = statusParts.getOrNull(1)?.toIntOrNull()
                ?: throw IOException("Некорректный HTTP-статус: ${lines[0]}")

            if (statusCode in 100..199) {
                continue
            }

            val headersMap = HashMap<String, String>()
            for (i in 1 until lines.size) {
                val line = lines[i]
                val colonIdx = line.indexOf(':')
                if (colonIdx > 0) {
                    val key = line.substring(0, colonIdx).trim().lowercase()
                    val value = line.substring(colonIdx + 1).trim()
                    headersMap[key] = value
                }
            }
            return RawHttpResponseHeaders(statusCode, headersMap)
        }
    }

    private fun buildRawHostHeader(host: String, port: Int): String {
        val formattedHost = if (host.contains(":")) "[$host]" else host
        return if (port == 80) formattedHost else "$formattedHost:$port"
    }

    private fun waitWhilePaused(
        isPaused: () -> Boolean,
        shouldCancel: () -> Boolean,
        onPauseChanged: (Boolean) -> Unit,
        onBeforePauseWait: (() -> Unit)? = null
    ): Boolean {
        if (!isPaused()) return false
        try {
            onBeforePauseWait?.invoke()
        } catch (_: Exception) {
        }
        onPauseChanged(true)
        while (isPaused() && !shouldCancel()) {
            try {
                Thread.sleep(200L)
            } catch (_: InterruptedException) {
                break
            }
        }
        if (!shouldCancel()) {
            onPauseChanged(false)
        }
        return true
    }

    private fun uploadViaRawHttpSocket(
        targetUrl: String,
        contentLength: Long,
        openInputStream: () -> InputStream?,
        onProgress: (bytesSent: Long, totalBytes: Long) -> Unit,
        shouldCancel: () -> Boolean,
        isPaused: () -> Boolean,
        onPauseChanged: (Boolean) -> Unit,
        onCancelReady: ((() -> Unit) -> Unit)?,
        hadPausedFlag: BooleanArray
    ): Result<Unit>? {
        val httpUrl = targetUrl.toHttpUrlOrNull() ?: return null
        if (!httpUrl.scheme.equals("http", ignoreCase = true) || contentLength < 0L) {
            return null
        }

        val chunkSize = 512 * 1024
        val socket = Socket()
        onCancelReady?.invoke {
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }

        try {
            socket.soTimeout = 60_000
            socket.connect(InetSocketAddress(httpUrl.host, httpUrl.port), 15_000)

            val query = httpUrl.encodedQuery
            val requestTarget = if (query.isNullOrEmpty()) httpUrl.encodedPath else "${httpUrl.encodedPath}?$query"
            val hostHeader = buildRawHostHeader(httpUrl.host, httpUrl.port)
            val headerBuilder = StringBuilder(256)
                .append("PUT ").append(requestTarget).append(" HTTP/1.1\r\n")
                .append("Host: ").append(hostHeader).append("\r\n")
            authHeaderValue()?.let { auth ->
                headerBuilder.append("Authorization: ").append(auth).append("\r\n")
            }
            headerBuilder
                .append("Content-Type: application/octet-stream\r\n")
                .append("Content-Length: ").append(contentLength).append("\r\n")
                .append("Connection: close\r\n")
                .append("\r\n")

            val bufferedOut = BufferedOutputStream(socket.getOutputStream(), chunkSize)
            bufferedOut.write(headerBuilder.toString().toByteArray(StandardCharsets.ISO_8859_1))

            val rawStream = openInputStream()
                ?: throw IllegalStateException("Не удалось открыть файл для чтения")
            var totalSent = 0L
            rawStream.use { input ->
                val buffer = ByteArray(chunkSize)
                var lastReport = 0L
                while (true) {
                    if (waitWhilePaused(isPaused, shouldCancel, onPauseChanged) { bufferedOut.flush() }) {
                        hadPausedFlag[0] = true
                    }
                    if (shouldCancel()) {
                        throw CancellationException("Отменено пользователем")
                    }
                    val read = input.read(buffer)
                    if (read == -1) break
                    if (waitWhilePaused(isPaused, shouldCancel, onPauseChanged) { bufferedOut.flush() }) {
                        hadPausedFlag[0] = true
                    }
                    if (shouldCancel()) {
                        throw CancellationException("Отменено пользователем")
                    }
                    bufferedOut.write(buffer, 0, read)
                    totalSent += read
                    val now = System.currentTimeMillis()
                    if (now - lastReport >= 200L || totalSent == contentLength) {
                        lastReport = now
                        onProgress(totalSent, contentLength)
                    }
                }
            }
            if (totalSent < contentLength) {
                throw IOException("Неожиданный конец файла ($totalSent из $contentLength Б)")
            }
            bufferedOut.flush()
            onProgress(totalSent, contentLength)

            val resp = readHttpStatusAndHeaders(socket.getInputStream())
            return when {
                resp.statusCode in 200..299 -> Result.success(Unit)
                resp.statusCode == 401 || resp.statusCode in 300..399 -> null
                else -> Result.failure(Exception("Ошибка загрузки на ПК (HTTP ${resp.statusCode})"))
            }
        } finally {
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun openRawDownloadConnection(
        host: String,
        port: Int,
        requestTarget: String,
        rangeStart: Long?,
        socketRef: AtomicReference<Socket?>
    ): Pair<InputStream, RawHttpResponseHeaders> {
        val socket = Socket()
        socketRef.getAndSet(socket)?.let { old ->
            try {
                old.close()
            } catch (_: Exception) {
            }
        }
        socket.soTimeout = 60_000
        socket.connect(InetSocketAddress(host, port), 15_000)

        val hostHeader = buildRawHostHeader(host, port)
        val headerBuilder = StringBuilder(256)
            .append("GET ").append(requestTarget).append(" HTTP/1.1\r\n")
            .append("Host: ").append(hostHeader).append("\r\n")
        authHeaderValue()?.let { auth ->
            headerBuilder.append("Authorization: ").append(auth).append("\r\n")
        }
        if (rangeStart != null && rangeStart > 0L) {
            headerBuilder.append("Range: bytes=").append(rangeStart).append("-\r\n")
        }
        headerBuilder
            .append("Connection: close\r\n")
            .append("\r\n")

        val socketOut = socket.getOutputStream()
        socketOut.write(headerBuilder.toString().toByteArray(StandardCharsets.ISO_8859_1))
        socketOut.flush()

        val socketIn = socket.getInputStream()
        val resp = readHttpStatusAndHeaders(socketIn)
        return socketIn to resp
    }

    private fun downloadViaRawHttpSocket(
        item: WebDavItem,
        targetUrl: String,
        openOutputStream: () -> OutputStream?,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit,
        shouldCancel: () -> Boolean,
        isPaused: () -> Boolean,
        onPauseChanged: (Boolean) -> Unit,
        onCancelReady: ((() -> Unit) -> Unit)?
    ): Result<Unit>? {
        val httpUrl = targetUrl.toHttpUrlOrNull() ?: return null
        if (!httpUrl.scheme.equals("http", ignoreCase = true)) {
            return null
        }

        val chunkSize = 512 * 1024
        val socketRef = AtomicReference<Socket?>(null)
        onCancelReady?.invoke {
            try {
                socketRef.get()?.close()
            } catch (_: Exception) {
            }
        }

        val query = httpUrl.encodedQuery
        val requestTarget = if (query.isNullOrEmpty()) httpUrl.encodedPath else "${httpUrl.encodedPath}?$query"

        try {
            var (socketIn, resp) = openRawDownloadConnection(
                host = httpUrl.host,
                port = httpUrl.port,
                requestTarget = requestTarget,
                rangeStart = null,
                socketRef = socketRef
            )
            val isChunked = resp.headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true
            if (resp.statusCode == 401 || resp.statusCode in 300..399 || isChunked) {
                return null
            }
            if (resp.statusCode !in 200..299) {
                return Result.failure(Exception("Ошибка скачивания с ПК (HTTP ${resp.statusCode})"))
            }

            val contentLength = resp.headers["content-length"]?.toLongOrNull() ?: -1L
            val total = if (contentLength > 0L) contentLength else item.size
            val rawOut = openOutputStream()
                ?: return Result.failure(Exception("Не удалось создать файл на телефоне"))

            BufferedOutputStream(rawOut, chunkSize).use { output ->
                val buffer = ByteArray(chunkSize)
                var bytesReadTotal = 0L
                var lastReport = 0L
                var hadPaused = false
                while (true) {
                    if (waitWhilePaused(isPaused, shouldCancel, onPauseChanged) { output.flush() }) {
                        hadPaused = true
                    }
                    if (shouldCancel()) {
                        throw CancellationException("Отменено пользователем")
                    }
                    val maxToRead = if (contentLength >= 0L) {
                        val remaining = contentLength - bytesReadTotal
                        if (remaining <= 0L) break
                        remaining.coerceAtMost(buffer.size.toLong()).toInt()
                    } else {
                        buffer.size
                    }

                    var read = -1
                    var reconnectNeeded = false
                    try {
                        read = socketIn.read(buffer, 0, maxToRead)
                        if (read == -1 && hadPaused && contentLength >= 0L && bytesReadTotal < contentLength) {
                            reconnectNeeded = true
                        }
                    } catch (io: IOException) {
                        if (hadPaused && !shouldCancel() && bytesReadTotal > 0L) {
                            reconnectNeeded = true
                        } else {
                            throw io
                        }
                    }

                    if (reconnectNeeded) {
                        if (waitWhilePaused(isPaused, shouldCancel, onPauseChanged) { output.flush() }) {
                            hadPaused = true
                        }
                        if (shouldCancel()) {
                            throw CancellationException("Отменено пользователем")
                        }
                        val (newIn, newResp) = openRawDownloadConnection(
                            host = httpUrl.host,
                            port = httpUrl.port,
                            requestTarget = requestTarget,
                            rangeStart = bytesReadTotal,
                            socketRef = socketRef
                        )
                        socketIn = newIn
                        when (newResp.statusCode) {
                            206 -> {
                                hadPaused = false
                                continue
                            }
                            200 -> {
                                // Server ignored Range; skip already downloaded bytes cleanly
                                var toSkip = bytesReadTotal
                                while (toSkip > 0L) {
                                    if (shouldCancel()) throw CancellationException("Отменено пользователем")
                                    val skipChunk = toSkip.coerceAtMost(buffer.size.toLong()).toInt()
                                    val skipped = socketIn.read(buffer, 0, skipChunk)
                                    if (skipped == -1) {
                                        throw IOException("Соединение прервано при возобновлении загрузки")
                                    }
                                    toSkip -= skipped
                                }
                                hadPaused = false
                                continue
                            }
                            else -> throw IOException("Не удалось возобновить загрузку (HTTP ${newResp.statusCode})")
                        }
                    }

                    if (read == -1) break
                    hadPaused = false
                    output.write(buffer, 0, read)
                    bytesReadTotal += read
                    val now = System.currentTimeMillis()
                    if (now - lastReport >= 200L || (total > 0L && bytesReadTotal >= total)) {
                        lastReport = now
                        onProgress(bytesReadTotal, total)
                    }
                }
                if (contentLength >= 0L && bytesReadTotal < contentLength) {
                    throw IOException("Соединение прервано до окончания загрузки ($bytesReadTotal из $contentLength Б)")
                }
                output.flush()
                onProgress(bytesReadTotal, total)
            }
            return Result.success(Unit)
        } finally {
            try {
                socketRef.get()?.close()
            } catch (_: Exception) {
            }
        }
    }

    suspend fun uploadFile(
        targetDirRelPath: String,
        fileName: String,
        contentLength: Long,
        openInputStream: () -> InputStream?,
        onProgress: (bytesSent: Long, totalBytes: Long) -> Unit,
        shouldCancel: () -> Boolean = { false },
        isPaused: () -> Boolean = { false },
        onPauseChanged: (Boolean) -> Unit = {},
        onCancelReady: ((() -> Unit) -> Unit)? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            waitWhilePaused(isPaused, shouldCancel, onPauseChanged)
            if (shouldCancel()) {
                return@withContext Result.failure(CancellationException("Отменено пользователем"))
            }
            val cleanDir = targetDirRelPath.trimEnd('/')
            val remoteRelPath = "$cleanDir/$fileName"
            val targetUrl = buildTargetUrl(remoteRelPath, isDirectory = false)

            for (attempt in 0..2) {
                waitWhilePaused(isPaused, shouldCancel, onPauseChanged)
                if (shouldCancel()) {
                    return@withContext Result.failure(CancellationException("Отменено пользователем"))
                }
                val hadPausedFlag = booleanArrayOf(false)
                try {
                    val rawResult = uploadViaRawHttpSocket(
                        targetUrl = targetUrl,
                        contentLength = contentLength,
                        openInputStream = openInputStream,
                        onProgress = onProgress,
                        shouldCancel = shouldCancel,
                        isPaused = isPaused,
                        onPauseChanged = onPauseChanged,
                        onCancelReady = onCancelReady,
                        hadPausedFlag = hadPausedFlag
                    )
                    if (rawResult != null) {
                        return@withContext rawResult
                    }
                    break
                } catch (io: IOException) {
                    if (hadPausedFlag[0] && !shouldCancel() && attempt < 2) {
                        onProgress(0L, contentLength)
                        continue
                    }
                    throw io
                }
            }

            if (shouldCancel()) {
                return@withContext Result.failure(CancellationException("Отменено пользователем"))
            }

            for (attempt in 0..2) {
                waitWhilePaused(isPaused, shouldCancel, onPauseChanged)
                if (shouldCancel()) {
                    return@withContext Result.failure(CancellationException("Отменено пользователем"))
                }
                val hadPausedFlag = booleanArrayOf(false)
                val streamingBody = object : RequestBody() {
                    override fun contentType() = "application/octet-stream".toMediaType()
                    override fun contentLength() = contentLength
                    override fun isOneShot() = true

                    override fun writeTo(sink: BufferedSink) {
                        val rawStream = openInputStream() ?: throw IllegalStateException("Не удалось открыть файл для чтения")
                        rawStream.use { input ->
                            val buffer = ByteArray(512 * 1024)
                            var totalRead = 0L
                            var lastReport = 0L
                            while (true) {
                                if (waitWhilePaused(isPaused, shouldCancel, onPauseChanged) { sink.flush() }) {
                                    hadPausedFlag[0] = true
                                }
                                if (shouldCancel()) {
                                    throw CancellationException("Отменено пользователем")
                                }
                                val read = input.read(buffer)
                                if (read == -1) break
                                sink.write(buffer, 0, read)
                                totalRead += read
                                val now = System.currentTimeMillis()
                                if (now - lastReport >= 200L || totalRead == contentLength) {
                                    lastReport = now
                                    onProgress(totalRead, contentLength)
                                }
                            }
                            sink.flush()
                            onProgress(totalRead, contentLength)
                        }
                    }
                }

                val request = addAuthHeader(
                    Request.Builder()
                        .url(targetUrl)
                        .put(streamingBody)
                ).build()

                val call = transferClient.newCall(request)
                onCancelReady?.invoke { call.cancel() }
                try {
                    call.execute().use { response ->
                        if (response.isSuccessful || response.code == 201 || response.code == 204) {
                            return@withContext Result.success(Unit)
                        } else {
                            return@withContext Result.failure(Exception("Ошибка загрузки на ПК (HTTP ${response.code})"))
                        }
                    }
                } catch (io: IOException) {
                    if (hadPausedFlag[0] && !shouldCancel() && attempt < 2) {
                        onProgress(0L, contentLength)
                        continue
                    }
                    throw io
                }
            }
            Result.failure(Exception("Не удалось завершить выгрузку после паузы"))
        } catch (e: Exception) {
            if (shouldCancel() && e !is CancellationException) {
                Result.failure(CancellationException("Отменено пользователем"))
            } else {
                Result.failure(if (e is CancellationException) e else Exception(mapError(e)))
            }
        }
    }

    suspend fun downloadFile(
        item: WebDavItem,
        openOutputStream: () -> OutputStream?,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit,
        shouldCancel: () -> Boolean = { false },
        isPaused: () -> Boolean = { false },
        onPauseChanged: (Boolean) -> Unit = {},
        onCancelReady: ((() -> Unit) -> Unit)? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            waitWhilePaused(isPaused, shouldCancel, onPauseChanged)
            if (shouldCancel()) {
                return@withContext Result.failure(CancellationException("Отменено пользователем"))
            }
            val targetUrl = buildTargetUrl(item.relativePath, isDirectory = false)

            downloadViaRawHttpSocket(
                item = item,
                targetUrl = targetUrl,
                openOutputStream = openOutputStream,
                onProgress = onProgress,
                shouldCancel = shouldCancel,
                isPaused = isPaused,
                onPauseChanged = onPauseChanged,
                onCancelReady = onCancelReady
            )?.let { rawResult ->
                return@withContext rawResult
            }

            if (shouldCancel()) {
                return@withContext Result.failure(CancellationException("Отменено пользователем"))
            }

            val request = addAuthHeader(
                Request.Builder()
                    .url(targetUrl)
                    .get()
            ).build()

            val call = transferClient.newCall(request)
            onCancelReady?.invoke { call.cancel() }
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(Exception("Ошибка скачивания с ПК (HTTP ${response.code})"))
                }

                val body = response.body ?: return@withContext Result.failure(Exception("Пустой ответ от сервера"))
                val total = if (body.contentLength() > 0) body.contentLength() else item.size
                val rawOut = openOutputStream() ?: return@withContext Result.failure(Exception("Не удалось создать файл на телефоне"))

                BufferedOutputStream(rawOut, 512 * 1024).use { output ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(512 * 1024)
                        var bytesReadTotal = 0L
                        var lastReport = 0L
                        while (true) {
                            waitWhilePaused(isPaused, shouldCancel, onPauseChanged) { output.flush() }
                            if (shouldCancel()) {
                                throw CancellationException("Отменено пользователем")
                            }
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            bytesReadTotal += read
                            val now = System.currentTimeMillis()
                            if (now - lastReport >= 200L || (total > 0 && bytesReadTotal >= total)) {
                                lastReport = now
                                onProgress(bytesReadTotal, total)
                            }
                        }
                        output.flush()
                        onProgress(bytesReadTotal, total)
                    }
                }
                Result.success(Unit)
            }
        } catch (e: Exception) {
            if (shouldCancel() && e !is CancellationException) {
                Result.failure(CancellationException("Отменено пользователем"))
            } else {
                Result.failure(if (e is CancellationException) e else Exception(mapError(e)))
            }
        }
    }
}
