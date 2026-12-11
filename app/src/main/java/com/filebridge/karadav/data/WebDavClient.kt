package com.filebridge.karadav.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.concurrent.TimeUnit

data class WebDavItem(
    val name: String,
    val path: String,
    val isCollection: Boolean,
    val size: Long,
    val lastModified: String
)

class WebDavClient(
    private val serverUrl: String,
    private val username: String,
    private val password: String
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private fun getAuthHeader(): String {
        return Credentials.basic(username, password)
    }

    suspend fun testConnection(): Boolean = withContext(Dispatchers.IO) {
        try {
            val url = if (serverUrl.endsWith("/")) serverUrl else "$serverUrl/"
            val request = Request.Builder()
                .url(url)
                .method("PROPFIND", "<?xml version=\"1.0\" encoding=\"utf-8\" ?><d:propfind xmlns:d=\"DAV:\"><d:prop><d:resourcetype/></d:prop></d:propfind>".toRequestBody("application/xml; charset=utf-8".toMediaType()))
                .header("Authorization", getAuthHeader())
                .header("Depth", "0")
                .build()

            val response = client.newCall(request).execute()
            response.isSuccessful || response.code == 207
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    suspend fun listDirectory(path: String = "/"): List<WebDavItem> = withContext(Dispatchers.IO) {
        val cleanBase = if (serverUrl.endsWith("/")) serverUrl.dropLast(1) else serverUrl
        val cleanPath = if (path.startsWith("/")) path else "/$path"
        val url = "$cleanBase$cleanPath"

        val items = mutableListOf<WebDavItem>()
        try {
            val request = Request.Builder()
                .url(url)
                .method("PROPFIND", "<?xml version=\"1.0\" encoding=\"utf-8\" ?><d:propfind xmlns:d=\"DAV:\"><d:prop><d:resourcetype/><d:getcontentlength/><d:getlastmodified/></d:prop></d:propfind>".toRequestBody("application/xml; charset=utf-8".toMediaType()))
                .header("Authorization", getAuthHeader())
                .header("Depth", "1")
                .build()

            val response = client.newCall(request).execute()
            if (response.isSuccessful || response.code == 207) {
                val xml = response.body?.string() ?: ""
                val responses = xml.split(Regex("</d:response>|</response>"))
                for (resp in responses) {
                    if (!resp.contains("href")) continue
                    val hrefMatch = Regex("<(d:)?href>(.*?)</(d:)?href>").find(resp)
                    val href = hrefMatch?.groupValues?.get(2) ?: continue
                    
                    if (href.endsWith(cleanPath) || href.endsWith("$cleanPath/")) continue

                    val name = href.trimEnd('/').substringAfterLast('/')
                    if (name.isEmpty()) continue

                    val isCollection = resp.contains("<d:collection") || resp.contains("<collection")
                    val sizeMatch = Regex("<(d:)?getcontentlength>(.*?)</(d:)?getcontentlength>").find(resp)
                    val size = sizeMatch?.groupValues?.get(2)?.toLongOrNull() ?: 0L

                    val modMatch = Regex("<(d:)?getlastmodified>(.*?)</(d:)?getlastmodified>").find(resp)
                    val lastModified = modMatch?.groupValues?.get(2) ?: ""

                    items.add(WebDavItem(name, href, isCollection, size, lastModified))
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        items
    }

    suspend fun makeDirectory(path: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val cleanBase = if (serverUrl.endsWith("/")) serverUrl.dropLast(1) else serverUrl
            val cleanPath = if (path.startsWith("/")) path else "/$path"
            val url = "$cleanBase$cleanPath"

            val request = Request.Builder()
                .url(url)
                .method("MKCOL", null)
                .header("Authorization", getAuthHeader())
                .build()

            val response = client.newCall(request).execute()
            response.isSuccessful || response.code == 201
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    suspend fun uploadFile(remotePath: String, file: File): Boolean = withContext(Dispatchers.IO) {
        try {
            val cleanBase = if (serverUrl.endsWith("/")) serverUrl.dropLast(1) else serverUrl
            val cleanPath = if (remotePath.startsWith("/")) remotePath else "/$remotePath"
            val url = "$cleanBase$cleanPath"

            val requestBody = file.asRequestBody("application/octet-stream".toMediaType())
            val request = Request.Builder()
                .url(url)
                .put(requestBody)
                .header("Authorization", getAuthHeader())
                .build()

            val response = client.newCall(request).execute()
            response.isSuccessful || response.code == 201 || response.code == 204
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    suspend fun deleteItem(remotePath: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val cleanBase = if (serverUrl.endsWith("/")) serverUrl.dropLast(1) else serverUrl
            val cleanPath = if (remotePath.startsWith("/")) remotePath else "/$remotePath"
            val url = "$cleanBase$cleanPath"

            val request = Request.Builder()
                .url(url)
                .delete()
                .header("Authorization", getAuthHeader())
                .build()

            val response = client.newCall(request).execute()
            response.isSuccessful || response.code == 204
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }
}
