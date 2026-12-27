package com.knmusic.buildjar

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

/**
 * App Android bọc giao diện web của build-jar trong WebView.
 *
 * - Hỗ trợ chọn file ZIP từ hộp thoại hệ thống (nút chọn file / kéo-thả trên web
 *   đều hoạt động nhờ onShowFileChooser).
 * - Nút "Tải file JAR" trên web được xử lý bằng DownloadManager của hệ thống
 *   (kèm cookie nếu server có đăng nhập) và lưu vào thư mục Downloads.
 * - Địa chỉ máy chủ cấu hình được trong menu ⋮ → "Đổi địa chỉ máy chủ",
 *   lưu bằng SharedPreferences.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var progressBar: ProgressBar
    private lateinit var errorLayout: LinearLayout
    private lateinit var errorText: TextView

    private var filePathCallback: ValueCallback<Array<Uri>>? = null

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = filePathCallback
        filePathCallback = null
        val uris: Array<Uri>? =
            if (result.resultCode == RESULT_OK) {
                WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
            } else {
                null
            }
        callback?.onReceiveValue(uris)
    }

    private val prefs by lazy { getSharedPreferences(PREFS_NAME, MODE_PRIVATE) }

    private var serverUrl: String
        get() = prefs.getString(KEY_SERVER_URL, DEFAULT_SERVER_URL) ?: DEFAULT_SERVER_URL
        set(value) {
            prefs.edit().putString(KEY_SERVER_URL, value).apply()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        webView = findViewById(R.id.web_view)
        progressBar = findViewById(R.id.progress_bar)
        errorLayout = findViewById(R.id.error_layout)
        errorText = findViewById(R.id.error_text)

        findViewById<Button>(R.id.retry_button).setOnClickListener {
            errorLayout.visibility = View.GONE
            webView.loadUrl(serverUrl)
        }

        configureWebView()

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (webView.canGoBack()) {
                        webView.goBack()
                    } else {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        )

        webView.loadUrl(serverUrl)
    }

    private fun configureWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
        }
        CookieManager.getInstance().setAcceptCookie(true)

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progressBar.progress = newProgress
                progressBar.visibility =
                    if (newProgress in 1..99) View.VISIBLE else View.GONE
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                // Hủy callback cũ nếu người dùng mở lại hộp chọn file.
                this@MainActivity.filePathCallback?.onReceiveValue(null)
                this@MainActivity.filePathCallback = filePathCallback

                val intent: Intent? = fileChooserParams?.createIntent()
                if (intent == null) {
                    this@MainActivity.filePathCallback = null
                    return false
                }
                return try {
                    fileChooserLauncher.launch(intent)
                    true
                } catch (e: Exception) {
                    this@MainActivity.filePathCallback = null
                    Toast.makeText(
                        this@MainActivity,
                        "Không mở được hộp chọn file: ${e.message}",
                        Toast.LENGTH_LONG
                    ).show()
                    false
                }
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(
                view: WebView?,
                url: String?,
                favicon: android.graphics.Bitmap?
            ) {
                errorLayout.visibility = View.GONE
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame == true) {
                    showError(error?.description?.toString() ?: "Không tải được trang")
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                progressBar.visibility = View.GONE
            }
        }

        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            downloadFile(url, userAgent, contentDisposition, mimeType)
        }
    }

    private fun downloadFile(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?
    ) {
        val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
        val request = DownloadManager.Request(Uri.parse(url)).apply {
            setTitle(fileName)
            setDescription("Đang tải $fileName")
            setNotificationVisibility(
                DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
            )
            setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            CookieManager.getInstance().getCookie(url)?.let { cookie ->
                if (cookie.isNotEmpty()) addRequestHeader("Cookie", cookie)
            }
            if (!userAgent.isNullOrEmpty()) addRequestHeader("User-Agent", userAgent)
        }
        val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        try {
            manager.enqueue(request)
            Toast.makeText(this, "Đang tải $fileName…", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Không tải được file: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun showError(message: String) {
        errorText.text =
            "Không kết nối được tới máy chủ build-jar.\n\n$message\n\n" +
                "Hãy chắc chắn:\n" +
                "• Máy chủ đang chạy và điện thoại truy cập được địa chỉ $serverUrl\n" +
                "• Địa chỉ đúng (menu ⋮ → \"Đổi địa chỉ máy chủ\")"
        errorLayout.visibility = View.VISIBLE
    }

    override fun onCreateOptionsMenu(menu: Menu?): Boolean {
        menuInflater.inflate(R.menu.main_menu, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_server_url -> {
                showServerUrlDialog()
                true
            }
            R.id.action_reload -> {
                webView.reload()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun showServerUrlDialog() {
        val input = EditText(this).apply {
            setText(serverUrl)
            setSelection(text.length)
            hint = "https://your-server:8000"
        }
        AlertDialog.Builder(this)
            .setTitle("Địa chỉ máy chủ build-jar")
            .setMessage(
                "Ví dụ: http://192.168.1.10:8000 (cùng mạng LAN) hoặc " +
                    "https://build.example.com. Điện thoại phải truy cập được địa chỉ này."
            )
            .setView(input)
            .setPositiveButton("Lưu") { _, _ ->
                val value = normalizeUrl(input.text?.toString().orEmpty())
                if (value == null) {
                    Toast.makeText(
                        this,
                        "Địa chỉ không hợp lệ (cần bắt đầu bằng http:// hoặc https://)",
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    serverUrl = value
                    Toast.makeText(
                        this,
                        "Đã lưu máy chủ: $value",
                        Toast.LENGTH_SHORT
                    ).show()
                    webView.loadUrl(value)
                }
            }
            .setNegativeButton("Huỷ", null)
            .show()
    }

    private fun normalizeUrl(raw: String): String? {
        var url = raw.trim()
        if (url.isEmpty()) return null
        if (!url.contains("://")) url = "http://$url"
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        return url.trimEnd('/')
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }

    companion object {
        private const val PREFS_NAME = "buildjar_settings"
        private const val KEY_SERVER_URL = "server_url"

        // Mặc định cho máy ảo Android Studio (10.0.2.2 = host của emulator).
        // Trên điện thoại thật: đổi trong menu ⋮ → "Đổi địa chỉ máy chủ".
        private const val DEFAULT_SERVER_URL = "http://10.0.2.2:8000"
    }
}
