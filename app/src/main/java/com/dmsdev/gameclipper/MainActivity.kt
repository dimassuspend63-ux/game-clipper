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
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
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
    private val tabs = listOf("Studio", "Klip", "Tanya AI", "Mesin AI")
    private var mode = ClipMode.GAME
    private var videoUri: Uri? = null
    private var videoMs = 0L
    private var duration = 30
    private var count = 3
    private var fill = true
    private var busy = false
    private var tab = 0
    private var segments = mutableListOf<HighlightSegment>()
    private lateinit var badge: TextView
    private lateinit var videoLabel: TextView
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var watermark: EditText
    private lateinit var prompt: EditText
    private lateinit var cards: LinearLayout
    private lateinit var saved: LinearLayout
    private lateinit var pages: List<ScrollView>
    private lateinit var navItems: List<TextView>
    private lateinit var navBar: FrameLayout
    private lateinit var indicator: View
    private lateinit var overlay: FrameLayout
    private lateinit var back: OnBackPressedCallback

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !busy) setVideo(uri, "Video galeri")
    }
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        toast(if (it) "Izin diberikan, ulangi render" else "Izin ditolak")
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
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = false
        buildUi()
        back = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() = sidebar(false)
        }
        onBackPressedDispatcher.addCallback(this, back)
        updateBadge()
        select(0)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun glass(fillColor: String = "#14FFFFFF", stroke: String = "#26FFFFFF") = GradientDrawable().apply {
        setColor(Color.parseColor(fillColor))
        cornerRadius = dp(20).toFloat()
        setStroke(dp(1), Color.parseColor(stroke))
    }

    private fun text(value: String, size: Float = 14f, color: Int = Color.WHITE) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (size >= 16f) typeface = Typeface.DEFAULT_BOLD
    }

    private fun button(value: String, onClick: () -> Unit) = text(value, 13f).apply {
        gravity = Gravity.CENTER
        minHeight = dp(46)
        setPadding(dp(8), dp(8), dp(8), dp(8))
        background = glass()
        setOnClickListener { onClick() }
    }

    private fun input(hintText: String, value: String = "", lines: Int = 1) = EditText(this).apply {
        hint = hintText
        setText(value)
        textSize = 14f
        setTextColor(Color.WHITE)
        setHintTextColor(muted)
        background = glass()
        setPadding(dp(14), dp(12), dp(14), dp(12))
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        if (lines > 1) {
            inputType = inputType or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = lines
            gravity = Gravity.TOP
        }
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun card() = column().apply {
        background = glass()
        setPadding(dp(14), dp(12), dp(14), dp(14))
    }

    private fun LinearLayout.add(view: View, top: Int = 10) =
        addView(view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) })

    private fun row(views: List<View>) = LinearLayout(this).apply {
        views.forEach { addView(it, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) }) }
    }

    private fun chips(options: List<String>, start: Int, onSelect: (Int) -> Unit): Pair<LinearLayout, (Int) -> Unit> {
        val views = mutableListOf<TextView>()
        val paint: (Int) -> Unit = { active ->
            views.forEachIndexed { i, v ->
                v.background = if (i == active) glass("#334DE1FF", "#4DE1FF") else glass()
            }
        }
        options.forEachIndexed { i, name ->
            views.add(button(name) {
                if (!busy) {
                    paint(i)
                    onSelect(i)
                }
            })
        }
        paint(start)
        return row(views) to paint
    }

    private fun buildUi() {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#05070B")) }
        pages = listOf(studio(), savedPage(), askPage(), enginePage()).map { content ->
            ScrollView(this).apply {
                clipToPadding = false
                addView(content)
            }
        }
        pages.forEach { root.addView(it, FrameLayout.LayoutParams(-1, -1)) }

        val top = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = glass("#E6111620")
            setPadding(dp(14), dp(6), dp(12), dp(6))
        }
        top.addView(text("☰", 22f).apply { setOnClickListener { sidebar(true) } }, LinearLayout.LayoutParams(dp(44), -2))
        top.addView(text("DMSdev Clipper", 17f), LinearLayout.LayoutParams(0, -2, 1f))
        badge = text("", 11f, accent)
        top.addView(badge)
        root.addView(top, FrameLayout.LayoutParams(-1, dp(56), Gravity.TOP))

        navBar = FrameLayout(this).apply { background = glass("#F0111620") }
        indicator = View(this).apply { background = glass("#334DE1FF", "#664DE1FF") }
        navBar.addView(indicator, FrameLayout.LayoutParams(0, dp(50), Gravity.CENTER_VERTICAL))
        navItems = tabs.mapIndexed { i, name ->
            text(name, 12f, muted).apply {
                gravity = Gravity.CENTER
                setOnClickListener { select(i) }
            }
        }
        val navRow = LinearLayout(this)
        navItems.forEach { navRow.addView(it, LinearLayout.LayoutParams(0, -1, 1f)) }
        navBar.addView(navRow, FrameLayout.LayoutParams(-1, -1))
        root.addView(navBar, FrameLayout.LayoutParams(-1, dp(62), Gravity.BOTTOM))
        navBar.addOnLayoutChangeListener { _, l, _, r, _, _, _, _, _ ->
            val width = (r - l) / tabs.size
            indicator.post {
                indicator.layoutParams = indicator.layoutParams.apply { this.width = width - dp(8) }
                indicator.translationX = (tab * width + dp(4)).toFloat()
            }
        }

        overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#E0020409"))
            visibility = View.GONE
            setOnClickListener { sidebar(false) }
        }
        val panel = column().apply {
            background = glass("#F5090E1A", "#4D38BDF8")
            isClickable = true
        }
        panel.add(text("DMSdev Game Clipper", 20f, accent))
        tabs.forEachIndexed { i, name ->
            panel.add(button(name) {
                select(i)
                sidebar(false)
            }, 14)
        }
        overlay.addView(panel, FrameLayout.LayoutParams(dp(280), -1, Gravity.START))
        root.addView(overlay, FrameLayout.LayoutParams(-1, -1))

        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            top.layoutParams = (top.layoutParams as FrameLayout.LayoutParams).apply {
                setMargins(dp(12), bars.top + dp(8), dp(12), 0)
            }
            navBar.layoutParams = (navBar.layoutParams as FrameLayout.LayoutParams).apply {
                setMargins(dp(12), 0, dp(12), bars.bottom + dp(8))
            }
            pages.forEach {
                it.setPadding(dp(16), bars.top + dp(76), dp(16), maxOf(bars.bottom + dp(90), ime + dp(16)))
            }
            panel.setPadding(dp(18), bars.top + dp(18), dp(18), bars.bottom + dp(18))
            insets
        }
        setContentView(root)
    }

    private fun studio(): LinearLayout {
        val c = column()
        val games = listOf("MLBB", "FF", "PUBGM", "HoK", "Umum")
        val gameRow = chips(games, games.indexOf(ai.gameName).coerceAtLeast(0)) { ai.gameName = games[it] }.first
        val screen = chips(listOf("9:16 Full Zoom", "9:16 Fit/Sedang"), 0) { fill = it == 0 }
        val times = listOf(10, 15, 30, 45)
        val durations = chips(times.map { "${it}s" }, 2) { duration = times[it] }
        c.add(chips(listOf("🎮 Game", "😂 Meme / EXE", "🎙️ Podcast"), 0) {
            mode = listOf(ClipMode.GAME, ClipMode.MEME_EXE, ClipMode.PODCAST)[it]
            fill = mode != ClipMode.PODCAST
            if (mode == ClipMode.MEME_EXE) {
                duration = 15
                durations.second(1)
            }
            screen.second(if (fill) 0 else 1)
            gameRow.visibility = if (mode != ClipMode.PODCAST) View.VISIBLE else View.GONE
            segments.clear()
            showCards()
        }.first, 0)

        val source = card()
        val link = input("Link YouTube / TikTok")
        source.add(link, 0)
        source.add(row(listOf(
            button("Tempel") {
                val clip = clipboard().primaryClip
                if (clip != null && clip.itemCount > 0) link.setText(clip.getItemAt(0).coerceToText(this))
            },
            button("Unduh & Analisis URL") { download(link.text.toString()) }
        )))
        source.add(button("Pilih Video Galeri") { if (!busy) picker.launch(arrayOf("video/*")) })
        videoLabel = text("Belum ada video", 12f, muted)
        source.add(videoLabel)
        c.add(source)

        c.add(gameRow)
        c.add(durations.first)
        c.add(text("Jumlah klip", 12f, muted))
        c.add(chips(listOf("2", "3", "4", "5"), 1) { count = it + 2 }.first, 4)
        c.add(screen.first)
        watermark = input("Watermark", ai.watermarkText)
        c.add(watermark)
        prompt = input("Prompt / Arahan Khusus ke AI (Opsional)", "", 3)
        c.add(prompt)
        c.add(button("Analisis Momen") { analyze() })
        c.add(button("Render Semua Klip") { render(segments.toList()) })
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { visibility = View.GONE }
        c.add(progress)
        status = text("Pilih video untuk mulai", 12f, muted)
        c.add(status)
        cards = column()
        c.add(cards)
        return c
    }

    private fun savedPage(): LinearLayout {
        val c = column()
        c.add(button("Muat Ulang") { loadSaved() }, 0)
        saved = column()
        c.add(saved)
        return c
    }

    private fun askPage(): LinearLayout {
        val c = column()
        c.add(text("Tanya AI", 24f), 0)
        val question = input("Tulis prompt bebas", "", 4)
        val examples = listOf(
            "Ide Hook Viral" to "Beri 5 ide hook viral bahasa Indonesia untuk klip gaming, maks 8 kata.",
            "Judul Meme .EXE" to "Beri 8 ide judul meme .exe MLBB yang receh, huruf kapital, maks 7 kata.",
            "Hashtag Gaming" to "Sarankan 10 hashtag TikTok untuk konten gaming Indonesia."
        )
        c.add(row(examples.map { (name, value) -> button(name) { question.setText(value) } }))
        c.add(question)
        val answer = text("Jawaban AI muncul di sini").apply {
            background = glass()
            setPadding(dp(14), dp(14), dp(14), dp(14))
            setTextIsSelectable(true)
        }
        var reply = ""
        var waiting = false
        c.add(button("Kirim ke AI") {
            val value = question.text.toString().trim()
            if (value.isEmpty() || waiting) return@button
            waiting = true
            reply = ""
            answer.text = "Menunggu AI..."
            lifecycleScope.launch {
                val (ok, result) = ai.askPrompt(this@MainActivity, value)
                reply = if (ok) result else ""
                answer.text = result
                waiting = false
            }
        })
        c.add(answer)
        c.add(button("Salin Jawaban") { if (reply.isEmpty()) toast("Belum ada jawaban") else copy(reply) })
        return c
    }

    private fun enginePage(): LinearLayout {
        val c = column()
        c.add(text("Mesin AI", 24f), 0)
        val base = input("Base URL", ai.baseUrl)
        val keys = input("API Key, satu per baris", ai.apiKey, 3)
        val model = input("Ketuk untuk pilih model", ai.modelId)
        model.isFocusable = false
        model.setOnClickListener { pickModel(base, keys, model) }
        val cobalt = input("Cobalt Downloader URL", ai.cobaltUrl)
        fun preset(url: String, id: String) {
            base.setText(url)
            model.setText(id)
        }
        c.add(row(listOf(
            button("OpenRouter") { preset(UniversalAiService.DEFAULT_BASE_URL, UniversalAiService.DEFAULT_MODEL) },
            button("Groq") { preset("https://api.groq.com/openai/v1", "openai/gpt-oss-120b") },
            button("Lokal") { preset("http://127.0.0.1:8080/v1", "qwen2.5-3b") }
        )))
        listOf("Base URL" to base, "Multi-API Key" to keys, "Model ID" to model, "Cobalt URL" to cobalt)
            .forEach { (name, field) ->
                c.add(text(name, 12f, muted))
                c.add(field, 4)
                if (field === model) {
                    listOf("openrouter/free", "google/gemma-4-31b-it:free", "nvidia/nemotron-3-ultra-550b-a55b:free", "openai/gpt-oss-120b")
                        .forEach { id -> c.add(button(id) { model.setText(id) }, 6) }
                }
            }
        val result = text("", 13f, accent)
        fun save() {
            ai.baseUrl = base.text.toString()
            ai.apiKey = keys.text.toString()
            ai.modelId = model.text.toString()
            ai.cobaltUrl = cobalt.text.toString()
            updateBadge()
        }
        c.add(button("Tes Koneksi AI") {
            save()
            result.text = "Mengetes..."
            lifecycleScope.launch { result.text = ai.testConnection(this@MainActivity).second }
        })
        c.add(button("Simpan") {
            save()
            toast("Tersimpan")
        })
        c.add(result)
        return c
    }

    private fun pickModel(base: EditText, keys: EditText, model: EditText) {
        val url = base.text.toString()
        val key = keys.text.toString().split('\n', ',').map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: ""
        toast("Mengambil daftar model...")
        lifecycleScope.launch {
            try {
                val models = ai.listModels(url, key)
                if (models.isEmpty()) return@launch toast("Daftar model kosong")
                AlertDialog.Builder(this@MainActivity)
                    .setTitle(if (url.contains("openrouter.ai")) "Model gratis" else "Pilih model")
                    .setItems(models.toTypedArray()) { _, i -> model.setText(models[i]) }
                    .show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Gagal ambil model: ${e.message}")
            }
        }
    }

    private fun updateBadge() {
        badge.text = if (ai.isConfigured()) "● AI diatur" else "○ Mode lokal"
    }

    private fun select(index: Int) {
        tab = index
        pages.forEachIndexed { i, p -> p.visibility = if (i == index) View.VISIBLE else View.GONE }
        navItems.forEachIndexed { i, v -> v.setTextColor(if (i == index) Color.WHITE else muted) }
        indicator.animate().translationX((index * navBar.width / tabs.size + dp(4)).toFloat()).setDuration(250).start()
        if (index == 1) loadSaved()
    }

    private fun sidebar(open: Boolean) {
        overlay.visibility = if (open) View.VISIBLE else View.GONE
        back.isEnabled = open
    }

    private fun setVideo(uri: Uri, title: String) {
        videoUri = uri
        videoMs = detector.readDurationMs(uri)
        segments.clear()
        showCards()
        videoLabel.text = "$title • ${time(videoMs)}"
        status.text = "Siap dianalisis"
    }

    private fun task(label: String, block: suspend () -> Unit) {
        if (busy) return toast("Tunggu proses selesai")
        busy = true
        progress.progress = 0
        progress.visibility = View.VISIBLE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        status.text = label
        lifecycleScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status.post { status.text = "Gagal: ${e.message}" }
            } finally {
                busy = false
                progress.visibility = View.GONE
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    private fun download(link: String) {
        if (link.isBlank()) return toast("Tempel link dulu")
        task("Mencari video...") {
            val (uri, title) = VideoDownloaderService(applicationContext).download(link) { done, _, percent ->
                runOnUiThread {
                    progress.progress = percent
                    status.text = "Mengunduh ${done / 1048576} MB ($percent%)"
                }
            }
            setVideo(uri, title)
            find(uri)
        }
    }

    private fun analyze() {
        val uri = videoUri ?: return toast("Pilih video dulu")
        task("Menganalisis...") { find(uri) }
    }

    private suspend fun find(uri: Uri) {
        val currentMode = mode
        val found = detector.detect(uri, duration, count, currentMode) { percent ->
            runOnUiThread { progress.progress = percent }
        }
        status.post { status.text = "Membuat judul & caption..." }
        val result = ai.enhance(found, currentMode, prompt.text.toString())
        segments = result.segments.toMutableList()
        showCards()
        status.post { status.text = "${segments.size} klip • ${result.message}" }
    }

    private fun render(list: List<HighlightSegment>) {
        val uri = videoUri ?: return toast("Pilih video dulu")
        if (list.isEmpty()) return toast("Analisis dulu")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        val mark = watermark.text.toString().trim()
        ai.watermarkText = mark
        val currentMode = mode
        val currentFill = fill
        task("Merender...") {
            list.forEachIndexed { i, segment ->
                engine.render(uri, segment, mark, currentFill, currentMode) { percent ->
                    progress.progress = percent
                    status.text = "Render ${i + 1}/${list.size}: $percent%"
                }
            }
            status.text = "${list.size} klip tersimpan di Movies/GameClipper"
        }
    }

    private fun shift(index: Int, delta: Long) {
        if (busy) return
        val s = segments[index]
        val length = s.endMs - s.startMs
        val start = (s.startMs + delta).coerceIn(0L, maxOf(0L, videoMs - length))
        segments[index] = s.copy(startMs = start, endMs = start + length)
        showCards()
    }

    private fun showCards() {
        cards.removeAllViews()
        segments.forEachIndexed { i, s ->
            val box = card()
            box.add(text(s.title, 16f), 0)
            box.add(text("${time(s.startMs)} - ${time(s.endMs)} • Skor ${s.score}", 13f, accent), 4)
            box.add(text(s.reason, 12f, muted), 4)
            box.add(row(listOf(button("-3s") { shift(i, -3000L) }, button("+3s") { shift(i, 3000L) })))
            box.add(row(listOf(button("Salin Caption") { copy(s.caption) }, button("Render 9:16") { render(listOf(s)) })))
            cards.add(box)
        }
    }

    private fun loadSaved() {
        lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) { runCatching { query() }.getOrDefault(emptyList()) }
            saved.removeAllViews()
            if (items.isEmpty()) saved.add(text("Belum ada klip", 13f, muted))
            items.forEach { (uri, name) ->
                val box = card()
                box.add(text(name), 0)
                box.add(row(listOf(
                    button("Putar") {
                        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        runCatching { startActivity(intent) }.onFailure { toast("Tidak ada pemutar") }
                    },
                    button("Bagikan") {
                        val intent = Intent(Intent.ACTION_SEND).setType("video/mp4")
                            .putExtra(Intent.EXTRA_STREAM, uri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        intent.clipData = ClipData.newRawUri("video", uri)
                        startActivity(Intent.createChooser(intent, "Bagikan"))
                    }
                )))
                saved.add(box)
            }
        }
    }

    private fun query(): List<Pair<Uri, String>> {
        val modern = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        @Suppress("DEPRECATION")
        val field = if (modern) MediaStore.Video.Media.RELATIVE_PATH else MediaStore.Video.Media.DATA
        val base = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val result = mutableListOf<Pair<Uri, String>>()
        contentResolver.query(
            base,
            arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME),
            "$field LIKE ?",
            arrayOf("%Movies/GameClipper%"),
            "${MediaStore.Video.Media.DATE_ADDED} DESC"
        )?.use {
            while (it.moveToNext()) {
                result.add(ContentUris.withAppendedId(base, it.getLong(0)) to (it.getString(1) ?: "klip.mp4"))
            }
        }
        return result
    }

    private fun clipboard() = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    private fun copy(value: String) {
        clipboard().setPrimaryClip(ClipData.newPlainText("teks", value))
        toast("Disalin")
    }

    private fun time(ms: Long) = "%02d:%02d".format(ms / 60000, ms / 1000 % 60)

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
