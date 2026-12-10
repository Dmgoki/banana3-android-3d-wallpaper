package com.astrae.parallax3d.launcher

import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BitmapFactory
import android.net.Uri
import android.opengl.GLSurfaceView
import android.os.BatteryManager
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.astrae.parallax3d.R
import com.astrae.parallax3d.ai.NanoBananaStudioActivity
import com.astrae.parallax3d.gl.ParallaxSceneRenderer
import com.astrae.parallax3d.sensor.GyroSensorController
import com.astrae.parallax3d.settings.DepthPreset
import com.astrae.parallax3d.settings.ParallaxSettings
import com.astrae.parallax3d.wallpaper.AstraeWallpaperService
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Full-screen Anime RPG Game-Lobby Companion & Optional Android Home Launcher (CATEGORY_HOME).
 * Runs the exact same OpenGL ES 3.0 + Blender 3D Relief + Hardware Gyro engine as the Live Wallpaper,
 * wrapped in an interactive Astrae Oratio / Kurosagi Mio HUD with App Drawer, 3D Tuning & Nano Banana 3 Studio.
 */
class LauncherActivity : AppCompatActivity() {

    private lateinit var settings: ParallaxSettings
    private lateinit var gyro: GyroSensorController
    private lateinit var renderer: ParallaxSceneRenderer
    private lateinit var glView: GLSurfaceView

    private lateinit var hudOverlay: View
    private lateinit var tuningPanel: View
    private lateinit var appDrawerOverlay: View
    private lateinit var dialogueText: TextView
    private lateinit var hudDate: TextView
    private lateinit var hudBatteryText: TextView
    private lateinit var hudBatteryBar: ProgressBar
    private lateinit var hudGyroTelemetry: TextView

    private lateinit var exprCards: List<ImageView>
    private lateinit var appDrawerAdapter: AppDrawerAdapter

    private var typewriterJob: Job? = null
    private var lastTelemetryUiMs = 0L

    private val mioQuotes = listOf(
        "「はいはーい！主任〜、久しぶり〜。あれ〜、初めましてだっけ？」",
        "「ふふっ、古書店朦月堂へようこそ。禁書でもお探しですか、主任？」",
        "「星々の託宣……スマホを傾けると、ほら、向こう側の深淵が見えるでしょ？」"
    )

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            if (level >= 0 && scale > 0) {
                val pct = (level * 100) / scale
                hudBatteryText.text = "SYNC $pct%"
                hudBatteryBar.progress = pct
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableImmersiveEdgeToEdge()
        setContentView(R.layout.activity_launcher)

        settings = ParallaxSettings(this)
        gyro = GyroSensorController(this)
        renderer = ParallaxSceneRenderer(this, gyro, settings)

        glView = findViewById(R.id.glSurfaceView)
        glView.setEGLContextClientVersion(3)
        glView.setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        glView.preserveEGLContextOnPause = true
        glView.setRenderer(renderer)
        glView.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY

        // Interactive 3D touch-tilt & magic spark bursts on the GL canvas!
        glView.setOnTouchListener { v, ev ->
            val nx = (ev.x / v.width.coerceAtLeast(1)).coerceIn(0f, 1f)
            val ny = (ev.y / v.height.coerceAtLeast(1)).coerceIn(0f, 1f)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    renderer.triggerMagicBurst(nx, ny)
                    gyro.applyTouchBias(nx, ny)
                }
                MotionEvent.ACTION_MOVE -> {
                    gyro.applyTouchBias(nx, ny)
                }
            }
            true
        }

        hudOverlay = findViewById(R.id.hudOverlay)
        tuningPanel = findViewById(R.id.tuningPanel)
        appDrawerOverlay = findViewById(R.id.appDrawerOverlay)
        dialogueText = findViewById(R.id.dialogueText)
        hudDate = findViewById(R.id.hudDate)
        hudBatteryText = findViewById(R.id.hudBatteryText)
        hudBatteryBar = findViewById(R.id.hudBatteryBar)
        hudGyroTelemetry = findViewById(R.id.hudGyroTelemetry)

        setupDateAndTelemetry()
        setupExpressions()
        setupActionsAndDock()
        setupTuningPanel()
        setupAppDrawer()
        applyHudVisibility(settings.showGameHud)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    appDrawerOverlay.visibility == View.VISIBLE -> appDrawerOverlay.visibility = View.GONE
                    tuningPanel.visibility == View.VISIBLE -> tuningPanel.visibility = View.GONE
                    else -> {
                        // When running as default Home Launcher, back does not exit
                        if (!isTaskRoot) finish()
                    }
                }
            }
        })
    }

    private fun enableImmersiveEdgeToEdge() {
        // Pure edge-to-edge with transparent system bars (no intrusive Android "Viewing full screen" popup!)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false
    }

    private fun setupDateAndTelemetry() {
        val fmt = SimpleDateFormat("MMM dd // EEE", Locale.US)
        hudDate.text = fmt.format(Date()).uppercase(Locale.US)

        renderer.onTelemetryUpdate = { tx, ty, fps ->
            val now = System.currentTimeMillis()
            if (now - lastTelemetryUiMs >= 100L) {
                lastTelemetryUiMs = now
                val tag = if (gyro.isActive) "GYRO ●" else "SIM ○"
                val line = String.format(Locale.US, "%s %2dFPS  X:%+.2f Y:%+.2f", tag, fps, tx, ty)
                runOnUiThread { hudGyroTelemetry.text = line }
            }
        }
    }

    private fun setupExpressions() {
        exprCards = listOf(
            findViewById(R.id.exprCard1),
            findViewById(R.id.exprCard2),
            findViewById(R.id.exprCard3)
        )
        exprCards.forEachIndexed { idx, img ->
            try {
                assets.open("scenes/kurosagi_mio/expr_${idx + 1}.png").use { stream ->
                    img.setImageBitmap(BitmapFactory.decodeStream(stream))
                }
            } catch (_: Exception) {
            }
            img.setOnClickListener { selectExpression(idx) }
        }
        playTypewriter(mioQuotes[0])
    }

    private fun selectExpression(index: Int) {
        exprCards.forEachIndexed { i, view ->
            view.setBackgroundResource(
                if (i == index) R.drawable.bg_expr_selected else R.drawable.bg_expr_normal
            )
            view.animate()
                .scaleX(if (i == index) 1.08f else 0.96f)
                .scaleY(if (i == index) 1.08f else 0.96f)
                .setDuration(180)
                .start()
        }
        renderer.triggerExpressionPulse()
        playTypewriter(mioQuotes[index % mioQuotes.size])
    }

    private fun playTypewriter(fullText: String) {
        typewriterJob?.cancel()
        typewriterJob = lifecycleScope.launch {
            dialogueText.text = ""
            for (i in 1..fullText.length) {
                dialogueText.text = fullText.substring(0, i)
                delay(24L)
            }
        }
    }

    private fun setupActionsAndDock() {
        findViewById<View>(R.id.btnSetWallpaper).setOnClickListener { openLiveWallpaperPicker() }
        findViewById<View>(R.id.btnStudioNb3).setOnClickListener {
            startActivity(Intent(this, NanoBananaStudioActivity::class.java))
        }
        findViewById<View>(R.id.btnTuning).setOnClickListener {
            tuningPanel.visibility = if (tuningPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        findViewById<View>(R.id.btnToggleHud).setOnClickListener {
            val next = !settings.showGameHud
            settings.showGameHud = next
            applyHudVisibility(next)
        }

        // Bottom Game-Lobby Command Dock (Real Launcher Intents!)
        findViewById<View>(R.id.dockPhone).setOnClickListener {
            safeLaunch(Intent(Intent.ACTION_DIAL))
        }
        findViewById<View>(R.id.dockBrowser).setOnClickListener {
            safeLaunch(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com")))
        }
        findViewById<View>(R.id.dockApps).setOnClickListener {
            appDrawerOverlay.visibility = View.VISIBLE
            tuningPanel.visibility = View.GONE
        }
        findViewById<View>(R.id.dockCamera).setOnClickListener {
            safeLaunch(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
        }
        findViewById<View>(R.id.dockHomeSettings).setOnClickListener {
            safeLaunch(Intent(Settings.ACTION_HOME_SETTINGS))
        }
    }

    private fun openLiveWallpaperPicker() {
        try {
            val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                putExtra(
                    WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    ComponentName(this@LauncherActivity, AstraeWallpaperService::class.java)
                )
            }
            startActivity(intent)
        } catch (_: Exception) {
            safeLaunch(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))
        }
    }

    private fun safeLaunch(intent: Intent) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "対応するアプリが見つかりません", Toast.LENGTH_SHORT).show()
        }
    }

    private fun applyHudVisibility(show: Boolean) {
        hudOverlay.visibility = if (show) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.btnToggleHud).text = if (show) "EYE // CLEAN" else "EYE // HUD"
    }

    private fun setupTuningPanel() {
        findViewById<View>(R.id.btnCloseTuning).setOnClickListener { tuningPanel.visibility = View.GONE }

        val presetButtons = mapOf(
            DepthPreset.LOW to findViewById<Button>(R.id.btnPresetLow),
            DepthPreset.MEDIUM to findViewById<Button>(R.id.btnPresetMed),
            DepthPreset.HIGH to findViewById<Button>(R.id.btnPresetHigh),
            DepthPreset.EXTREME to findViewById<Button>(R.id.btnPresetExtreme)
        )
        fun refreshPresetButtons() {
            val cur = settings.depthPreset
            presetButtons.forEach { (preset, btn) ->
                btn.alpha = if (preset == cur) 1.0f else 0.5f
            }
        }
        presetButtons.forEach { (preset, btn) ->
            btn.setOnClickListener {
                settings.depthPreset = preset
                refreshPresetButtons()
                renderer.triggerExpressionPulse()
            }
        }
        refreshPresetButtons()

        val txtGyro = findViewById<TextView>(R.id.txtGyroLabel)
        val seekGyro = findViewById<SeekBar>(R.id.seekGyro)
        seekGyro.progress = ((settings.gyroSensitivity - 0.25f) * 100f).toInt().coerceIn(0, 200)
        txtGyro.text = String.format(Locale.US, "ジャイロ感度: %.2fx", settings.gyroSensitivity)
        seekGyro.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                val v = 0.25f + p / 100f
                settings.gyroSensitivity = v
                txtGyro.text = String.format(Locale.US, "ジャイロ感度: %.2fx", v)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) = Unit
        })

        val txtRelief = findViewById<TextView>(R.id.txtReliefLabel)
        val seekRelief = findViewById<SeekBar>(R.id.seekRelief)
        seekRelief.progress = (settings.reliefMultiplier * 100f).toInt().coerceIn(0, 200)
        txtRelief.text = String.format(Locale.US, "Blender 3Dリリーフ立体強度: %.2fx", settings.reliefMultiplier)
        seekRelief.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                val v = p / 100f
                settings.reliefMultiplier = v
                txtRelief.text = String.format(Locale.US, "Blender 3Dリリーフ立体強度: %.2fx", v)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) = Unit
        })

        val swAstro = findViewById<SwitchMaterial>(R.id.switchAstrolabe)
        swAstro.isChecked = settings.showAstrolabe3D
        swAstro.setOnCheckedChangeListener { _, checked -> settings.showAstrolabe3D = checked }

        val swEmb = findViewById<SwitchMaterial>(R.id.switchEmblems)
        swEmb.isChecked = settings.showEmblems
        swEmb.setOnCheckedChangeListener { _, checked -> settings.showEmblems = checked }

        val swPart = findViewById<SwitchMaterial>(R.id.switchParticles)
        swPart.isChecked = settings.showParticles
        swPart.setOnCheckedChangeListener { _, checked -> settings.showParticles = checked }

        findViewById<Button>(R.id.btnRecenterGyro).setOnClickListener {
            gyro.recenter()
            Toast.makeText(this, "現在の傾きを中心点にリセットしました", Toast.LENGTH_SHORT).show()
        }
        findViewById<Button>(R.id.btnResetDefaultScene).setOnClickListener {
            settings.activeSceneId = ParallaxSettings.DEFAULT_SCENE_ID
            Toast.makeText(this, "黒鷺澪 (Blender 3D標準) に切り替えました", Toast.LENGTH_SHORT).show()
        }
    }

    private fun setupAppDrawer() {
        val recycler = findViewById<RecyclerView>(R.id.appDrawerRecycler)
        val searchInput = findViewById<EditText>(R.id.searchAppInput)
        findViewById<View>(R.id.btnCloseDrawer).setOnClickListener {
            appDrawerOverlay.visibility = View.GONE
        }

        appDrawerAdapter = AppDrawerAdapter { app ->
            val launchIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                component = ComponentName(app.packageName, app.activityName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            }
            safeLaunch(launchIntent)
            appDrawerOverlay.visibility = View.GONE
        }
        recycler.layoutManager = GridLayoutManager(this, 4)
        recycler.adapter = appDrawerAdapter

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                appDrawerAdapter.filter(s?.toString() ?: "")
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        // Load installed apps asynchronously off UI thread
        lifecycleScope.launch {
            val apps = withContext(Dispatchers.IO) {
                val pm = packageManager
                val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                pm.queryIntentActivities(query, 0)
                    .mapNotNull { ri ->
                        val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                        val cls = ri.activityInfo?.name ?: return@mapNotNull null
                        AppEntry(
                            label = ri.loadLabel(pm).toString(),
                            packageName = pkg,
                            activityName = cls,
                            icon = ri.loadIcon(pm)
                        )
                    }
                    .sortedBy { it.label.lowercase() }
            }
            appDrawerAdapter.submitList(apps)
        }
    }

    override fun onResume() {
        super.onResume()
        gyro.start()
        glView.onResume()
        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    }

    override fun onPause() {
        super.onPause()
        gyro.stop()
        glView.onPause()
        try {
            unregisterReceiver(batteryReceiver)
        } catch (_: Exception) {
        }
    }
}
