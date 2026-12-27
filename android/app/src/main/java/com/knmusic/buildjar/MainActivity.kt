package com.knmusic.buildjar

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * App Android native (Kotlin thuần, không WebView) cho build-jar:
 * nhập địa chỉ máy chủ → kiểm tra kết nối → chọn ZIP → upload → theo dõi
 * trạng thái/log bằng polling → tải JAR/log về máy.
 *
 * Mạng chạy trên luồng nền (executor), UI cập nhật qua Handler của main thread.
 */
class MainActivity : AppCompatActivity() {

    // --- Views ---
    private lateinit var scrollView: ScrollView
    private lateinit var serverInput: EditText
    private lateinit var connStatusText: TextView
    private lateinit var fileInfoText: TextView
    private lateinit var statusText: TextView
    private lateinit var jobInfoText: TextView
    private lateinit var errorText: TextView
    private lateinit var logText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var pickFileBtn: Button
    private lateinit var buildBtn: Button
    private lateinit var downloadJarBtn: Button
    private lateinit var downloadLogBtn: Button
    private lateinit var resetBtn: Button

    // --- Hạ tầng luồng ---
    private val io: ExecutorService = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pollRunnable = Runnable { pollNow() }

    // --- Trạng thái ---
    private var selectedUri: Uri? = null
    private var selectedFileName: String? = null
    private var selectedFileSize: Long = 0L
    private var currentJobId: String? = null
    private var lastSnapshot: JobSnapshot? = null
    @Volatile
    private var polling: Boolean = false
    @Volatile
    private var consecutivePollFailures: Int = 0

    private val prefs by lazy { getSharedPreferences(PREFS_NAME, MODE_PRIVATE) }

    private var serverUrl: String
        get() = prefs.getString(KEY_SERVER_URL, DEFAULT_SERVER_URL) ?: DEFAULT_SERVER_URL
        set(value) {
            prefs.edit().putString(KEY_SERVER_URL, value).apply()
        }

    // Hộp thoại chọn file hệ thống của Android.
    private val filePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onFilePicked(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        scrollView = findViewById(R.id.scroll_view)
        serverInput = findViewById(R.id.server_input)
        connStatusText = findViewById(R.id.conn_status)
        fileInfoText = findViewById(R.id.file_info_text)
        statusText = findViewById(R.id.status_text)
        jobInfoText = findViewById(R.id.job_info_text)
        errorText = findViewById(R.id.error_text)
        logText = findViewById(R.id.log_text)
        progressBar = findViewById(R.id.progress_bar)
        pickFileBtn = findViewById(R.id.pick_file_btn)
        buildBtn = findViewById(R.id.build_btn)
        downloadJarBtn = findViewById(R.id.download_jar_btn)
        downloadLogBtn = findViewById(R.id.download_log_btn)
        resetBtn = findViewById(R.id.reset_btn)

        serverInput.setText(serverUrl)
        serverInput.setSelection(serverInput.text.length)

        findViewById<Button>(R.id.save_server_btn).setOnClickListener { saveServer() }
        pickFileBtn.setOnClickListener { filePickerLauncher.launch(arrayOf("*/*")) }
        buildBtn.setOnClickListener { startBuild() }
        downloadJarBtn.setOnClickListener { downloadJar() }
        downloadLogBtn.setOnClickListener { downloadLog() }
        resetBtn.setOnClickListener { resetAll() }

        restoreSelectedFile(savedInstanceState)
        checkConnection()
        restoreLastJob()
    }

    // ------------------------------------------------------------------
    // Máy chủ
    // ------------------------------------------------------------------

    private fun saveServer() {
        val value = normalizeUrl(serverInput.text?.toString().orEmpty())
        if (value == null) {
            Toast.makeText(
                this,
                "Địa chỉ không hợp lệ (cần bắt đầu bằng http:// hoặc https://)",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        serverUrl = value
        serverInput.setText(value)
        // Đổi máy chủ: hủy job đang theo dõi ở máy chủ cũ.
        stopPolling()
        currentJobId = null
        lastSnapshot = null
        prefs.edit().remove(KEY_LAST_JOB_ID).apply()
        resetJobUi()
        Toast.makeText(this, "Đã lưu máy chủ: $value", Toast.LENGTH_SHORT).show()
        checkConnection()
    }

    private fun checkConnection() {
        val url = serverUrl
        if (url.isBlank()) {
            connStatusText.text =
                "Chưa có địa chỉ máy chủ cloud — nhập địa chỉ server (đã cấu hình " +
                    "GITHUB_TOKEN, ví dụ https://may-chu-cua-ban.example) rồi bấm Lưu."
            connStatusText.setTextColor(COLOR_GRAY)
            return
        }
        connStatusText.text = "Đang kiểm tra kết nối…"
        connStatusText.setTextColor(COLOR_GRAY)
        try {
            io.execute {
                val ok = BuildJarApi.checkHealth(url)
                mainHandler.post {
                    if (isDestroyed || isFinishing) return@post
                    if (ok) {
                        connStatusText.text = "✅ Kết nối OK: $url"
                        connStatusText.setTextColor(COLOR_GREEN)
                    } else {
                        connStatusText.text =
                            "❌ Không kết nối được tới $url — hãy chắc chắn máy chủ " +
                                "cloud đang chạy và điện thoại truy cập được địa chỉ " +
                                "này, rồi bấm Lưu để thử lại."
                        connStatusText.setTextColor(COLOR_RED)
                    }
                }
            }
        } catch (e: Exception) {
            // Executor đã tắt (activity sắp bị hủy) — bỏ qua.
        }
    }

    private fun normalizeUrl(raw: String): String? {
        var url = raw.trim()
        if (url.isEmpty()) return null
        if (!url.contains("://")) url = "http://$url"
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        return url.trimEnd('/')
    }

    // ------------------------------------------------------------------
    // Chọn file & upload
    // ------------------------------------------------------------------

    private fun onFilePicked(uri: Uri) {
        var name = "upload.zip"
        var size = 0L
        try {
            contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    name = cursor.getString(0) ?: name
                    size = if (cursor.isNull(1)) 0L else cursor.getLong(1)
                }
            }
        } catch (e: Exception) {
            // Không lấy được metadata — vẫn dùng uri, server sẽ kiểm tra lại.
        }

        if (!name.lowercase().endsWith(".zip")) {
            selectedUri = null
            selectedFileName = null
            buildBtn.isEnabled = false
            fileInfoText.text = "❌ Chỉ chấp nhận file .zip (đã chọn: $name)"
            fileInfoText.setTextColor(COLOR_RED)
            Toast.makeText(this, "Chỉ chấp nhận file .zip", Toast.LENGTH_LONG).show()
            return
        }

        selectedUri = uri
        selectedFileName = name
        selectedFileSize = size
        fileInfoText.text = "📦 $name · ${formatBytes(size)}"
        fileInfoText.setTextColor(COLOR_DARK)
        buildBtn.isEnabled = true
        Toast.makeText(this, "Đã chọn: $name", Toast.LENGTH_SHORT).show()
    }

    private fun startBuild() {
        val uri = selectedUri
        val name = selectedFileName
        if (uri == null || name == null) {
            Toast.makeText(this, "Hãy chọn file ZIP trước", Toast.LENGTH_SHORT).show()
            return
        }

        buildBtn.isEnabled = false
        pickFileBtn.isEnabled = false
        progressBar.visibility = View.VISIBLE
        errorText.visibility = View.GONE
        jobInfoText.visibility = View.GONE
        downloadJarBtn.visibility = View.GONE
        downloadLogBtn.visibility = View.GONE
        resetBtn.visibility = View.GONE
        statusText.text = "⬆ Đang tải file lên máy chủ…"
        statusText.setTextColor(COLOR_DARK)
        logText.text = "Đang upload $name (${formatBytes(selectedFileSize)})…"

        try {
            io.execute {
                try {
                    val jobId = BuildJarApi.uploadZip(serverUrl, contentResolver, uri, name)
                    mainHandler.post {
                        if (isDestroyed || isFinishing) return@post
                        currentJobId = jobId
                        prefs.edit().putString(KEY_LAST_JOB_ID, jobId).apply()
                        logText.text = "Đã tải lên. Máy chủ đang xử lý…"
                        Toast.makeText(this, "Đã gửi lên máy chủ, đang build…", Toast.LENGTH_SHORT)
                            .show()
                        startPolling()
                    }
                } catch (e: Exception) {
                    mainHandler.post {
                        if (isDestroyed || isFinishing) return@post
                        showFailure("Upload thất bại: ${e.message}")
                    }
                }
            }
        } catch (e: Exception) {
            showFailure("Không bắt đầu được upload: ${e.message}")
        }
    }

    // ------------------------------------------------------------------
    // Theo dõi tiến trình (polling)
    // ------------------------------------------------------------------

    private fun startPolling() {
        if (polling) return
        polling = true
        consecutivePollFailures = 0
        pollNow()
    }

    private fun stopPolling() {
        polling = false
        mainHandler.removeCallbacks(pollRunnable)
    }

    private fun pollNow() {
        if (!polling) return
        val jobId = currentJobId ?: return
        try {
            io.execute {
                try {
                    val snap = BuildJarApi.getJob(serverUrl, jobId)
                    consecutivePollFailures = 0
                    mainHandler.post {
                        if (!polling || isDestroyed || isFinishing) return@post
                        renderSnapshot(snap)
                        if (snap.status == "success" || snap.status == "failed") {
                            stopPolling()
                        } else {
                            mainHandler.postDelayed(pollRunnable, POLL_INTERVAL_MS)
                        }
                    }
                } catch (e: Exception) {
                    consecutivePollFailures++
                    val fails = consecutivePollFailures
                    mainHandler.post {
                        if (!polling || isDestroyed || isFinishing) return@post
                        if (fails >= MAX_POLL_FAILURES) {
                            stopPolling()
                            showFailure(
                                "Không kết nối được máy chủ để theo dõi tiến trình " +
                                    "(${e.message}). Kiểm tra địa chỉ máy chủ và mạng, " +
                                    "rồi bấm \"Build file mới\" để thử lại."
                            )
                        } else {
                            mainHandler.postDelayed(pollRunnable, POLL_RETRY_MS)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            stopPolling()
        }
    }

    private fun renderSnapshot(snap: JobSnapshot) {
        lastSnapshot = snap

        val (text, color) = when (snap.status) {
            "queued" -> "⏳ ${snap.statusLabel} — sắp đến lượt build…" to COLOR_DARK
            "extracting" -> "📦 Đang giải nén ZIP…" to COLOR_DARK
            "detecting" -> "🔍 Đang nhận diện project (Maven/Gradle)…" to COLOR_DARK
            "building" -> "🔨 Đang build bằng Java (Maven/Gradle)…" to COLOR_DARK
            "verifying" -> "🔎 Đang kiểm tra file JAR…" to COLOR_DARK
            "success" -> "🎉 Build thành công!" to COLOR_GREEN
            "failed" -> "❌ Build thất bại" to COLOR_RED
            else -> snap.statusLabel to COLOR_DARK
        }
        statusText.text = text
        statusText.setTextColor(color)

        // Cuộn xuống cuối log nếu người dùng đang ở cuối.
        val child = scrollView.getChildAt(0)
        val atBottom = child == null ||
            scrollView.scrollY >= child.measuredHeight - scrollView.height - 120
        logText.text = snap.logText.ifEmpty { "(đang chờ log từ máy chủ…)" }
        if (atBottom) {
            scrollView.post { scrollView.fullScroll(View.FOCUS_DOWN) }
        }

        when (snap.status) {
            "success" -> {
                progressBar.visibility = View.GONE
                errorText.visibility = View.GONE

                val info = StringBuilder()
                if (!snap.jarName.isNullOrEmpty()) {
                    info.append("JAR: ${snap.jarName} · ${formatBytes(snap.jarSize)}")
                }
                snap.buildDuration?.let {
                    if (info.isNotEmpty()) info.append(" · ")
                    info.append("Thời gian build: ${formatDuration(it)}")
                }
                jobInfoText.text = info.toString()
                jobInfoText.visibility = if (info.isEmpty()) View.GONE else View.VISIBLE

                downloadJarBtn.visibility = View.VISIBLE
                downloadLogBtn.visibility = View.VISIBLE
                resetBtn.visibility = View.VISIBLE
            }
            "failed" -> {
                progressBar.visibility = View.GONE
                jobInfoText.visibility = View.GONE
                downloadJarBtn.visibility = View.GONE

                errorText.text = snap.error.ifEmpty { snap.message }
                    .ifEmpty { "Build thất bại không rõ nguyên nhân — xem log bên dưới." }
                errorText.visibility = View.VISIBLE

                downloadLogBtn.visibility = View.VISIBLE
                resetBtn.visibility = View.VISIBLE
            }
            else -> {
                progressBar.visibility = View.VISIBLE
                errorText.visibility = View.GONE
                jobInfoText.visibility = View.GONE
                downloadJarBtn.visibility = View.GONE
                downloadLogBtn.visibility = View.GONE
                resetBtn.visibility = View.GONE
            }
        }
        buildBtn.isEnabled = false
        pickFileBtn.isEnabled = false
    }

    // ------------------------------------------------------------------
    // Tải xuống / làm mới
    // ------------------------------------------------------------------

    private fun downloadJar() {
        val jobId = currentJobId ?: return
        val fileName = lastSnapshot?.jarName?.takeIf { it.isNotEmpty() } ?: "plugin.jar"
        enqueueDownload(BuildJarApi.jarUrl(serverUrl, jobId), fileName)
    }

    private fun downloadLog() {
        val jobId = currentJobId ?: return
        enqueueDownload(BuildJarApi.logUrl(serverUrl, jobId), "build-$jobId.log")
    }

    private fun enqueueDownload(url: String, fileName: String) {
        val request = DownloadManager.Request(Uri.parse(url)).apply {
            setTitle(fileName)
            setDescription("Đang tải $fileName")
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
        }
        val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        try {
            manager.enqueue(request)
            Toast.makeText(this, "Đang tải $fileName vào thư mục Download…", Toast.LENGTH_SHORT)
                .show()
        } catch (e: Exception) {
            Toast.makeText(this, "Không tải được file: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun resetAll() {
        stopPolling()
        currentJobId = null
        lastSnapshot = null
        prefs.edit().remove(KEY_LAST_JOB_ID).apply()
        selectedUri = null
        selectedFileName = null
        selectedFileSize = 0L
        fileInfoText.text = "Chưa chọn file ZIP"
        fileInfoText.setTextColor(COLOR_GRAY)
        buildBtn.isEnabled = false
        pickFileBtn.isEnabled = true
        progressBar.visibility = View.GONE
        statusText.text = "Sẵn sàng — chọn file ZIP để bắt đầu."
        statusText.setTextColor(COLOR_DARK)
        jobInfoText.visibility = View.GONE
        errorText.visibility = View.GONE
        logText.text = "(chưa có log)"
        downloadJarBtn.visibility = View.GONE
        downloadLogBtn.visibility = View.GONE
        resetBtn.visibility = View.GONE
    }

    /** Reset vùng job (giữ file đã chọn & địa chỉ máy chủ) — dùng khi đổi máy chủ. */
    private fun resetJobUi() {
        stopPolling()
        lastSnapshot = null
        progressBar.visibility = View.GONE
        statusText.text = "Sẵn sàng — chọn file ZIP để bắt đầu."
        statusText.setTextColor(COLOR_DARK)
        jobInfoText.visibility = View.GONE
        errorText.visibility = View.GONE
        logText.text = "(chưa có log)"
        downloadJarBtn.visibility = View.GONE
        downloadLogBtn.visibility = View.GONE
        resetBtn.visibility = View.GONE
        pickFileBtn.isEnabled = true
        buildBtn.isEnabled = selectedUri != null
    }

    private fun showFailure(message: String) {
        progressBar.visibility = View.GONE
        statusText.text = "❌ Thất bại"
        statusText.setTextColor(COLOR_RED)
        errorText.text = message
        errorText.visibility = View.VISIBLE
        jobInfoText.visibility = View.GONE
        downloadJarBtn.visibility = View.GONE
        buildBtn.isEnabled = selectedUri != null
        pickFileBtn.isEnabled = true
        resetBtn.visibility = View.VISIBLE
    }

    // ------------------------------------------------------------------
    // Khôi phục sau khi mở lại app / xoay màn hình
    // ------------------------------------------------------------------

    private fun restoreLastJob() {
        val jobId = prefs.getString(KEY_LAST_JOB_ID, null) ?: return
        currentJobId = jobId
        try {
            io.execute {
                try {
                    val snap = BuildJarApi.getJob(serverUrl, jobId)
                    mainHandler.post {
                        if (isDestroyed || isFinishing) return@post
                        // Chỉ khôi phục nếu job đó vẫn thuộc máy chủ hiện tại hiển thị.
                        if (currentJobId == jobId) {
                            renderSnapshot(snap)
                            if (snap.status != "success" && snap.status != "failed") {
                                startPolling()
                            }
                        }
                    }
                } catch (e: Exception) {
                    // Job cũ không còn trên máy chủ — xóa dấu vết, giữ nguyên UI.
                    prefs.edit().remove(KEY_LAST_JOB_ID).apply()
                    if (currentJobId == jobId) currentJobId = null
                }
            }
        } catch (e: Exception) {
            if (currentJobId == jobId) currentJobId = null
        }
    }

    private fun restoreSelectedFile(savedInstanceState: Bundle?) {
        if (savedInstanceState == null) return
        val uriText = savedInstanceState.getString(KEY_STATE_URI) ?: return
        selectedUri = Uri.parse(uriText)
        selectedFileName = savedInstanceState.getString(KEY_STATE_NAME)
        selectedFileSize = savedInstanceState.getLong(KEY_STATE_SIZE, 0L)
        val name = selectedFileName
        if (!name.isNullOrEmpty() && name.lowercase().endsWith(".zip")) {
            fileInfoText.text = "📦 $name · ${formatBytes(selectedFileSize)}"
            fileInfoText.setTextColor(COLOR_DARK)
            buildBtn.isEnabled = true
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        selectedUri?.let { outState.putString(KEY_STATE_URI, it.toString()) }
        outState.putString(KEY_STATE_NAME, selectedFileName)
        outState.putLong(KEY_STATE_SIZE, selectedFileSize)
    }

    override fun onDestroy() {
        stopPolling()
        io.shutdownNow()
        super.onDestroy()
    }

    // ------------------------------------------------------------------
    // Tiện ích định dạng
    // ------------------------------------------------------------------

    private fun formatBytes(bytes: Long): String {
        return when {
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
            else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
        }
    }

    private fun formatDuration(sec: Double): String {
        return if (sec < 60) {
            String.format(Locale.US, "%.1f giây", sec)
        } else {
            val m = (sec / 60).toInt()
            val s = (sec % 60).toInt()
            "$m phút $s giây"
        }
    }

    companion object {
        private const val PREFS_NAME = "buildjar_settings"
        private const val KEY_SERVER_URL = "server_url"
        private const val KEY_LAST_JOB_ID = "last_job_id"

        private const val KEY_STATE_URI = "state_selected_uri"
        private const val KEY_STATE_NAME = "state_selected_name"
        private const val KEY_STATE_SIZE = "state_selected_size"

        // Địa chỉ máy chủ cloud, đặt khi build APK bằng biến CLOUD_SERVER_URL
        // (ví dụ https://may-chu-cua-ban.example). Trống thì người dùng nhập
        // vào trường "Địa chỉ máy chủ" ngay trên màn hình chính.
        private const val DEFAULT_SERVER_URL = BuildConfig.CLOUD_SERVER_URL

        private const val POLL_INTERVAL_MS = 1500L
        private const val POLL_RETRY_MS = 3000L
        private const val MAX_POLL_FAILURES = 5

        private val COLOR_DARK = android.graphics.Color.parseColor("#111827")
        private val COLOR_GRAY = android.graphics.Color.parseColor("#6B7280")
        private val COLOR_GREEN = android.graphics.Color.parseColor("#15803D")
        private val COLOR_RED = android.graphics.Color.parseColor("#B91C1C")
    }
}
