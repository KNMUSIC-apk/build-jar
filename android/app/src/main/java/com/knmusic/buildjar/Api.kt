package com.knmusic.buildjar

import android.content.ContentResolver
import android.net.Uri
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

class ApiException(message: String) : Exception(message)

data class JobSnapshot(
    val id: String,
    val status: String,
    val statusLabel: String,
    val message: String,
    val error: String,
    val jarName: String?,
    val jarSize: Long,
    val buildDuration: Double?,
    val logText: String
)

/**
 * Client gọi API build-jar bằng HttpURLConnection thuần (không thêm thư viện ngoài).
 * Mọi hàm đều là blocking — phải gọi từ luồng nền (executor), không gọi trên UI thread.
 */
object BuildJarApi {

    /** GET /api/health — true nếu máy chủ phản hồi OK. */
    fun checkHealth(baseUrl: String): Boolean {
        val conn = openGet("$baseUrl/api/health", connectTimeoutMs = 5000, readTimeoutMs = 5000)
        return try {
            conn.responseCode in 200..299 && readBody(conn).contains("\"ok\"")
        } catch (e: Exception) {
            false
        } finally {
            conn.disconnect()
        }
    }

    /** POST /api/jobs (multipart, stream thẳng từ ContentResolver, không nạp hết file vào RAM). */
    fun uploadZip(
        baseUrl: String,
        resolver: ContentResolver,
        uri: Uri,
        fileName: String
    ): String {
        val boundary = "----BuildJarBoundary" + System.currentTimeMillis()
        val conn = (URL("$baseUrl/api/jobs").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15000
            readTimeout = 300_000 // upload file lớn qua mạng chậm
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }
        try {
            val input = resolver.openInputStream(uri)
                ?: throw ApiException("Không đọc được file đã chọn.")
            val safeName = fileName
                .replace("\"", "_")
                .replace("\r", "")
                .replace("\n", "")
                .ifEmpty { "upload.zip" }

            conn.outputStream.use { out ->
                out.write("--$boundary\r\n".toByteArray(Charsets.UTF_8))
                out.write(
                    (
                        "Content-Disposition: form-data; name=\"file\"; " +
                            "filename=\"$safeName\"\r\n"
                        ).toByteArray(Charsets.UTF_8)
                )
                out.write("Content-Type: application/zip\r\n\r\n".toByteArray(Charsets.UTF_8))
                input.use { ins -> ins.copyTo(out) }
                out.write("\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))
                out.flush()
            }

            val code = conn.responseCode
            val body = readBody(conn)
            if (code !in 200..299) {
                throw ApiException(
                    extractDetail(body) ?: "Upload thất bại (mã máy chủ $code)."
                )
            }
            val id = JSONObject(body).optString("id")
            if (id.isEmpty()) throw ApiException("Máy chủ không trả về mã job.")
            return id
        } catch (e: ApiException) {
            throw e
        } catch (e: Exception) {
            throw ApiException("Lỗi kết nối khi upload: ${e.message}")
        } finally {
            conn.disconnect()
        }
    }

    /** GET /api/jobs/{id} — trạng thái + toàn bộ log hiện tại. */
    fun getJob(baseUrl: String, jobId: String): JobSnapshot {
        val conn = openGet("$baseUrl/api/jobs/$jobId", connectTimeoutMs = 10000, readTimeoutMs = 15000)
        try {
            val code = conn.responseCode
            val body = readBody(conn)
            if (code !in 200..299) {
                throw ApiException(
                    extractDetail(body) ?: "Không lấy được trạng thái job (mã $code)."
                )
            }
            val obj = JSONObject(body)
            val logs = mutableListOf<String>()
            obj.optJSONArray("log_lines")?.let { arr ->
                for (i in 0 until arr.length()) logs.add(arr.optString(i))
            }
            val jarNameRaw =
                if (obj.isNull("jar_name")) null else obj.optString("jar_name")
            val jarName = jarNameRaw?.takeIf { it.isNotEmpty() }
            val duration =
                if (obj.isNull("build_duration")) null
                else obj.optDouble("build_duration")
            return JobSnapshot(
                id = obj.optString("id", jobId),
                status = obj.optString("status"),
                statusLabel = obj.optString("status_label", obj.optString("status")),
                message = obj.optString("message"),
                error = obj.optString("error"),
                jarName = jarName,
                jarSize = obj.optLong("jar_size", 0L),
                buildDuration = duration,
                logText = logs.joinToString("\n")
            )
        } finally {
            conn.disconnect()
        }
    }

    fun jarUrl(baseUrl: String, jobId: String): String = "$baseUrl/api/jobs/$jobId/jar"

    fun logUrl(baseUrl: String, jobId: String): String = "$baseUrl/api/jobs/$jobId/log"

    private fun openGet(url: String, connectTimeoutMs: Int, readTimeoutMs: Int): HttpURLConnection {
        return (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
        }
    }

    private fun readBody(conn: HttpURLConnection): String {
        val stream = try {
            conn.inputStream
        } catch (e: Exception) {
            null
        } ?: conn.errorStream ?: return ""
        return BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
    }

    private fun extractDetail(body: String): String? {
        val detail = try {
            JSONObject(body).optString("detail")
        } catch (e: Exception) {
            return null
        }
        return if (detail.isEmpty()) null else detail
    }
}
