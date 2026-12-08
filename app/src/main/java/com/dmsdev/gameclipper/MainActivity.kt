package com.dmsdev.gameclipper

import android.animation.ValueAnimator
import android.content.ContentUris
import android.content.Intent
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private var selectedVideoUri: Uri? = null
    private var currentTab = 0
    private var isSidebarOpen = false

    private lateinit var tvVideoInfo: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvAiBadge: TextView
    private lateinit var tvSidebarAiStatus: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var clipsContainer: LinearLayout
    private lateinit var savedClipsContainer: LinearLayout

    private lateinit var pageStudio: ScrollView
    private lateinit var pageGallery: ScrollView
    private lateinit var pageAi: ScrollView

    private lateinit var navPillIndicator: View
    private val navTabViews = mutableListOf<LinearLayout>()
    private val navTabLabels = mutableListOf<TextView>()
    private val sidebarItemViews = mutableListOf<LinearLayout>()

    private lateinit var sidebarOverlay: View
    private lateinit var sidebarPanel: LinearLayout

    private lateinit var etBaseUrl: EditText
    private lateinit var etApiKey: EditText
    private lateinit var etModelId: EditText
    private lateinit var spinnerGame: Spinner
    private lateinit var spinnerDuration: Spinner

    private val gamesList = listOf("Mobile Legends", "PUBG Mobile", "Free Fire", "Game Umum")
    private val durationOptions = listOf(15, 30, 45)

    // Palet Obsidian Dark + Liquid Glass
    private val colObsidian = Color.parseColor("#05070B")
    private val colCardGlass = Color.parseColor("#B80C121E")
    private val colGlassDeep = Color.parseColor("#D9090E18")
    private val colCyanGlow = Color.parseColor("#38BDF8")
    private val colBlueAccent = Color.parseColor("#2563EB")
    private val colGreenAccent = Color.parseColor("#16A34A")
    private val colTextPrimary = Color.parseColor("#F8FAFC")
    private val colTextMuted = Color.parseColor("#94A3B8")

    private val pickVideoLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            selectedVideoUri = uri
            tvVideoInfo.text = "Video siap diproses:\n${uri.lastPathSegment ?: uri.toString()}"
            tvStatus.text = "Status: Siap dianalisis. Ketuk 'Analisis Momen'."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Full Edge-to-Edge Obsidian Dark (hilangkan bar ungu terang sistem)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.TRANSPARENT
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        val rootFrame = FrameLayout(this).apply {
            setBackgroundColor(colObsidian)
        }

        // Glow ambient halus di latar belakang agar efek liquid glass terlihat hidup
        val ambientGlow = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.parseColor("#221D4ED8"),
                    Color.parseColor("#0C38BDF8"),
                    Color.TRANSPARENT
                )
            )
        }
        rootFrame.addView(ambientGlow, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            dp(280)
        ))

        // Main Vertical Container (Top Glass Bar + Content Pages)
        val mainColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        rootFrame.addView(mainColumn, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        // 1. TOP LIQUID GLASS HEADER
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = createLiquidGlassDrawable(
                fillColor = Color.parseColor("#CC080C14"),
                cornerRadiusDp = 0f,
                topRimColor = Color.TRANSPARENT,
                bottomRimColor = Color.parseColor("#2EFFFFFF")
            )
        }

        val btnMenu = TextView(this).apply {
            text = "☰"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(colTextPrimary)
            background = createLiquidGlassDrawable(
                fillColor = Color.parseColor("#331E293B"),
                cornerRadiusDp = 12f
            )
            setOnClickListener { toggleSidebar(true) }
        }
        topBar.addView(btnMenu, LinearLayout.LayoutParams(dp(42), dp(42)))

        val titleStack = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(8), 0)
        }
        titleStack.addView(TextView(this).apply {
            text = "DMSdev Clipper"
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(colTextPrimary)
        })
        titleStack.addView(TextView(this).apply {
            text = "Liquid Glass Studio • 9:16"
            textSize = 11f
            setTextColor(colTextMuted)
        })
        topBar.addView(titleStack, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        tvAiBadge = TextView(this).apply {
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(colCyanGlow)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = createLiquidGlassDrawable(
                fillColor = Color.parseColor("#2438BDF8"),
                cornerRadiusDp = 20f,
                topRimColor = Color.parseColor("#6638BDF8"),
                bottomRimColor = Color.parseColor("#2238BDF8")
            )
            setOnClickListener { switchTab(2) }
        }
        topBar.addView(tvAiBadge)
        mainColumn.addView(topBar)

        // 2. PAGES CONTAINER (Studio / Klip / Mesin AI)
        val pagesHolder = FrameLayout(this)
        mainColumn.addView(pagesHolder, LinearLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))

        pageStudio = buildStudioPage()
        pageGallery = buildGalleryPage()
        pageAi = buildAiPage()

        pagesHolder.addView(pageStudio)
        pagesHolder.addView(pageGallery)
        pagesHolder.addView(pageAi)

        // 3. FLOATING LIQUID GLASS BOTTOM NAVBAR
        val bottomNavWrapper = FrameLayout(this).apply {
            setPadding(dp(18), dp(8), dp(18), dp(14))
        }

        val navGlassShell = FrameLayout(this).apply {
            background = createLiquidGlassDrawable(
                fillColor = colGlassDeep,
                cornerRadiusDp = 28f,
                topRimColor = Color.parseColor("#66FFFFFF"),
                bottomRimColor = Color.parseColor("#2638BDF8")
            )
            elevation = dp(12).toFloat()
        }

        // Layer blur backdrop khusus Android 12+ (Nubia Neo 2 5G)
        val navBlurLayer = View(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#AA0B1220"))
                cornerRadius = dp(28).toFloat()
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRenderEffect(RenderEffect.createBlurEffect(24f, 24f, Shader.TileMode.CLAMP))
            }
        }
        navGlassShell.addView(navBlurLayer, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            dp(62)
        ))

        // Kapsul aktif Liquid Glass yang meluncur saat tab diklik
        navPillIndicator = View(this).apply {
            background = createLiquidGlassDrawable(
                fillColor = Color.parseColor("#3838BDF8"),
                cornerRadiusDp = 22f,
                topRimColor = Color.parseColor("#99FFFFFF"),
                bottomRimColor = Color.parseColor("#4438BDF8")
            )
        }
        val pillParams = FrameLayout.LayoutParams(dp(96), dp(48)).apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            marginStart = dp(7)
        }
        navGlassShell.addView(navPillIndicator, pillParams)

        val navRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }

        val navItems = listOf(
            "🎬" to "Studio",
            "📁" to "Klip",
            "⚡" to "Mesin AI"
        )
        navItems.forEachIndexed { idx, (icon, label) ->
            val tabBtn = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(4), dp(4), dp(4))
                setOnClickListener { switchTab(idx) }
            }
            val tvIcon = TextView(this).apply {
                text = icon
                textSize = 15f
                gravity = Gravity.CENTER
            }
            val tvLabel = TextView(this).apply {
                text = label
                textSize = 11f
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (idx == 0) colTextPrimary else colTextMuted)
            }
            tabBtn.addView(tvIcon)
            tabBtn.addView(tvLabel)
            navTabViews.add(tabBtn)
            navTabLabels.add(tvLabel)
            navRow.addView(tabBtn, LinearLayout.LayoutParams(0, dp(50), 1f))
        }

        navGlassShell.addView(navRow, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            dp(62)
        ))
        bottomNavWrapper.addView(navGlassShell, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            dp(62)
        ))

        rootFrame.addView(bottomNavWrapper, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM
        ))

        // 4. LIQUID GLASS SIDEBAR DRAWER + SCRIM OVERLAY
        sidebarOverlay = View(this).apply {
            setBackgroundColor(Color.parseColor("#B3020408"))
            visibility = View.GONE
            alpha = 0f
            setOnClickListener { toggleSidebar(false) }
        }
        rootFrame.addView(sidebarOverlay, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        sidebarPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(24), dp(18), dp(24))
            background = createLiquidGlassDrawable(
                fillColor = Color.parseColor("#E6070B14"),
                cornerRadiusDp = 24f,
                topRimColor = Color.parseColor("#55FFFFFF"),
                bottomRimColor = Color.parseColor("#3338BDF8")
            )
            elevation = dp(20).toFloat()
            visibility = View.GONE
            translationX = -dp(290).toFloat()
        }

        val sbHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(16))
        }
        val sbBrand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        sbBrand.addView(TextView(this).apply {
            text = "DMSdev Studio"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(colTextPrimary)
        })
        sbBrand.addView(TextView(this).apply {
            text = "Game Auto Clipper v1.2"
            textSize = 12f
            setTextColor(colCyanGlow)
        })
        sbHeader.addView(sbBrand, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val btnCloseSb = TextView(this).apply {
            text = "✕"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(colTextPrimary)
            background = createLiquidGlassDrawable(Color.parseColor("#331E293B"), 12f)
            setOnClickListener { toggleSidebar(false) }
        }
        sbHeader.addView(btnCloseSb, LinearLayout.LayoutParams(dp(38), dp(38)))
        sidebarPanel.addView(sbHeader)

        // Status Card di dalam Sidebar
        val sbStatusCard = makeGlassCard(Color.parseColor("#221E293B"))
        tvSidebarAiStatus = TextView(this).apply {
            textSize = 12f
            setTextColor(colTextPrimary)
        }
        sbStatusCard.addView(tvSidebarAiStatus)
        sidebarPanel.addView(sbStatusCard)

        sidebarPanel.addView(TextView(this).apply {
            text = "NAVIGASI LIQUID GLASS"
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setTextColor(colTextMuted)
            setPadding(dp(4), dp(18), 0, dp(8))
        })

        val sidebarEntries = listOf(
            "🎬  Studio Pemotong Klip",
            "📁  Galeri Hasil Render",
            "⚡  Konfigurasi Universal AI"
        )
        sidebarEntries.forEachIndexed { idx, title ->
            val itemRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(13), dp(14), dp(13))
                setOnClickListener {
                    switchTab(idx)
                    toggleSidebar(false)
                }
            }
            val tv = TextView(this).apply {
                text = title
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(colTextPrimary)
            }
            itemRow.addView(tv)
            sidebarItemViews.add(itemRow)
            sidebarPanel.addView(itemRow, marginTopParams(dp(6)))
        }

        sidebarPanel.addView(View(this), LinearLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        sidebarPanel.addView(TextView(this).apply {
            text = "Render 9:16 Lokal • Hardware Media3\nBuilt by DMSdev"
            textSize = 11f
            setTextColor(colTextMuted)
            setPadding(dp(4), dp(8), 0, 0)
        })

        val sbLayoutParams = FrameLayout.LayoutParams(
            dp(275),
            FrameLayout.LayoutParams.MATCH_PARENT,
            Gravity.START
        ).apply {
            setMargins(dp(10), dp(10), 0, dp(10))
        }
        rootFrame.addView(sidebarPanel, sbLayoutParams)

        // Atur Safe Area Insets (Status Bar & Navigation Gesture Bar)
        ViewCompat.setOnApplyWindowInsetsListener(rootFrame) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            topBar.setPadding(dp(16), sysBars.top + dp(10), dp(16), dp(12))
            bottomNavWrapper.setPadding(dp(18), dp(8), dp(18), sysBars.bottom + dp(12))
            sidebarPanel.setPadding(dp(18), sysBars.top + dp(18), dp(18), sysBars.bottom + dp(18))
            insets
        }

        // Back button menutup sidebar dulu jika terbuka
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isSidebarOpen) {
                    toggleSidebar(false)
                } else if (currentTab != 0) {
                    switchTab(0)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        setContentView(rootFrame)
        refreshAiBadges()
        switchTab(0, animate = false)
    }

    private fun buildStudioPage(): ScrollView {
        val scroll = ScrollView(this).apply { isFillViewport = true }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(110))
        }
        scroll.addView(container)

        val videoCard = makeGlassCard(colCardGlass)
        tvVideoInfo = TextView(this).apply {
            text = "Belum ada rekaman gameplay dipilih"
            textSize = 14f
            setTextColor(colTextPrimary)
        }
        videoCard.addView(tvVideoInfo)

        val btnPick = makeGlassButton("1. Pilih Video Gameplay dari Galeri", colBlueAccent).apply {
            setOnClickListener { pickVideoLauncher.launch("video/*") }
        }
        videoCard.addView(btnPick, marginTopParams(dp(12)))

        val rowOpts = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }

        val gameBox = FrameLayout(this).apply {
            background = createLiquidGlassDrawable(Color.parseColor("#CC0D1422"), 12f)
            setPadding(dp(6), dp(2), dp(6), dp(2))
        }
        spinnerGame = Spinner(this).apply {
            adapter = createDarkSpinnerAdapter(gamesList)
        }
        val savedGameIdx = gamesList.indexOf(UniversalAiService.getGameName(this))
        if (savedGameIdx >= 0) spinnerGame.setSelection(savedGameIdx)
        gameBox.addView(spinnerGame)

        val durBox = FrameLayout(this).apply {
            background = createLiquidGlassDrawable(Color.parseColor("#CC0D1422"), 12f)
            setPadding(dp(6), dp(2), dp(6), dp(2))
        }
        spinnerDuration = Spinner(this).apply {
            adapter = createDarkSpinnerAdapter(durationOptions.map { "$it Detik" })
            setSelection(1)
        }
        durBox.addView(spinnerDuration)

        rowOpts.addView(gameBox, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.25f).apply {
            marginEnd = dp(8)
        })
        rowOpts.addView(durBox, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        videoCard.addView(rowOpts)

        val btnAnalyze = makeGlassButton("2. Analisis Momen (Audio + AI)", colGreenAccent).apply {
            setOnClickListener { runAnalysis() }
        }
        videoCard.addView(btnAnalyze, marginTopParams(dp(12)))
        container.addView(videoCard)

        tvStatus = TextView(this).apply {
            text = "Status: Menunggu rekaman gameplay..."
            textSize = 13f
            setTextColor(colCyanGlow)
            setPadding(dp(4), dp(14), dp(4), dp(6))
        }
        container.addView(tvStatus)

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
        }
        container.addView(progressBar)

        clipsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        container.addView(clipsContainer)

        return scroll
    }

    private fun buildGalleryPage(): ScrollView {
        val scroll = ScrollView(this).apply { isFillViewport = true }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(110))
        }
        scroll.addView(container)

        val headerCard = makeGlassCard(colCardGlass)
        headerCard.addView(TextView(this).apply {
            text = "Galeri Klip Tersimpan"
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(colTextPrimary)
        })
        headerCard.addView(TextView(this).apply {
            text = "Lokasi: Movies/GameClipper (Format Vertikal 9:16)"
            textSize = 12f
            setTextColor(colTextMuted)
            setPadding(0, dp(2), 0, dp(10))
        })
        val btnRefresh = makeGlassButton("Muat Ulang Daftar Klip", Color.parseColor("#1E293B")).apply {
            setOnClickListener { loadSavedClips() }
        }
        headerCard.addView(btnRefresh)
        container.addView(headerCard)

        savedClipsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        container.addView(savedClipsContainer)

        return scroll
    }

    private fun buildAiPage(): ScrollView {
        val scroll = ScrollView(this).apply { isFillViewport = true }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(110))
        }
        scroll.addView(container)

        val aiCard = makeGlassCard(colCardGlass)
        aiCard.addView(TextView(this).apply {
            text = "Universal AI Engine"
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(colTextPrimary)
        })
        aiCard.addView(TextView(this).apply {
            text = "Mendukung OpenRouter, Groq, OpenCode, atau server lokal. Kosongkan API Key untuk mode 100% offline."
            textSize = 12f
            setTextColor(colTextMuted)
            setPadding(0, dp(4), 0, dp(12))
        })

        val presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val presets = listOf(
            Triple("OpenRouter", "https://openrouter.ai/api/v1", "google/gemini-2.5-flash"),
            Triple("Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile"),
            Triple("Lokal", "http://127.0.0.1:8080/v1", "qwen2.5-3b")
        )
        presets.forEachIndexed { i, (label, url, model) ->
            val b = Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(colTextPrimary)
                background = createLiquidGlassDrawable(Color.parseColor("#331E293B"), 10f)
                setOnClickListener {
                    etBaseUrl.setText(url)
                    etModelId.setText(model)
                    Toast.makeText(this@MainActivity, "Preset $label diterapkan", Toast.LENGTH_SHORT).show()
                }
            }
            presetRow.addView(b, LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                if (i < presets.lastIndex) marginEnd = dp(6)
            })
        }
        aiCard.addView(presetRow)

        etBaseUrl = makeGlassInput("Base URL (https://.../v1)", UniversalAiService.getBaseUrl(this))
        etApiKey = makeGlassInput("API Key (sk-...)", UniversalAiService.getApiKey(this)).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        etModelId = makeGlassInput("Model ID", UniversalAiService.getModelId(this))

        aiCard.addView(etBaseUrl, marginTopParams(dp(10)))
        aiCard.addView(etApiKey, marginTopParams(dp(10)))
        aiCard.addView(etModelId, marginTopParams(dp(10)))

        val btnSaveAi = makeGlassButton("Simpan Pengaturan AI", colBlueAccent).apply {
            setOnClickListener {
                UniversalAiService.saveConfig(
                    this@MainActivity,
                    etBaseUrl.text.toString(),
                    etApiKey.text.toString(),
                    etModelId.text.toString(),
                    spinnerGame.selectedItem.toString()
                )
                refreshAiBadges()
                Toast.makeText(this@MainActivity, "Konfigurasi AI disimpan!", Toast.LENGTH_SHORT).show()
            }
        }
        aiCard.addView(btnSaveAi, marginTopParams(dp(14)))
        container.addView(aiCard)

        return scroll
    }

    private fun switchTab(index: Int, animate: Boolean = true) {
        currentTab = index
        pageStudio.visibility = if (index == 0) View.VISIBLE else View.GONE
        pageGallery.visibility = if (index == 1) View.VISIBLE else View.GONE
        pageAi.visibility = if (index == 2) View.VISIBLE else View.GONE

        if (index == 1) loadSavedClips()

        navTabLabels.forEachIndexed { idx, tv ->
            tv.setTextColor(if (idx == index) colTextPrimary else colTextMuted)
        }

        sidebarItemViews.forEachIndexed { idx, row ->
            row.background = if (idx == index) {
                createLiquidGlassDrawable(
                    fillColor = Color.parseColor("#3338BDF8"),
                    cornerRadiusDp = 14f,
                    topRimColor = Color.parseColor("#77FFFFFF"),
                    bottomRimColor = Color.parseColor("#3338BDF8")
                )
            } else {
                null
            }
        }

        // Animasi kapsul Liquid Glass meluncur ke tab terpilih
        if (navTabViews.isNotEmpty()) {
            navTabViews[index].post {
                val targetView = navTabViews[index]
                val targetX = targetView.x
                val targetW = targetView.width
                val lp = navPillIndicator.layoutParams
                if (lp.width != targetW && targetW > 0) {
                    lp.width = targetW
                    navPillIndicator.layoutParams = lp
                }
                if (animate) {
                    navPillIndicator.animate()
                        .x(targetX)
                        .setDuration(280L)
                        .setInterpolator(OvershootInterpolator(0.95f))
                        .start()
                } else {
                    navPillIndicator.x = targetX
                }
            }
        }
    }

    private fun toggleSidebar(open: Boolean) {
        if (isSidebarOpen == open) return
        isSidebarOpen = open
        val offscreenX = -dp(300).toFloat()

        if (open) {
            sidebarOverlay.visibility = View.VISIBLE
            sidebarPanel.visibility = View.VISIBLE
            sidebarOverlay.animate().alpha(1f).setDuration(220L).start()
            sidebarPanel.animate()
                .translationX(0f)
                .setDuration(260L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        } else {
            sidebarOverlay.animate().alpha(0f).setDuration(200L).withEndAction {
                sidebarOverlay.visibility = View.GONE
            }.start()
            sidebarPanel.animate()
                .translationX(offscreenX)
                .setDuration(220L)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction {
                    sidebarPanel.visibility = View.GONE
                }.start()
        }
    }

    private fun refreshAiBadges() {
        val url = UniversalAiService.getBaseUrl(this)
        val key = UniversalAiService.getApiKey(this)
        val model = UniversalAiService.getModelId(this)
        val isLocal = url.contains("127.0.0.1") || url.contains("localhost")

        if (key.isBlank() && !isLocal) {
            tvAiBadge.text = "● Offline"
            tvSidebarAiStatus.text = "Mode Mesin: Offline Audio Peak\nIsi API Key di tab Mesin AI untuk hook otomatis."
        } else {
            val tag = if (isLocal) "Lokal AI" else "AI Aktif"
            tvAiBadge.text = "⚡ $tag"
            tvSidebarAiStatus.text = "Mode Mesin: $tag\nModel: $model"
        }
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
        refreshAiBadges()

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
        segments.forEachIndexed { index, seg ->
            val card = makeGlassCard(colCardGlass)

            val titleTv = TextView(this).apply {
                text = "#${index + 1} ${seg.title}  •  Skor ${seg.score}"
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(colTextPrimary)
            }
            val timeTv = TextView(this).apply {
                val startStr = UniversalAiService.formatTime(seg.startMs)
                val endStr = UniversalAiService.formatTime(seg.endMs)
                text = "$startStr - $endStr  |  ${seg.reason}"
                textSize = 12f
                setTextColor(colTextMuted)
                setPadding(0, dp(4), 0, dp(10))
            }

            val btnExport = makeGlassButton("Render 9:16 & Simpan ke Galeri", colGreenAccent).apply {
                setOnClickListener { exportSingleClip(videoUri, seg, this) }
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
        tvStatus.text = "Merender '${seg.title}' ke format vertikal 9:16..."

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

    private fun loadSavedClips() {
        savedClipsContainer.removeAllViews()
        lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) {
                val list = mutableListOf<Triple<Uri, String, String>>()
                val projection = arrayOf(
                    MediaStore.Video.Media._ID,
                    MediaStore.Video.Media.DISPLAY_NAME,
                    MediaStore.Video.Media.DURATION,
                    MediaStore.Video.Media.SIZE
                )
                val selection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?"
                } else {
                    "${MediaStore.Video.Media.DATA} LIKE ?"
                }
                val args = arrayOf("%GameClipper%")
                contentResolver.query(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    projection,
                    selection,
                    args,
                    "${MediaStore.Video.Media.DATE_ADDED} DESC"
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                    val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                    val durCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                    val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(idCol)
                        val name = cursor.getString(nameCol) ?: "clip.mp4"
                        val durMs = cursor.getLong(durCol)
                        val sizeMb = cursor.getLong(sizeCol) / (1024.0 * 1024.0)
                        val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                        val meta = String.format(Locale.US, "Durasi %s • %.1f MB", UniversalAiService.formatTime(durMs), sizeMb)
                        list.add(Triple(uri, name, meta))
                    }
                }
                list
            }

            if (items.isEmpty()) {
                val emptyCard = makeGlassCard(colCardGlass)
                emptyCard.addView(TextView(this@MainActivity).apply {
                    text = "Belum ada klip yang dirender. Potong video dulu di tab Studio!"
                    textSize = 13f
                    setTextColor(colTextMuted)
                })
                savedClipsContainer.addView(emptyCard)
                return@launch
            }

            for ((uri, name, meta) in items) {
                val card = makeGlassCard(colCardGlass)
                card.addView(TextView(this@MainActivity).apply {
                    text = name
                    textSize = 14f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(colTextPrimary)
                })
                card.addView(TextView(this@MainActivity).apply {
                    text = meta
                    textSize = 12f
                    setTextColor(colTextMuted)
                    setPadding(0, dp(3), 0, dp(10))
                })

                val actionRow = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
                val btnPlay = makeGlassButton("▶ Putar", colBlueAccent).apply {
                    setOnClickListener {
                        val intent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, "video/mp4")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(Intent.createChooser(intent, "Putar Klip"))
                    }
                }
                val btnShare = makeGlassButton("Bagikan", Color.parseColor("#1E293B")).apply {
                    setOnClickListener {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "video/mp4"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(Intent.createChooser(intent, "Bagikan ke TikTok / Sosmed"))
                    }
                }
                actionRow.addView(btnPlay, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(8) })
                actionRow.addView(btnShare, LinearLayout.LayoutParams(0, dp(40), 1f))
                card.addView(actionRow)
                savedClipsContainer.addView(card, marginTopParams(dp(10)))
            }
        }
    }

    private fun createDarkSpinnerAdapter(items: List<String>): ArrayAdapter<String> {
        return object : ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getView(position, convertView, parent) as TextView
                v.setTextColor(colTextPrimary)
                v.textSize = 13f
                return v
            }

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getDropDownView(position, convertView, parent) as TextView
                v.setBackgroundColor(Color.parseColor("#0D1320"))
                v.setTextColor(colTextPrimary)
                v.setPadding(dp(14), dp(12), dp(14), dp(12))
                return v
            }
        }.apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
    }

    private fun createLiquidGlassDrawable(
        fillColor: Int,
        cornerRadiusDp: Float,
        topRimColor: Int = Color.parseColor("#4DFFFFFF"),
        bottomRimColor: Int = Color.parseColor("#1F38BDF8")
    ): LayerDrawable {
        val radiusPx = dp(cornerRadiusDp.toInt()).toFloat()

        val baseGlass = GradientDrawable().apply {
            setColor(fillColor)
            cornerRadius = radiusPx
        }

        val specularSheen = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                Color.parseColor("#1FFFFFFF"),
                Color.parseColor("#0538BDF8"),
                Color.parseColor("#0DFFFFFF")
            )
        ).apply {
            cornerRadius = radiusPx
            setStroke(dp(1), topRimColor)
        }

        val innerRim = GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            cornerRadius = radiusPx
            setStroke(dp(1), bottomRimColor)
        }

        return LayerDrawable(arrayOf(baseGlass, specularSheen, innerRim))
    }

    private fun makeGlassCard(bgColor: Int): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))
        background = createLiquidGlassDrawable(bgColor, 18f)
    }

    private fun makeGlassButton(label: String, tintColor: Int): Button = Button(this).apply {
        text = label
        isAllCaps = false
        setTextColor(Color.WHITE)
        setTypeface(null, Typeface.BOLD)
        background = createLiquidGlassDrawable(
            fillColor = tintColor,
            cornerRadiusDp = 12f,
            topRimColor = Color.parseColor("#66FFFFFF"),
            bottomRimColor = Color.parseColor("#22000000")
        )
    }

    private fun makeGlassInput(hintText: String, initialValue: String): EditText = EditText(this).apply {
        hint = hintText
        setText(initialValue)
        setTextColor(colTextPrimary)
        setHintTextColor(Color.parseColor("#64748B"))
        textSize = 13f
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = createLiquidGlassDrawable(
            fillColor = Color.parseColor("#CC070B13"),
            cornerRadiusDp = 12f,
            topRimColor = Color.parseColor("#33FFFFFF"),
            bottomRimColor = Color.parseColor("#1838BDF8")
        )
    }

    private fun marginTopParams(topPx: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = topPx
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
