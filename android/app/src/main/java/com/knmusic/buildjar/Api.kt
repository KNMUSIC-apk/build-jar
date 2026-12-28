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

/** Tóm tắt 1 job trong danh sách lịch sử (GET /api/jobs). */
data class JobSummary(
    val id: String,
    val fileName: String,
    val status: String,
    val statusLabel: String,
    val buildType: String?,
    val jarName: String?,
    val jarSize: Long,
    val buildDuration: Double?,
    val createdAt: Double?,
    val finishedAt: Double?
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

    /**
     * POST /api/jobs (multipart, stream thẳng từ ContentResolver, không nạp hết file vào RAM).
     *
     * @param onProgress gọi với số byte đã gửi (chỉ khi [totalBytes] > 0 mới tính % bên UI);
     *        gọi từ luồng nền — UI hãy tự chuyển về main thread.
     */
    fun uploadZip(
        baseUrl: String,
        resolver: ContentResolver,
        uri: Uri,
        fileName: String,
        onProgress: ((Long) -> Unit)? = null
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
                input.use { ins ->
                    val buffer = ByteArray(64 * 1024)
                    var sent = 0L
                    while (true) {
                        val n = ins.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        sent += n
                        onProgress?.invoke(sent)
                    }
                }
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

    /** GET /api/jobs — danh sách job gần đây (tóm tắt, không kèm log). */
    fun listJobs(baseUrl: String): List<JobSummary> {
        val conn = openGet("$baseUrl/api/jobs?limit=20", connectTimeoutMs = 10000, readTimeoutMs = 15000)
        try {
            val code = conn.responseCode
            val body = readBody(conn)
            if (code !in 200..299) {
                throw ApiException(
                    extractDetail(body) ?: "Không lấy được lịch sử build (mã $code)."
                )
            }
            val arr = org.json.JSONArray(body)
            val result = mutableListOf<JobSummary>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                fun optStr(key: String): String? =
                    if (obj.isNull(key)) null else obj.optString(key).takeIf { it.isNotEmpty() }
                fun optDouble(key: String): Double? =
                    if (obj.isNull(key)) null else obj.optDouble(key)
                result.add(
                    JobSummary(
                        id = obj.optString("id"),
                        fileName = optStr("original_filename") ?: obj.optString("id"),
                        status = obj.optString("status"),
                        statusLabel = optStr("status_label") ?: obj.optString("status"),
                        buildType = optStr("build_type"),
                        jarName = optStr("jar_name"),
                        jarSize = obj.optLong("jar_size", 0L),
                        buildDuration = optDouble("build_duration"),
                        createdAt = optDouble("created_at"),
                        finishedAt = optDouble("finished_at")
                    )
                )
            }
            return result
        } finally {
            conn.disconnect()
        }
    }

    /**
     * GET /api/github-check — chẩn đoán quyền GITHUB_TOKEN của máy chủ.
     * Trả về dòng thông báo đã định dạng sẵn, hoặc null nếu gọi lỗi.
     */
    fun checkGithub(baseUrl: String): String? {
        val conn = openGet("$baseUrl/api/github-check", connectTimeoutMs = 8000, readTimeoutMs = 15000)
        return try {
            val code = conn.responseCode
            val body = readBody(conn)
            if (code !in 200..299) return null
            val obj = JSONObject(body)
            val ok = obj.optBoolean("ok", false)
            val msg = obj.optString("message", "")
            val tokenSet = obj.optBoolean("github_token_set", false)
            val repo = obj.optString("github_repo", "")
            when {
                ok -> "☁ GitHub OK${if (repo.isNotEmpty()) " — repo $repo" else ""}${if (msg.isNotEmpty()) ": $msg" else ""}"
                !tokenSet -> "☁ Máy chủ chưa cấu hình GITHUB_TOKEN — tính năng build cloud sẽ không chạy được."
                else -> "☁ Kiểm tra GitHub có vấn đề${if (msg.isNotEmpty()) ": $msg" else ""} — hãy xem lại token/biến GITHUB_REPO trên máy chủ."
            }
        } catch (e: Exception) {
            null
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
