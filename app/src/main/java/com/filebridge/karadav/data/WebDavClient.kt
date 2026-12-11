package com.filebridge.karadav.data

import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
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
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.StringReader
import java.net.ConnectException
import java.net.InetAddress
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
import javax.net.SocketFactory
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
    private val client: OkHttpClient = buildHttpClient(allowInsecureSsl)

    private class TunedSocketFactory : SocketFactory() {
        private val delegate = getDefault()

        private fun tune(socket: Socket): Socket {
            try {
                socket.tcpNoDelay = true
                socket.sendBufferSize = 512 * 1024
                socket.receiveBufferSize = 512 * 1024
            } catch (_: Exception) {
            }
            return socket
        }

        override fun createSocket(): Socket = tune(delegate.createSocket())
        override fun createSocket(host: String?, port: Int): Socket = tune(delegate.createSocket(host, port))
        override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
            tune(delegate.createSocket(host, port, localHost, localPort))
        override fun createSocket(host: InetAddress?, port: Int): Socket = tune(delegate.createSocket(host, port))
        override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
            tune(delegate.createSocket(address, port, localAddress, localPort))
    }

    private fun buildHttpClient(allowInsecure: Boolean): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.SECONDS)
            .connectionPool(ConnectionPool(5, 5, TimeUnit.MINUTES))
            .protocols(listOf(Protocol.HTTP_1_1))
            .socketFactory(TunedSocketFactory())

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

    private fun addAuthHeader(builder: Request.Builder): Request.Builder {
        if (username.isNotBlank() || password.isNotBlank()) {
            builder.header("Authorization", Credentials.basic(username, password, StandardCharsets.UTF_8))
        }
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

    suspend fun uploadFile(
        targetDirRelPath: String,
        fileName: String,
        contentLength: Long,
        openInputStream: () -> InputStream?,
        onProgress: (bytesSent: Long, totalBytes: Long) -> Unit,
        shouldCancel: () -> Boolean = { false },
        onCallCreated: ((Call) -> Unit)? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            if (shouldCancel()) {
                return@withContext Result.failure(CancellationException("Отменено пользователем"))
            }
            val cleanDir = targetDirRelPath.trimEnd('/')
            val remoteRelPath = "$cleanDir/$fileName"
            val targetUrl = buildTargetUrl(remoteRelPath, isDirectory = false)

            val streamingBody = object : RequestBody() {
                override fun contentType() = "application/octet-stream".toMediaType()
                override fun contentLength() = contentLength
                override fun isOneShot() = true

                override fun writeTo(sink: BufferedSink) {
                    val rawStream = openInputStream() ?: throw IllegalStateException("Не удалось открыть файл для чтения")
                    BufferedInputStream(rawStream, 512 * 1024).use { input ->
                        val buffer = ByteArray(512 * 1024)
                        var totalRead = 0L
                        var lastReport = 0L
                        while (true) {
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

            val call = client.newCall(request)
            onCallCreated?.invoke(call)
            call.execute().use { response ->
                if (response.isSuccessful || response.code == 201 || response.code == 204) {
                    Result.success(Unit)
                } else {
                    Result.failure(Exception("Ошибка загрузки на ПК (HTTP ${response.code})"))
                }
            }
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
        onCallCreated: ((Call) -> Unit)? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            if (shouldCancel()) {
                return@withContext Result.failure(CancellationException("Отменено пользователем"))
            }
            val targetUrl = buildTargetUrl(item.relativePath, isDirectory = false)
            val request = addAuthHeader(
                Request.Builder()
                    .url(targetUrl)
                    .get()
            ).build()

            val call = client.newCall(request)
            onCallCreated?.invoke(call)
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(Exception("Ошибка скачивания с ПК (HTTP ${response.code})"))
                }

                val body = response.body ?: return@withContext Result.failure(Exception("Пустой ответ от сервера"))
                val total = if (body.contentLength() > 0) body.contentLength() else item.size
                val rawOut = openOutputStream() ?: return@withContext Result.failure(Exception("Не удалось создать файл на телефоне"))

                BufferedOutputStream(rawOut, 512 * 1024).use { output ->
                    BufferedInputStream(body.byteStream(), 512 * 1024).use { input ->
                        val buffer = ByteArray(512 * 1024)
                        var bytesReadTotal = 0L
                        var lastReport = 0L
                        while (true) {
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
