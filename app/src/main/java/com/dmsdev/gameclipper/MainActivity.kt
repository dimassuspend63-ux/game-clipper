package com.dmsdev.gameclipper

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var ai: UniversalAiService
    private lateinit var detector: AudioHighlightDetector
    private lateinit var engine: VideoClipperEngine

    private val accent = Color.parseColor("#4DE1FF")
    private val muted = Color.parseColor("#8B95A7")
    private val obsidian = Color.parseColor("#05070B")
    private val tabNames = listOf("Studio", "Klip", "Mesin AI")

    private var videoUri: Uri? = null
    private var videoDurationMs = 0L
    private var clipDurationSec = 30
    private var maxClips = 3
    private var fillZoom = true
    private var busy = false
    private var segments = mutableListOf<HighlightSegment>()
    private var currentTab = 0

    private lateinit var badge: TextView
    private lateinit var videoLabel: TextView
    private lateinit var statusText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var watermarkInput: EditText
    private lateinit var clipContainer: LinearLayout
    private lateinit var savedContainer: LinearLayout
    private lateinit var pages: List<ScrollView>
    private lateinit var navItems: List<TextView>
    private lateinit var navBar: FrameLayout
    private lateinit var indicator: View
    private lateinit var scrim: View
    private lateinit var sidebar: LinearLayout
    private lateinit var backCallback: OnBackPressedCallback

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !busy) {
            runCatching {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            videoUri = uri
            videoDurationMs = detector.readDurationMs(uri)
            segments.clear()
            renderCards()
            videoLabel.text = "Video terpilih • ${time(videoDurationMs)}"
            statusText.text = "Siap dianalisis"
        }
    }

    private val storagePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        toast(if (granted) "Izin diberikan, tekan render lagi" else "Izin penyimpanan ditolak")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        ai = UniversalAiService(this)
        detector = AudioHighlightDetector(applicationContext)
        engine = VideoClipperEngine(applicationContext)
        supportActionBar?.hide()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.TRANSPARENT
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        buildUi()
        backCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() = closeSidebar()
        }
        onBackPressedDispatcher.addCallback(this, backCallback)
        updateBadge()
        selectTab(0)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun glass(radius: Int, fill: String = "#14FFFFFF", stroke: String = "#26FFFFFF") =
        GradientDrawable().apply {
            setColor(Color.parseColor(fill))
            cornerRadius = dp(radius).toFloat()
            setStroke(dp(1), Color.parseColor(stroke))
        }

    private fun label(text: String, size: Float = 14f, color: Int = Color.WHITE, bold: Boolean = false) =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun button(text: String, primary: Boolean = false, onClick: () -> Unit) =
        label(text, 14f, if (primary) obsidian else Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(46)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = if (primary) glass(16, "#4DE1FF", "#80FFFFFF") else glass(16)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    private fun input(hintText: String, value: String, multi: Boolean = false) = EditText(this).apply {
        hint = hintText
        setText(value)
        setTextColor(Color.WHITE)
        setHintTextColor(muted)
        textSize = 14f
        background = glass(14)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        if (multi) {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            minLines = 3
            gravity = Gravity.TOP
        } else {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun LinearLayout.add(view: View, top: Int = 10) {
        addView(view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) })
    }

    private fun row(vararg views: View) = LinearLayout(this).apply {
        views.forEachIndexed { index, view ->
            addView(view, LinearLayout.LayoutParams(0, -2, 1f).apply { if (index > 0) marginStart = dp(8) })
        }
    }

    private fun chips(options: List<String>, selected: Int, onSelect: (Int) -> Unit): LinearLayout {
        val views = mutableListOf<TextView>()
        fun paint(active: Int) {
            views.forEachIndexed { i, v ->
                v.background = if (i == active) glass(14, "#334DE1FF", "#4DE1FF") else glass(14)
            }
        }
        options.forEachIndexed { index, option ->
            views.add(button(option) {
                if (!busy) {
                    paint(index)
                    onSelect(index)
                }
            })
        }
        paint(selected)
        return row(*views.toTypedArray())
    }

    private fun page(content: LinearLayout) = ScrollView(this).apply {
        clipToPadding = false
        isVerticalScrollBarEnabled = false
        addView(content, ViewGroup.LayoutParams(-1, -2))
    }

    private fun buildUi() {
        val root = FrameLayout(this).apply { setBackgroundColor(obsidian) }
        pages = listOf(page(studioPage()), page(savedPage()), page(enginePage()))
        pages.forEach { root.addView(it, FrameLayout.LayoutParams(-1, -1)) }

        val topBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = glass(24, "#CC111620")
            setPadding(dp(8), dp(6), dp(12), dp(6))
        }
        val menu = label("☰", 22f).apply {
            gravity = Gravity.CENTER
            contentDescription = "Menu"
            setOnClickListener { openSidebar() }
        }
        topBar.addView(menu, LinearLayout.LayoutParams(dp(44), dp(44)))
        topBar.addView(label("DMSdev Clipper", 17f, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        badge = label("", 11f, accent, true).apply {
            background = glass(12)
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }
        topBar.addView(badge)
        root.addView(topBar, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        navBar = FrameLayout(this).apply { background = glass(32, "#E6111620") }
        indicator = View(this).apply { background = glass(26, "#334DE1FF", "#664DE1FF") }
        navBar.addView(indicator, FrameLayout.LayoutParams(0, dp(52), Gravity.CENTER_VERTICAL))
        navItems = tabNames.mapIndexed { index, name ->
            label(name, 13f, muted, true).apply {
                gravity = Gravity.CENTER
                setOnClickListener { selectTab(index) }
            }
        }
        val navRow = LinearLayout(this)
        navItems.forEach { navRow.addView(it, LinearLayout.LayoutParams(0, -1, 1f)) }
        navBar.addView(navRow, FrameLayout.LayoutParams(-1, -1))
        root.addView(navBar, FrameLayout.LayoutParams(-1, dp(64), Gravity.BOTTOM))
        navBar.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            val width = (right - left) / 3
            indicator.post {
                indicator.layoutParams = indicator.layoutParams.apply { this.width = width - dp(12) }
                indicator.translationX = (currentTab * width + dp(6)).toFloat()
            }
        }

        scrim = View(this).apply {
            setBackgroundColor(Color.parseColor("#E0020409"))
            visibility = View.GONE
            setOnClickListener { closeSidebar() }
        }
        root.addView(scrim, FrameLayout.LayoutParams(-1, -1))
        sidebar = column().apply {
            background = glass(28, "#F5090E1A", "#4D38BDF8")
            isClickable = true
            visibility = View.GONE
        }
        sidebar.add(label("DMSdev", 24f, accent, true))
        sidebar.add(label("Game Clipper", 13f, muted), 0)
        tabNames.forEachIndexed { index, name ->
            sidebar.add(button(name) {
                selectTab(index)
                closeSidebar()
            }, 16)
        }
        root.addView(sidebar, FrameLayout.LayoutParams(dp(270), -1, Gravity.START))

        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            topBar.layoutParams = (topBar.layoutParams as FrameLayout.LayoutParams).apply {
                setMargins(dp(12) + bars.left, bars.top + dp(8), dp(12) + bars.right, 0)
            }
            navBar.layoutParams = (navBar.layoutParams as FrameLayout.LayoutParams).apply {
                setMargins(dp(16) + bars.left, 0, dp(16) + bars.right, bars.bottom + dp(10))
            }
            pages.forEach {
                it.setPadding(
                    dp(16) + bars.left,
                    bars.top + dp(78),
                    dp(16) + bars.right,
                    maxOf(bars.bottom + dp(96), ime + dp(16))
                )
            }
            sidebar.setPadding(dp(20), bars.top + dp(20), dp(20), bars.bottom + dp(20))
            insets
        }
        setContentView(root)
    }

    private fun studioPage(): LinearLayout {
        val content = column()
        content.add(label("Studio", 26f, bold = true), 0)
        videoLabel = label("Belum ada video", 13f, muted)
        content.add(videoLabel)
        val link = input("Link YouTube / TikTok", "")
        content.add(link)
        content.add(
            row(
                button("Tempel") {
                    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val clip = clipboard.primaryClip
                    if (clip != null && clip.itemCount > 0) link.setText(clip.getItemAt(0).coerceToText(this))
                },
                button("Unduh & Analisis URL", true) { downloadAndAnalyze(link.text.toString()) }
            )
        )
        content.add(button("Pilih Video Galeri") {
            if (!busy) picker.launch(arrayOf("video/*"))
        })

        val games = listOf("Mobile Legends", "Free Fire", "PUBG Mobile", "Honor of Kings", "Umum")
        val gameNames = listOf("MLBB", "FF", "PUBGM", "HoK", "Umum")
        content.add(label("Game", 13f, muted), 16)
        content.add(chips(gameNames, games.indexOf(ai.gameName).coerceAtLeast(0)) { ai.gameName = games[it] }, 6)

        val durations = listOf(15, 30, 45)
        content.add(label("Durasi klip", 13f, muted), 16)
        content.add(chips(durations.map { "$it detik" }, 1) { clipDurationSec = durations[it] }, 6)

        content.add(label("Jumlah klip", 13f, muted), 16)
        content.add(chips(listOf("2", "3", "4", "5"), 1) { maxClips = it + 2 }, 6)
        content.add(label("Mode layar", 13f, muted), 16)
        content.add(chips(listOf("9:16 Full Zoom", "9:16 Fit"), 0) { fillZoom = it == 0 }, 6)
        content.add(label("Watermark", 13f, muted), 16)
        watermarkInput = input("@channelmu", ai.watermarkText)
        content.add(watermarkInput, 6)

        content.add(button("Analisis Momen (Audio + AI)", true) { analyze() }, 18)
        content.add(button("Render Semua Klip") { renderClips(segments.toList()) })
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
        }
        content.add(progressBar)
        statusText = label("Pilih video untuk mulai", 13f, muted)
        content.add(statusText)
        clipContainer = column()
        content.add(clipContainer)
        return content
    }

    private fun savedPage(): LinearLayout {
        val content = column()
        content.add(label("Klip Tersimpan", 26f, bold = true), 0)
        content.add(button("Muat Ulang") { loadSaved() })
        savedContainer = column()
        content.add(savedContainer)
        return content
    }

    private fun enginePage(): LinearLayout {
        val content = column()
        content.add(label("Mesin AI", 26f, bold = true), 0)
        val base = input("Base URL", ai.baseUrl)
        val keys = input("API Key (satu per baris)", ai.apiKey, true)
        val model = input("Model ID", ai.modelId)
        fun preset(url: String, id: String) {
            base.setText(url)
            model.setText(id)
        }
        content.add(
            row(
                button("OpenRouter") { preset(UniversalAiService.DEFAULT_BASE_URL, UniversalAiService.DEFAULT_MODEL) },
                button("Groq") { preset("https://api.groq.com/openai/v1", "llama-3.3-70b-versatile") },
                button("Lokal") { preset("http://127.0.0.1:11434/v1", "llama3.2") }
            )
        )
        content.add(label("Base URL", 13f, muted), 16)
        content.add(base, 6)
        content.add(label("Multi-API Key", 13f, muted), 16)
        content.add(keys, 6)
        content.add(label("Model ID", 13f, muted), 16)
        content.add(model, 6)
        val prefs = getSharedPreferences("universal_ai", Context.MODE_PRIVATE)
        val cobalt = input("Cobalt Downloader URL", prefs.getString("cobalt_url", "https://api.cobalt.tools") ?: "")
        content.add(label("Cobalt Downloader URL", 13f, muted), 16)
        content.add(cobalt, 6)
        content.add(button("Simpan", true) {
            ai.baseUrl = base.text.toString()
            ai.apiKey = keys.text.toString()
            ai.modelId = model.text.toString()
            prefs.edit().putString("cobalt_url", cobalt.text.toString().trim()).apply()
            updateBadge()
            toast("Tersimpan")
        }, 18)
        return content
    }

    private fun updateBadge() {
        badge.text = if (ai.isConfigured()) "● AI siap" else "○ Mode lokal"
    }

    private fun selectTab(index: Int) {
        currentTab = index
        pages.forEachIndexed { i, p -> p.visibility = if (i == index) View.VISIBLE else View.GONE }
        navItems.forEachIndexed { i, item -> item.setTextColor(if (i == index) Color.WHITE else muted) }
        if (navBar.width > 0) {
            indicator.animate()
                .translationX((index * navBar.width / 3 + dp(6)).toFloat())
                .setDuration(260)
                .start()
        }
        if (index == 1) loadSaved()
    }

    private fun openSidebar() {
        scrim.visibility = View.VISIBLE
        sidebar.visibility = View.VISIBLE
        sidebar.translationX = -dp(270).toFloat()
        sidebar.animate().translationX(0f).setDuration(240).withEndAction(null).start()
        backCallback.isEnabled = true
    }

    private fun closeSidebar() {
        backCallback.isEnabled = false
        sidebar.animate().translationX(-dp(270).toFloat()).setDuration(200).withEndAction {
            sidebar.visibility = View.GONE
            scrim.visibility = View.GONE
        }.start()
    }

    private fun setBusy(value: Boolean) {
        busy = value
        progressBar.visibility = if (value) View.VISIBLE else View.GONE
        progressBar.progress = 0
        if (value) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun downloadAndAnalyze(link: String) {
        if (busy) return toast("Tunggu proses selesai")
        if (link.isBlank()) return toast("Tempel link dulu")
        setBusy(true)
        statusText.text = "Mencari video..."
        lifecycleScope.launch {
            var ready = false
            try {
                val (uri, title) = VideoDownloaderService(applicationContext).download(link) { done, total, percent ->
                    runOnUiThread {
                        progressBar.progress = percent
                        val size = if (total > 0) " / ${total / 1048576} MB ($percent%)" else " MB"
                        statusText.text = "Mengunduh ${done / 1048576}$size"
                    }
                }
                val duration = detector.readDurationMs(uri)
                check(duration > 0) { "File video tidak terbaca" }
                videoUri = uri
                videoDurationMs = duration
                segments.clear()
                renderCards()
                videoLabel.text = "$title • ${time(duration)}"
                ready = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                statusText.post { statusText.text = "Unduh gagal: ${e.message}" }
            } finally {
                setBusy(false)
            }
            if (ready) analyze()
        }
    }

    private fun analyze() {
        val uri = videoUri ?: return toast("Pilih video dulu")
        if (busy) return toast("Tunggu proses selesai")
        ai.watermarkText = watermarkInput.text.toString()
        setBusy(true)
        statusText.text = "Menganalisis audio..."
        lifecycleScope.launch {
            try {
                val found = detector.detect(uri, clipDurationSec, maxClips) { percent ->
                    runOnUiThread {
                        progressBar.progress = percent
                        statusText.text = "Menganalisis audio $percent%"
                    }
                }
                statusText.text = "Membuat judul & caption..."
                val result = ai.enhance(found)
                segments = result.segments.toMutableList()
                renderCards()
                statusText.post { statusText.text = "${segments.size} klip • ${result.message}" }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                statusText.post { statusText.text = "Analisis gagal: ${e.message}" }
            } finally {
                setBusy(false)
            }
        }
    }

    private fun renderClips(list: List<HighlightSegment>) {
        val uri = videoUri ?: return toast("Pilih video dulu")
        if (list.isEmpty()) return toast("Analisis momen dulu")
        if (busy) return toast("Tunggu proses selesai")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        val watermark = watermarkInput.text.toString().trim()
        ai.watermarkText = watermark
        setBusy(true)
        lifecycleScope.launch {
            var success = 0
            var lastError = ""
            try {
                list.forEachIndexed { index, segment ->
                    try {
                        engine.render(uri, segment, watermark, fillZoom) { percent ->
                            progressBar.progress = percent
                            statusText.text = "Render ${index + 1}/${list.size}: $percent%"
                        }
                        success++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        lastError = e.message ?: e.javaClass.simpleName
                    }
                }
                statusText.text = "Selesai: $success/${list.size} klip tersimpan" +
                    if (lastError.isNotEmpty()) " • Error: $lastError" else ""
            } finally {
                setBusy(false)
            }
        }
    }

    private fun shift(index: Int, delta: Long) {
        if (busy) return toast("Tunggu proses selesai")
        val segment = segments.getOrNull(index) ?: return
        val length = segment.endMs - segment.startMs
        val start = (segment.startMs + delta).coerceIn(0L, maxOf(0L, videoDurationMs - length))
        segments[index] = segment.copy(startMs = start, endMs = start + length)
        renderCards()
    }

    private fun renderCards() {
        clipContainer.removeAllViews()
        segments.forEachIndexed { index, segment ->
            val card = column().apply {
                background = glass(22)
                setPadding(dp(16), dp(14), dp(16), dp(16))
            }
            card.add(label(segment.title, 17f, bold = true), 0)
            card.add(label("${time(segment.startMs)} - ${time(segment.endMs)} • Skor ${segment.score}", 13f, accent), 4)
            card.add(label(segment.reason, 13f, muted), 4)
            card.add(row(button("-3s") { shift(index, -3000L) }, button("+3s") { shift(index, 3000L) }))
            card.add(
                row(
                    button("Salin Caption") {
                        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("caption", segment.caption))
                        toast("Caption disalin")
                    },
                    button("Render 9:16", true) { renderClips(listOf(segment)) }
                )
            )
            clipContainer.add(card, 12)
        }
    }

    private fun querySaved(): List<Pair<Uri, String>> {
        val modern = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        @Suppress("DEPRECATION")
        val column = if (modern) MediaStore.Video.Media.RELATIVE_PATH else MediaStore.Video.Media.DATA
        val pattern = if (modern) "Movies/GameClipper%" else "%/Movies/GameClipper/%"
        val result = mutableListOf<Pair<Uri, String>>()
        contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME),
            "$column LIKE ?",
            arrayOf(pattern),
            "${MediaStore.Video.Media.DATE_ADDED} DESC"
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cursor.getLong(0))
                val name = cursor.getString(1) ?: "klip.mp4"
                if (name.endsWith(".mp4", true)) result.add(uri to name)
            }
        }
        return result
    }

    private fun loadSaved() {
        lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) { runCatching { querySaved() }.getOrDefault(emptyList()) }
            savedContainer.removeAllViews()
            if (items.isEmpty()) savedContainer.add(label("Belum ada klip tersimpan", 13f, muted))
            items.forEach { (uri, name) ->
                val card = column().apply {
                    background = glass(22)
                    setPadding(dp(16), dp(14), dp(16), dp(16))
                }
                card.add(label(name, 14f, bold = true), 0)
                card.add(row(button("Putar") { play(uri) }, button("Bagikan") { share(uri) }))
                savedContainer.add(card, 12)
            }
        }
    }

    private fun play(uri: Uri) {
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "video/mp4")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { startActivity(intent) }.onFailure { toast("Tidak ada pemutar video") }
    }

    private fun share(uri: Uri) {
        val intent = Intent(Intent.ACTION_SEND)
            .setType("video/mp4")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.clipData = ClipData.newRawUri("video", uri)
        startActivity(Intent.createChooser(intent, "Bagikan klip"))
    }

    private fun time(ms: Long): String {
        val total = ms / 1000
        return String.format(Locale.US, "%02d:%02d", total / 60, total % 60)
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
