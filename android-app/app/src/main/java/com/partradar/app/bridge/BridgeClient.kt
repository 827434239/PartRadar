package com.partradar.app.bridge

import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

data class BridgeStatusResponse(
    val ok: Boolean = false,
    val bridgeVersion: String = "",
    val hostIp: String = "",
    val port: Int = 18920,
    val edaConnected: Boolean = false,
    val edaVersion: String = "",
    val projectName: String = "",
    val pcbName: String = "",
    val componentCount: Int = 0,
    val bomGroupCount: Int = 0,
    val error: String? = null
)

data class BomItemDto(
    val groupKey: String = "",
    val supplierId: String = "",
    val manufacturerId: String = "",
    val value: String = "",
    val footprint: String = "",
    val requiredQty: Int = 0,
    val designators: List<String> = emptyList(),
    val topDesignators: List<String> = emptyList(),
    val bottomDesignators: List<String> = emptyList()
)

data class BomResponse(
    val ok: Boolean = false,
    val cached: Boolean = false,
    val projectName: String = "",
    val pcbName: String = "",
    val totalComponents: Int = 0,
    val bom: List<BomItemDto> = emptyList(),
    val error: String? = null
)

data class HighlightRequest(
    val supplierId: String = "",
    val manufacturerId: String = "",
    val value: String = "",
    val footprint: String = "",
    val designators: List<String> = emptyList(),
    val zoom: Boolean = true
)

data class HighlightResponse(
    val ok: Boolean = false,
    val supplierId: String = "",
    val manufacturerId: String = "",
    val matchedCount: Int = 0,
    val designators: List<String> = emptyList(),
    val topDesignators: List<String> = emptyList(),
    val bottomDesignators: List<String> = emptyList(),
    val message: String = "",
    val error: String? = null
)

class BridgeClient {
    private val gson = Gson()

    suspend fun getStatus(baseUrl: String): Result<BridgeStatusResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val text = request("GET", "${baseUrl.trimEnd('/')}/api/status", null, 3500)
            gson.fromJson(text, BridgeStatusResponse::class.java)
        }
    }

    suspend fun fetchBom(baseUrl: String): Result<BomResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val text = request("GET", "${baseUrl.trimEnd('/')}/api/bom", null, 6000)
            val parsed = gson.fromJson(text, BomResponse::class.java)
            if (!parsed.ok && !parsed.error.isNullOrBlank()) {
                throw IllegalStateException(parsed.error)
            }
            parsed
        }
    }

    suspend fun highlight(baseUrl: String, req: HighlightRequest): Result<HighlightResponse> =
        withContext(Dispatchers.IO) {
            runCatching {
                val text = request("POST", "${baseUrl.trimEnd('/')}/api/highlight", gson.toJson(req), 5500)
                val parsed = gson.fromJson(text, HighlightResponse::class.java)
                if (!parsed.ok && !parsed.error.isNullOrBlank()) {
                    throw IllegalStateException(parsed.error)
                }
                parsed
            }
        }

    suspend fun clearHighlight(baseUrl: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            request("POST", "${baseUrl.trimEnd('/')}/api/clear-highlight", "{}", 3500)
            Unit
        }
    }

    private fun request(method: String, urlStr: String, jsonBody: String?, timeoutMs: Int): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            setRequestProperty("Accept", "application/json")
            if (jsonBody != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (jsonBody != null) {
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(jsonBody)
                    writer.flush()
                }
            }
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            val body = if (stream != null) {
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            } else {
                ""
            }
            if (conn.responseCode !in 200..299 && body.isBlank()) {
                throw IllegalStateException("HTTP ${conn.responseCode}")
            }
            return body
        } finally {
            conn.disconnect()
        }
    }
}
