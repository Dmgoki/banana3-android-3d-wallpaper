package com.astrae.parallax3d.ai

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.astrae.parallax3d.R
import com.astrae.parallax3d.settings.ParallaxSettings
import kotlinx.coroutines.launch

class NanoBananaStudioActivity : AppCompatActivity() {

    private lateinit var settings: ParallaxSettings
    private lateinit var editApiKey: EditText
    private lateinit var imgPreview: ImageView
    private lateinit var progressBar: ProgressBar
    private lateinit var txtStatus: TextView
    private lateinit var btnGenerate: Button

    private var selectedBitmap: Bitmap? = null

    private val pickImageLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            if (uri != null) {
                try {
                    contentResolver.openInputStream(uri)?.use { stream ->
                        selectedBitmap?.recycle()
                        selectedBitmap = BitmapFactory.decodeStream(stream)
                        imgPreview.setImageBitmap(selectedBitmap)
                        txtStatus.text = "画像を読み込みました。Nano Banana 3 で3D変換できます。"
                    }
                } catch (e: Exception) {
                    Toast.makeText(this, "画像読み込み失敗: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_studio)

        settings = ParallaxSettings(this)
        editApiKey = findViewById(R.id.editApiKey)
        imgPreview = findViewById(R.id.imgSelectedPreview)
        progressBar = findViewById(R.id.studioProgress)
        txtStatus = findViewById(R.id.txtStudioStatus)
        btnGenerate = findViewById(R.id.btnGenerate3D)

        editApiKey.setText(settings.geminiApiKey)

        findViewById<View>(R.id.btnBackStudio).setOnClickListener { finish() }
        findViewById<Button>(R.id.btnPickImage).setOnClickListener {
            pickImageLauncher.launch("image/*")
        }

        btnGenerate.setOnClickListener {
            val apiKey = editApiKey.text.toString().trim()
            if (apiKey.isEmpty()) {
                Toast.makeText(this, "Gemini APIキーを入力してください", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val bmp = selectedBitmap
            if (bmp == null) {
                Toast.makeText(this, "先にギャラリーから画像を選択してください", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            settings.geminiApiKey = apiKey
            progressBar.visibility = View.VISIBLE
            btnGenerate.isEnabled = false

            val client = NanoBananaClient(this)
            lifecycleScope.launch {
                try {
                    val sceneId = client.decomposeImageTo3DScene(apiKey, bmp) { msg ->
                        runOnUiThread { txtStatus.text = msg }
                    }
                    settings.activeSceneId = sceneId
                    Toast.makeText(
                        this@NanoBananaStudioActivity,
                        "3D壁紙を生成＆適用しました！",
                        Toast.LENGTH_LONG
                    ).show()
                    finish()
                } catch (e: Exception) {
                    txtStatus.text = "エラー: ${e.message}"
                    Toast.makeText(
                        this@NanoBananaStudioActivity,
                        "変換失敗: ${e.message}",
                        Toast.LENGTH_LONG
                    ).show()
                } finally {
                    progressBar.visibility = View.GONE
                    btnGenerate.isEnabled = true
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        selectedBitmap?.recycle()
        selectedBitmap = null
    }
}
