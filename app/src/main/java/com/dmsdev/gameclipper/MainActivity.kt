package com.dmsdev.gameclipper

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private var selectedVideoUri: Uri? = null
    private lateinit var tvVideoInfo: TextView
    private lateinit var tvStatus: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var clipsContainer: LinearLayout

    private lateinit var etBaseUrl: EditText
    private lateinit var etApiKey: EditText
    private lateinit var etModelId: EditText
    private lateinit var spinnerGame: Spinner
    private lateinit var spinnerDuration: Spinner

    private val gamesList = listOf("Mobile Legends", "PUBG Mobile", "Free Fire", "Game Umum")
    private val durationOptions = listOf(15, 30, 45)

    private val pickVideoLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            selectedVideoUri = uri
            tvVideoInfo.text = "Video dipilih:\n${uri.lastPathSegment ?: uri.toString()}"
            tvStatus.text = "Siap dianalisis. Tekan tombol 'Analisis Momen'."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val bgDark = Color.parseColor("#0D1117")
        val cardBg = Color.parseColor("#161B22")
        val accentBlue = Color.parseColor("#2F81F7")
        val accentGreen = Color.parseColor("#238636")
        val textPrimary = Color.parseColor("#F0F6FC")
        val textSecondary = Color.parseColor("#8B949E")

        val scroll = ScrollView(this).apply {
            setBackgroundColor(bgDark)
            isFillViewport = true
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(32))
        }
        scroll.addView(root)

        // Header
        root.addView(TextView(this).apply {
            text = "DMSdev Game Clipper"
            textSize = 22f
            setTypeface(null, Typeface.BOLD)
            setTextColor(textPrimary)
        })
        root.addView(TextView(this).apply {
            text = "Auto Clip 9:16 Lokal + Universal AI Hook"
            textSize = 13f
            setTextColor(textSecondary)
            setPadding(0, dp(2), 0, dp(16))
        })

        // Card 1: Pilih Video
        val videoCard = makeCard(cardBg)
        tvVideoInfo = TextView(this).apply {
            text = "Belum ada rekaman game dipilih"
            textSize = 14f
            setTextColor(textPrimary)
        }
        videoCard.addView(tvVideoInfo)

        val btnPick = makeButton("1. Pilih Video Gameplay dari Galeri", accentBlue).apply {
            setOnClickListener { pickVideoLauncher.launch("video/*") }
        }
        videoCard.addView(btnPick, marginTopParams(dp(10)))

        // Pilihan Durasi & Game
        val rowOpts = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        spinnerGame = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, gamesList)
            setBackgroundColor(Color.parseColor("#21262D"))
        }
        val savedGameIdx = gamesList.indexOf(UniversalAiService.getGameName(this))
        if (savedGameIdx >= 0) spinnerGame.setSelection(savedGameIdx)

        spinnerDuration = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                durationOptions.map { "$it Detik" }
            )
            setSelection(1) // Default 30 detik
            setBackgroundColor(Color.parseColor("#21262D"))
        }
        rowOpts.addView(spinnerGame, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.2f).apply {
            marginEnd = dp(8)
        })
        rowOpts.addView(spinnerDuration, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        videoCard.addView(rowOpts)

        val btnAnalyze = makeButton("2. Analisis Momen (Audio + AI)", accentGreen).apply {
            setOnClickListener { runAnalysis() }
        }
        videoCard.addView(btnAnalyze, marginTopParams(dp(12)))
        root.addView(videoCard)

        // Status & Progress
        tvStatus = TextView(this).apply {
            text = "Status: Menunggu video..."
            textSize = 13f
            setTextColor(Color.parseColor("#58A6FF"))
            setPadding(dp(4), dp(12), dp(4), dp(6))
        }
        root.addView(tvStatus)

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
        }
        root.addView(progressBar)

        // Container hasil rekomendasi klip
        clipsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(16))
        }
        root.addView(clipsContainer)

        // Card 2: Pengaturan Universal AI
        val aiCard = makeCard(cardBg)
        aiCard.addView(TextView(this).apply {
            text = "Pengaturan Universal AI (Opsional / Online)"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(textPrimary)
        })
        aiCard.addView(TextView(this).apply {
            text = "Kosongkan API Key jika ingin mode 100% offline."
            textSize = 12f
            setTextColor(textSecondary)
            setPadding(0, dp(2), 0, dp(8))
        })

        // Preset buttons
        val presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val presets = listOf(
            Triple("OpenRouter", "https://openrouter.ai/api/v1", "google/gemini-2.5-flash"),
            Triple("Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile"),
            Triple("Lokal", "http://127.0.0.1:8080/v1", "qwen2.5-3b")
        )
        for ((label, url, model) in presets) {
            val b = Button(this).apply {
                text = label
                textSize = 11f
                setTextColor(textPrimary)
                setBackgroundColor(Color.parseColor("#21262D"))
                setOnClickListener {
                    etBaseUrl.setText(url)
                    etModelId.setText(model)
                    Toast.makeText(this@MainActivity, "Preset $label diterapkan", Toast.LENGTH_SHORT).show()
                }
            }
            presetRow.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(4)
            })
        }
        aiCard.addView(presetRow)

        etBaseUrl = makeInput("Base URL (https://.../v1)", UniversalAiService.getBaseUrl(this))
        etApiKey = makeInput("API Key (sk-...)", UniversalAiService.getApiKey(this)).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        etModelId = makeInput("Model ID", UniversalAiService.getModelId(this))

        aiCard.addView(etBaseUrl, marginTopParams(dp(8)))
        aiCard.addView(etApiKey, marginTopParams(dp(8)))
        aiCard.addView(etModelId, marginTopParams(dp(8)))

        val btnSaveAi = makeButton("Simpan Pengaturan AI", Color.parseColor("#30363D")).apply {
            setOnClickListener {
                UniversalAiService.saveConfig(
                    this@MainActivity,
                    etBaseUrl.text.toString(),
                    etApiKey.text.toString(),
                    etModelId.text.toString(),
                    spinnerGame.selectedItem.toString()
                )
                Toast.makeText(this@MainActivity, "Konfigurasi AI tersimpan!", Toast.LENGTH_SHORT).show()
            }
        }
        aiCard.addView(btnSaveAi, marginTopParams(dp(10)))
        root.addView(aiCard)

        setContentView(scroll)
    }

    private fun runAnalysis() {
        val uri = selectedVideoUri
        if (uri == null) {
            Toast.makeText(this, "Pilih video gameplay dulu!", Toast.LENGTH_SHORT).show()
            return
        }

        UniversalAiService.saveConfig(
            this,
            etBaseUrl.text.toString(),
            etApiKey.text.toString(),
            etModelId.text.toString(),
            spinnerGame.selectedItem.toString()
        )

        val durationSec = durationOptions[spinnerDuration.selectedItemPosition]
        clipsContainer.removeAllViews()
        progressBar.visibility = View.VISIBLE
        progressBar.isIndeterminate = true
        tvStatus.text = "Memindai gelombang suara gameplay & meminta saran AI..."

        lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val audioCandidates = AudioHighlightDetector.detectHighlights(
                        context = this@MainActivity,
                        videoUri = uri,
                        clipDurationSec = durationSec,
                        maxClips = 4
                    )
                    UniversalAiService.refineWithAi(this@MainActivity, audioCandidates)
                }

                progressBar.isIndeterminate = false
                progressBar.visibility = View.GONE
                tvStatus.text = "Selesai: ${result.statusNote}"
                renderClipCards(uri, result.segments)
            } catch (e: Exception) {
                progressBar.isIndeterminate = false
                progressBar.visibility = View.GONE
                tvStatus.text = "Error analisis: ${e.message}"
            }
        }
    }

    private fun renderClipCards(videoUri: Uri, segments: List<HighlightSegment>) {
        clipsContainer.removeAllViews()
        val cardBg = Color.parseColor("#161B22")
        val textPrimary = Color.parseColor("#F0F6FC")
        val textSecondary = Color.parseColor("#8B949E")

        segments.forEachIndexed { index, seg ->
            val card = makeCard(cardBg)

            val titleTv = TextView(this).apply {
                text = "#${index + 1} ${seg.title}  [Skor ${seg.score}]"
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(textPrimary)
            }
            val timeTv = TextView(this).apply {
                val startStr = UniversalAiService.formatTime(seg.startMs)
                val endStr = UniversalAiService.formatTime(seg.endMs)
                text = "Durasi: $startStr - $endStr • ${seg.reason}"
                textSize = 12f
                setTextColor(textSecondary)
                setPadding(0, dp(4), 0, dp(8))
            }

            val btnExport = makeButton("Render 9:16 & Simpan ke Galeri", Color.parseColor("#238636")).apply {
                setOnClickListener {
                    exportSingleClip(videoUri, seg, this)
                }
            }

            card.addView(titleTv)
            card.addView(timeTv)
            card.addView(btnExport)
            clipsContainer.addView(card, marginTopParams(dp(10)))
        }
    }

    private fun exportSingleClip(videoUri: Uri, seg: HighlightSegment, triggerBtn: Button) {
        triggerBtn.isEnabled = false
        triggerBtn.text = "Merender 0%..."
        progressBar.visibility = View.VISIBLE
        progressBar.isIndeterminate = false
        progressBar.progress = 0
        tvStatus.text = "Merender klip '${seg.title}' ke format vertikal 9:16..."

        lifecycleScope.launch {
            try {
                val savedPath = VideoClipperEngine.exportVerticalClip(
                    context = this@MainActivity,
                    sourceUri = videoUri,
                    startMs = seg.startMs,
                    endMs = seg.endMs,
                    outputFileName = seg.title,
                    onProgress = { pct ->
                        runOnUiThread {
                            progressBar.progress = pct
                            triggerBtn.text = "Merender $pct%..."
                        }
                    }
                )
                progressBar.visibility = View.GONE
                triggerBtn.isEnabled = true
                triggerBtn.text = "Tersimpan di Galeri ✓"
                tvStatus.text = "Berhasil disimpan ke: $savedPath"
                Toast.makeText(this@MainActivity, "Tersimpan di $savedPath", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                progressBar.visibility = View.GONE
                triggerBtn.isEnabled = true
                triggerBtn.text = "Coba Render Ulang"
                tvStatus.text = "Gagal render: ${e.message}"
            }
        }
    }

    private fun makeCard(bgColor: Int): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(14), dp(14), dp(14))
        background = GradientDrawable().apply {
            setColor(bgColor)
            cornerRadius = dp(12).toFloat()
            setStroke(dp(1), Color.parseColor("#30363D"))
        }
    }

    private fun makeButton(label: String, bgColor: Int): Button = Button(this).apply {
        text = label
        isAllCaps = false
        setTextColor(Color.WHITE)
        setTypeface(null, Typeface.BOLD)
        background = GradientDrawable().apply {
            setColor(bgColor)
            cornerRadius = dp(8).toFloat()
        }
    }

    private fun makeInput(hintText: String, initialValue: String): EditText = EditText(this).apply {
        hint = hintText
        setText(initialValue)
        setTextColor(Color.parseColor("#F0F6FC"))
        setHintTextColor(Color.parseColor("#6E7681"))
        textSize = 13f
        setPadding(dp(12), dp(10), dp(12), dp(10))
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#0D1117"))
            cornerRadius = dp(8).toFloat()
            setStroke(dp(1), Color.parseColor("#30363D"))
        }
    }

    private fun marginTopParams(topPx: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = topPx
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
