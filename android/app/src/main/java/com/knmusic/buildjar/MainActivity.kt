package com.knmusic.buildjar

import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.text.SimpleDateFormat
import java.util.Date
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
    private lateinit var githubStatusText: TextView
    private lateinit var fileInfoText: TextView
    private lateinit var statusText: TextView
    private lateinit var stepsRow: LinearLayout
    private lateinit var jobInfoText: TextView
    private lateinit var errorText: TextView
    private lateinit var logText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var historyContainer: LinearLayout
    private lateinit var historyEmptyText: TextView
    private lateinit var pickFileBtn: Button
    private lateinit var buildBtn: Button
    private lateinit var downloadJarBtn: Button
    private lateinit var downloadLogBtn: Button
    private lateinit var resetBtn: Button
    private lateinit var retryBtn: Button

    // Chip các bước tiến trình (tạo trong buildSteps()).
    private val stepChips = mutableListOf<TextView>()
    @Volatile
    private var lastProgressUiAt = 0L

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
    private var lastSnapshotStatus: String? = null
    @Volatile
    private var polling: Boolean = false
    @Volatile
    private var uploading: Boolean = false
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
        githubStatusText = findViewById(R.id.github_status)
        fileInfoText = findViewById(R.id.file_info_text)
        statusText = findViewById(R.id.status_text)
        stepsRow = findViewById(R.id.steps_row)
        jobInfoText = findViewById(R.id.job_info_text)
        errorText = findViewById(R.id.error_text)
        logText = findViewById(R.id.log_text)
        progressBar = findViewById(R.id.progress_bar)
        historyContainer = findViewById(R.id.history_container)
        historyEmptyText = findViewById(R.id.history_empty_text)
        pickFileBtn = findViewById(R.id.pick_file_btn)
        buildBtn = findViewById(R.id.build_btn)
        downloadJarBtn = findViewById(R.id.download_jar_btn)
        downloadLogBtn = findViewById(R.id.download_log_btn)
        resetBtn = findViewById(R.id.reset_btn)
        retryBtn = findViewById(R.id.retry_btn)

        serverInput.setText(serverUrl)
        serverInput.setSelection(serverInput.text.length)

        findViewById<Button>(R.id.save_server_btn).setOnClickListener { saveServer() }
        findViewById<Button>(R.id.copy_log_btn).setOnClickListener { copyLog() }
        findViewById<Button>(R.id.history_refresh_btn).setOnClickListener { loadHistory() }
        pickFileBtn.setOnClickListener { filePickerLauncher.launch(arrayOf("*/*")) }
        buildBtn.setOnClickListener { startBuild() }
        downloadJarBtn.setOnClickListener { downloadJar() }
        downloadLogBtn.setOnClickListener { downloadLog() }
        resetBtn.setOnClickListener { resetAll() }
        retryBtn.setOnClickListener { startBuild() }

        buildSteps()
        val incomingUri = extractIncomingUri(intent)
        if (incomingUri != null) {
            // Người dùng chia sẻ / mở tệp ZIP từ ứng dụng khác.
            resetAll()
            onFilePicked(incomingUri)
            checkConnection()
            loadHistory()
        } else {
            restoreSelectedFile(savedInstanceState)
            checkConnection()
            restoreLastJob()
            loadHistory()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val uri = extractIncomingUri(intent) ?: return
        if (polling || uploading) {
            Toast.makeText(
                this,
                "Đang biên dịch — đợi xong rồi mở tệp ZIP mới.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        resetAll()
        onFilePicked(uri)
        scrollView.post { scrollView.scrollTo(0, 0) }
    }

    // ------------------------------------------------------------------
    // Máy chủ
    // ------------------------------------------------------------------

    private fun saveServer() {
        val value = normalizeUrl(serverInput.text?.toString().orEmpty())
        if (value == null) {
            Toast.makeText(
                this,
                "Địa chỉ không hợp lệ (cần là địa chỉ HTTPS của máy chủ)",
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
        loadHistory()
    }

    private fun checkConnection() {
        val url = serverUrl
        if (url.isBlank()) {
            connStatusText.text =
                "Chưa có địa chỉ máy chủ cloud — nhập địa chỉ server HTTPS (ví dụ " +
                    "https://may-chu-cua-ban.example) rồi bấm Lưu."
            connStatusText.setTextColor(COLOR_GRAY)
            githubStatusText.visibility = View.GONE
            return
        }
        connStatusText.text = "Đang kiểm tra kết nối…"
        connStatusText.setTextColor(COLOR_GRAY)
        try {
            io.execute {
                val ok = BuildJarApi.checkHealth(url)
                // Chỉ chẩn đoán GitHub khi máy chủ đã phản hồi (tránh tốn vòng lặp vô ích).
                val githubMsg = if (ok) BuildJarApi.checkGithub(url) else null
                mainHandler.post {
                    if (isDestroyed || isFinishing) return@post
                    if (ok) {
                        connStatusText.text = "Kết nối OK: $url"
                        connStatusText.setTextColor(COLOR_GREEN)
                        if (githubMsg != null) {
                            githubStatusText.text = githubMsg
                            githubStatusText.setTextColor(
                                if (githubMsg.startsWith("GitHub OK")) COLOR_GREEN else COLOR_RED
                            )
                            githubStatusText.visibility = View.VISIBLE
                        } else {
                            githubStatusText.visibility = View.GONE
                        }
                    } else {
                        connStatusText.text =
                            "Không kết nối được tới $url — hãy chắc chắn máy chủ " +
                                "cloud đang chạy và điện thoại truy cập được địa chỉ " +
                                "này, rồi bấm Lưu để thử lại."
                        connStatusText.setTextColor(COLOR_RED)
                        githubStatusText.visibility = View.GONE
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
        // App chỉ nói chuyện qua HTTPS (cleartext bị chặn trong manifest) nên
        // thiếu scheme thì mặc định https://, còn http:// thì nâng lên https://.
        if (!url.contains("://")) url = "https://$url"
        if (url.startsWith("http://")) url = "https://" + url.removePrefix("http://")
        if (!url.startsWith("https://")) return null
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

        val lowerName = name.lowercase(Locale.US)
        val mime = try {
            contentResolver.getType(uri)?.lowercase(Locale.US)
        } catch (e: Exception) {
            null
        }
        val looksZip = lowerName.endsWith(".zip") ||
            mime == "application/zip" || mime == "application/x-zip-compressed"
        if (!looksZip) {
            selectedUri = null
            selectedFileName = null
            buildBtn.isEnabled = false
            fileInfoText.text = "Chỉ chấp nhận tệp .zip (đã chọn: $name)"
            fileInfoText.setTextColor(COLOR_RED)
            Toast.makeText(this, "Chỉ chấp nhận tệp .zip", Toast.LENGTH_LONG).show()
            return
        }
        // Một số trình quản lý tệp chia sẻ ZIP không kèm đuôi .zip — bổ sung để máy chủ chấp nhận.
        if (!lowerName.endsWith(".zip")) name = "$name.zip"

        persistReadPermission(uri)
        selectedUri = uri
        selectedFileName = name
        selectedFileSize = size
        prefs.edit()
            .putString(KEY_LAST_ZIP_URI, uri.toString())
            .putString(KEY_LAST_ZIP_NAME, name)
            .putLong(KEY_LAST_ZIP_SIZE, size)
            .apply()
        fileInfoText.text = "$name · ${formatBytes(size)}"
        fileInfoText.setTextColor(COLOR_DARK)
        buildBtn.isEnabled = true
        retryBtn.visibility = View.GONE
        Toast.makeText(this, "Đã chọn: $name", Toast.LENGTH_SHORT).show()
    }

    private fun persistReadPermission(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: Exception) {
            // Provider không hỗ trợ quyền lâu dài — vẫn dùng được trong phiên hiện tại.
        }
    }

    @Suppress("DEPRECATION")
    private fun streamUriFrom(intent: Intent): Uri? {
        val direct = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        if (direct != null) return direct
        val clip = intent.clipData
        if (clip != null && clip.itemCount > 0) return clip.getItemAt(0).uri
        return null
    }

    private fun extractIncomingUri(intent: Intent?): Uri? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_SEND -> streamUriFrom(intent)
            Intent.ACTION_VIEW -> intent.data
            else -> null
        }
    }

    private fun setKeepScreenOn(enabled: Boolean) {
        if (enabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun startBuild() {
        val uri = selectedUri
        val name = selectedFileName
        if (uri == null || name == null) {
            Toast.makeText(this, "Hãy chọn file ZIP trước", Toast.LENGTH_SHORT).show()
            return
        }

        uploading = true
        lastSnapshotStatus = null
        setKeepScreenOn(true)
        buildBtn.isEnabled = false
        pickFileBtn.isEnabled = false
        progressBar.visibility = View.VISIBLE
        errorText.visibility = View.GONE
        jobInfoText.visibility = View.GONE
        downloadJarBtn.visibility = View.GONE
        downloadLogBtn.visibility = View.GONE
        resetBtn.visibility = View.GONE
        retryBtn.visibility = View.GONE
        stepsRow.visibility = View.VISIBLE
        updateStepper("queued")
        statusText.text = "Đang tải tệp lên máy chủ…"
        statusText.setTextColor(COLOR_DARK)
        logText.text = "Đang upload $name (${formatBytes(selectedFileSize)})…"
        lastProgressUiAt = 0L

        try {
            io.execute {
                try {
                    val total = selectedFileSize
                    val jobId = BuildJarApi.uploadZip(
                        serverUrl, contentResolver, uri, name
                    ) { sent ->
                        // Callback từ luồng nền — dồn tối đa ~5 lần/giây.
                        val now = System.currentTimeMillis()
                        if (now - lastProgressUiAt < 200) return@uploadZip
                        lastProgressUiAt = now
                        mainHandler.post {
                            if (isDestroyed || isFinishing) return@post
                            val pct = if (total > 0) (sent * 100 / total) else -1
                            statusText.text =
                                if (pct >= 0) "Đang tải lên máy chủ… $pct% (${formatBytes(sent)}/${formatBytes(total)})"
                                else "Đang tải lên máy chủ… (${formatBytes(sent)})"
                        }
                    }
                    mainHandler.post {
                        if (isDestroyed || isFinishing) return@post
                        currentJobId = jobId
                        uploading = false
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
        setKeepScreenOn(true)
        consecutivePollFailures = 0
        pollNow()
    }

    private fun stopPolling() {
        polling = false
        setKeepScreenOn(false)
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
                                    "rồi bấm \"Biên dịch tệp mới\" để thử lại."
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
        val previousStatus = lastSnapshotStatus
        lastSnapshotStatus = snap.status
        if ((snap.status == "success" || snap.status == "failed") &&
            previousStatus != null && previousStatus != "success" && previousStatus != "failed"
        ) {
            val doneMsg = if (snap.status == "success") {
                "Biên dịch thành công — tải tệp JAR ngay."
            } else {
                "Biên dịch thất bại — xem chi tiết bên dưới."
            }
            Toast.makeText(this, doneMsg, Toast.LENGTH_LONG).show()
        }

        val (text, color) = when (snap.status) {
            "queued" -> "${snap.statusLabel} — sắp đến lượt biên dịch…" to COLOR_DARK
            "extracting" -> "Đang giải nén tệp ZIP…" to COLOR_DARK
            "detecting" -> "Đang nhận diện dự án (Maven / Gradle)…" to COLOR_DARK
            "building" -> "Đang biên dịch bằng Java (Maven / Gradle)…" to COLOR_DARK
            "verifying" -> "Đang kiểm tra tệp JAR…" to COLOR_DARK
            "success" -> "Biên dịch thành công" to COLOR_GREEN
            "failed" -> "Biên dịch thất bại" to COLOR_RED
            else -> snap.statusLabel to COLOR_DARK
        }
        statusText.text = text
        statusText.setTextColor(color)
        stepsRow.visibility = View.VISIBLE
        updateStepper(snap.status)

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
                retryBtn.visibility = View.GONE
                loadHistory()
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
                retryBtn.visibility = if (selectedUri != null) View.VISIBLE else View.GONE
                loadHistory()
            }
            else -> {
                progressBar.visibility = View.VISIBLE
                errorText.visibility = View.GONE
                jobInfoText.visibility = View.GONE
                downloadJarBtn.visibility = View.GONE
                downloadLogBtn.visibility = View.GONE
                resetBtn.visibility = View.GONE
                retryBtn.visibility = View.GONE
            }
        }
        buildBtn.isEnabled = false
        pickFileBtn.isEnabled = false
    }

    // ------------------------------------------------------------------
    // Thanh bước tiến trình + chép log
    // ------------------------------------------------------------------

    private fun buildSteps() {
        stepsRow.removeAllViews()
        stepChips.clear()
        val labels = listOf("Chờ", "Giải nén", "Nhận diện", "Build", "Kiểm tra", "Xong")
        labels.forEachIndexed { index, label ->
            val chip = TextView(this).apply {
                text = label
                textSize = 11f
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(5), dp(8), dp(5))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = if (index == labels.lastIndex) 0 else dp(4)
                }
            }
            styleStepChip(chip, StepState.PENDING)
            stepsRow.addView(chip)
            stepChips.add(chip)
        }
    }

    private enum class StepState { PENDING, ACTIVE, DONE, FAILED }

    private fun styleStepChip(chip: TextView, state: StepState) {
        val (bg, fg) = when (state) {
            StepState.PENDING -> 0xFFE2E8F0.toInt() to 0xFF64748B.toInt()
            StepState.ACTIVE -> 0xFF1D4ED8.toInt() to 0xFFFFFFFF.toInt()
            StepState.DONE -> 0xFFDCFCE7.toInt() to 0xFF15803D.toInt()
            StepState.FAILED -> 0xFFFEE2E2.toInt() to 0xFFB91C1C.toInt()
        }
        chip.background = GradientDrawable().apply {
            cornerRadius = dp(999).toFloat()
            setColor(bg)
        }
        chip.setTextColor(fg)
    }

    private fun updateStepper(status: String) {
        if (stepChips.isEmpty()) return
        val order = listOf("queued", "extracting", "detecting", "building", "verifying", "done")
        val current = when (status) {
            "success" -> order.lastIndex
            else -> order.indexOf(status).takeIf { it >= 0 } ?: 0
        }
        stepChips.forEachIndexed { index, chip ->
            val state = when {
                status == "success" -> StepState.DONE
                status == "failed" && index == current -> StepState.FAILED
                status == "failed" && index < current -> StepState.DONE
                index < current -> StepState.DONE
                index == current -> StepState.ACTIVE
                else -> StepState.PENDING
            }
            styleStepChip(chip, state)
        }
    }

    private fun copyLog() {
        val text = logText.text?.toString().orEmpty()
        if (text.isBlank() || text == "(chưa có nhật ký)") {
            Toast.makeText(this, "Chưa có log để chép", Toast.LENGTH_SHORT).show()
            return
        }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("build-log", text))
        Toast.makeText(this, "Đã chép log vào bộ nhớ tạm", Toast.LENGTH_SHORT).show()
    }

    // ------------------------------------------------------------------
    // Lịch sử build gần đây
    // ------------------------------------------------------------------

    private fun loadHistory() {
        val url = serverUrl
        if (url.isBlank()) return
        try {
            io.execute {
                try {
                    val jobs = BuildJarApi.listJobs(url)
                    mainHandler.post {
                        if (isDestroyed || isFinishing) return@post
                        // Bỏ qua nếu người dùng vừa đổi máy chủ trong lúc tải.
                        if (serverUrl != url) return@post
                        renderHistory(jobs)
                    }
                } catch (e: Exception) {
                    // Không lấy được lịch sử (máy chủ chưa chạy...) — giữ nguyên UI.
                }
            }
        } catch (e: Exception) {
            // Executor đã tắt — bỏ qua.
        }
    }

    private fun renderHistory(jobs: List<JobSummary>) {
        historyContainer.removeAllViews()
        historyEmptyText.visibility = if (jobs.isEmpty()) View.VISIBLE else View.GONE
        for (job in jobs) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat()
                    setColor(0xFFF8FAFC.toInt())
                    setStroke(dp(1), 0xFFE2E8F0.toInt())
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }

            val texts = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val nameView = TextView(this).apply {
                text = job.fileName
                textSize = 14f
                setTextColor(COLOR_DARK)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            val meta = StringBuilder()
            job.buildType?.let { meta.append(it) }
            job.jarName?.let {
                if (meta.isNotEmpty()) meta.append(" · ")
                meta.append("$it (${formatBytes(job.jarSize)})")
            }
            job.buildDuration?.let {
                if (meta.isNotEmpty()) meta.append(" · ")
                meta.append(formatDuration(it))
            }
            job.createdAt?.let {
                if (meta.isNotEmpty()) meta.append(" · ")
                meta.append(formatDateTime(it))
            }
            val metaView = TextView(this).apply {
                text = meta.toString()
                textSize = 12f
                setTextColor(COLOR_GRAY)
            }
            texts.addView(nameView)
            if (meta.isNotEmpty()) texts.addView(metaView)
            row.addView(texts)

            val chip = TextView(this).apply {
                text = job.statusLabel
                textSize = 11f
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(4), dp(8), dp(4))
                val (bg, fg) = when (job.status) {
                    "success" -> 0xFFDCFCE7.toInt() to 0xFF15803D.toInt()
                    "failed" -> 0xFFFEE2E2.toInt() to 0xFFB91C1C.toInt()
                    else -> 0xFFDBEAFE.toInt() to 0xFF1D4ED8.toInt()
                }
                background = GradientDrawable().apply {
                    cornerRadius = dp(999).toFloat()
                    setColor(bg)
                }
                setTextColor(fg)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(8) }
            }
            row.addView(chip)

            if (job.status == "success" && !job.jarName.isNullOrEmpty()) {
                val dl = TextView(this).apply {
                    text = "Tải JAR"
                    textSize = 13f
                    setTextColor(COLOR_PRIMARY)
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setPadding(dp(10), dp(6), dp(2), dp(6))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    setOnClickListener {
                        enqueueDownload(
                            BuildJarApi.jarUrl(serverUrl, job.id),
                            job.jarName ?: "plugin.jar"
                        )
                    }
                }
                row.addView(dl)
            }

            row.setOnClickListener { openJob(job.id) }
            historyContainer.addView(row)
        }
    }

    /** Mở 1 job (mới hoặc cũ trong lịch sử) để xem trạng thái/log và tải kết quả. */
    private fun openJob(jobId: String) {
        if (jobId == currentJobId && lastSnapshot != null) return
        stopPolling()
        currentJobId = jobId
        lastSnapshotStatus = null
        prefs.edit().putString(KEY_LAST_JOB_ID, jobId).apply()
        progressBar.visibility = View.VISIBLE
        statusText.text = "Đang tải thông tin lần build…"
        statusText.setTextColor(COLOR_DARK)
        scrollView.post { scrollView.scrollTo(0, 0) }
        try {
            io.execute {
                try {
                    val snap = BuildJarApi.getJob(serverUrl, jobId)
                    mainHandler.post {
                        if (isDestroyed || isFinishing) return@post
                        if (currentJobId != jobId) return@post
                        renderSnapshot(snap)
                        if (snap.status != "success" && snap.status != "failed") {
                            startPolling()
                        }
                    }
                } catch (e: Exception) {
                    mainHandler.post {
                        if (isDestroyed || isFinishing) return@post
                        if (currentJobId != jobId) return@post
                        showFailure("Không mở được lần build này: ${e.message}")
                    }
                }
            }
        } catch (e: Exception) {
            progressBar.visibility = View.GONE
        }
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
        lastSnapshotStatus = null
        prefs.edit()
            .remove(KEY_LAST_JOB_ID)
            .remove(KEY_LAST_ZIP_URI)
            .remove(KEY_LAST_ZIP_NAME)
            .remove(KEY_LAST_ZIP_SIZE)
            .apply()
        selectedUri = null
        selectedFileName = null
        selectedFileSize = 0L
        fileInfoText.text = "Chưa chọn file ZIP"
        fileInfoText.setTextColor(COLOR_GRAY)
        buildBtn.isEnabled = false
        pickFileBtn.isEnabled = true
        progressBar.visibility = View.GONE
        stepsRow.visibility = View.GONE
        statusText.text = "Sẵn sàng — chọn file ZIP để bắt đầu."
        statusText.setTextColor(COLOR_DARK)
        jobInfoText.visibility = View.GONE
        errorText.visibility = View.GONE
        logText.text = "(chưa có nhật ký)"
        downloadJarBtn.visibility = View.GONE
        downloadLogBtn.visibility = View.GONE
        resetBtn.visibility = View.GONE
        retryBtn.visibility = View.GONE
    }

    /** Reset vùng job (giữ file đã chọn & địa chỉ máy chủ) — dùng khi đổi máy chủ. */
    private fun resetJobUi() {
        stopPolling()
        lastSnapshot = null
        lastSnapshotStatus = null
        progressBar.visibility = View.GONE
        stepsRow.visibility = View.GONE
        statusText.text = "Sẵn sàng — chọn file ZIP để bắt đầu."
        statusText.setTextColor(COLOR_DARK)
        jobInfoText.visibility = View.GONE
        errorText.visibility = View.GONE
        logText.text = "(chưa có nhật ký)"
        downloadJarBtn.visibility = View.GONE
        downloadLogBtn.visibility = View.GONE
        resetBtn.visibility = View.GONE
        retryBtn.visibility = View.GONE
        pickFileBtn.isEnabled = true
        buildBtn.isEnabled = selectedUri != null
    }

    private fun showFailure(message: String) {
        uploading = false
        stopPolling()
        progressBar.visibility = View.GONE
        stepsRow.visibility = View.GONE
        statusText.text = "Biên dịch thất bại"
        statusText.setTextColor(COLOR_RED)
        errorText.text = message
        errorText.visibility = View.VISIBLE
        jobInfoText.visibility = View.GONE
        downloadJarBtn.visibility = View.GONE
        buildBtn.isEnabled = selectedUri != null
        pickFileBtn.isEnabled = true
        resetBtn.visibility = View.VISIBLE
        retryBtn.visibility = if (selectedUri != null) View.VISIBLE else View.GONE
    }

    // ------------------------------------------------------------------
    // Khôi phục sau khi mở lại app / xoay màn hình
    // ------------------------------------------------------------------

    private fun restoreLastJob() {
        val jobId = prefs.getString(KEY_LAST_JOB_ID, null) ?: return
        currentJobId = jobId
        lastSnapshotStatus = null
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
        val uriText: String?
        val name: String?
        val size: Long
        if (savedInstanceState != null) {
            uriText = savedInstanceState.getString(KEY_STATE_URI) ?: return
            name = savedInstanceState.getString(KEY_STATE_NAME)
            size = savedInstanceState.getLong(KEY_STATE_SIZE, 0L)
        } else {
            // Khôi phục tệp ZIP đã chọn ở lần mở app trước (nhờ quyền đọc lâu dài).
            uriText = prefs.getString(KEY_LAST_ZIP_URI, null) ?: return
            name = prefs.getString(KEY_LAST_ZIP_NAME, null)
            size = prefs.getLong(KEY_LAST_ZIP_SIZE, 0L)
        }
        if (uriText.isEmpty() || name.isNullOrEmpty() || !name.lowercase(Locale.US).endsWith(".zip")) {
            return
        }
        selectedUri = Uri.parse(uriText)
        selectedFileName = name
        selectedFileSize = size
        fileInfoText.text = "$name · ${formatBytes(size)}"
        fileInfoText.setTextColor(COLOR_DARK)
        buildBtn.isEnabled = true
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

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun formatDateTime(epochSeconds: Double): String {
        val fmt = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("vi", "VN"))
        return fmt.format(Date((epochSeconds * 1000).toLong()))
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
        private const val KEY_LAST_ZIP_URI = "last_zip_uri"
        private const val KEY_LAST_ZIP_NAME = "last_zip_name"
        private const val KEY_LAST_ZIP_SIZE = "last_zip_size"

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

        private val COLOR_DARK = android.graphics.Color.parseColor("#0F172A")
        private val COLOR_GRAY = android.graphics.Color.parseColor("#64748B")
        private val COLOR_GREEN = android.graphics.Color.parseColor("#15803D")
        private val COLOR_RED = android.graphics.Color.parseColor("#B91C1C")
        private val COLOR_PRIMARY = android.graphics.Color.parseColor("#1D4ED8")
    }
}
