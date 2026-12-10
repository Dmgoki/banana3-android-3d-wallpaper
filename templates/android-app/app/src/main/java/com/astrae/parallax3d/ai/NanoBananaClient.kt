package com.astrae.parallax3d.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Direct Android client for Gemini Interactions API (v1beta) using gemini-nano-banana-3.
 * Decomposes any user-picked image into:
 *  - L1_bg.jpg    : Clean 9:16 extended background plate
 *  - L3_hero.png  : True 4-channel RGBA foreground subject
 *  - L5_depth.png : Pixel-locked grayscale 3D depth heightfield (converted on-device to 3D relief mesh!)
 */
class NanoBananaClient(private val context: Context) {

    suspend fun decomposeImageTo3DScene(
        apiKey: String,
        sourceBitmap: Bitmap,
        onStatus: (String) -> Unit
    ): String = withContext(Dispatchers.IO) {
        val sceneId = "nb3_${System.currentTimeMillis()}"
        val outDir = File(context.filesDir, "custom_scenes/$sceneId").apply { mkdirs() }

        // Resize source cleanly for fast upload
        val maxSide = 1280
        val scale = minOf(1f, maxSide.toFloat() / maxOf(sourceBitmap.width, sourceBitmap.height))
        val uploadBmp = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                sourceBitmap,
                (sourceBitmap.width * scale).toInt().coerceAtLeast(64),
                (sourceBitmap.height * scale).toInt().coerceAtLeast(64),
                true
            )
        } else {
            sourceBitmap
        }
        val baos = ByteArrayOutputStream()
        uploadBmp.compress(Bitmap.CompressFormat.JPEG, 92, baos)
        val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)

        onStatus("Nano Banana 3 へ並列リクエスト送信中 (背景・キャラRGBA・深度マップ)...")

        // Rate-limit-safe batch of 3 concurrent calls (per banana3-25d-parallax)
        coroutineScope {
            val bgJob = async {
                callImageEdit(
                    apiKey = apiKey,
                    b64Image = b64,
                    aspectRatio = "9:16",
                    prompt = "Generate a clean tall 9:16 smartphone wallpaper background plate matching the exact style, lighting, and atmosphere of this image. Completely remove the main foreground subject/character, all text, watermarks, logos, and floating foreground effects, seamlessly inpainting the clean background with generous parallax margin. No borders."
                )
            }
            val heroJob = async {
                callImageEdit(
                    apiKey = apiKey,
                    b64Image = b64,
                    aspectRatio = "3:4",
                    prompt = "Isolate ONLY the main hero subject/character and held items from this image. Completely remove the background, text, logos, UI overlays, and watermarks. Output a PNG with a 100% true transparent alpha background (no solid color fill, no white background, no black background, no checkerboard pattern). Keep razor-sharp anti-aliased edges and preserve exact original framing, pose, colors, and exact pixel coordinates—do not crop, zoom, pan, or shift."
                )
            }
            val depthJob = async {
                callImageEdit(
                    apiKey = apiKey,
                    b64Image = b64,
                    aspectRatio = "3:4",
                    prompt = "Generate a smooth, continuous grayscale 3D depth map (heightfield) of ONLY the main foreground subject/character, strictly pixel-aligned to the original silhouette. Fill everywhere outside the subject with pure black (#000000). Inside the subject, encode smooth 3D distance to camera where bright white = closest parts (outstretched hands, props, front bangs/limbs) and darker gray = farther parts (back limbs, rear accessories). Smooth sculptural gradients, no outlines, no text. Preserve exact framing and pixel coordinates."
                )
            }

            val bgBytes = bgJob.await()
            onStatus("L1 背景プレート受信完了 — 透過RGBA & 深度マップ待機中...")
            val heroBytes = heroJob.await()
            onStatus("L3 透過RGBAレイヤー受信完了 — 深度マップ処理中...")
            val depthBytes = depthJob.await()

            // Save background as optimized JPEG
            val bgBmp = BitmapFactory.decodeByteArray(bgBytes, 0, bgBytes.size)
            File(outDir, "L1_bg.jpg").outputStream().use {
                bgBmp.compress(Bitmap.CompressFormat.JPEG, 92, it)
            }
            bgBmp.recycle()

            // Preserve native RGBA PNG bytes verbatim
            File(outDir, "L3_hero.png").writeBytes(heroBytes)
            File(outDir, "L5_depth.png").writeBytes(depthBytes)
        }

        onStatus("完了！3Dリリーフメッシュを生成して適用します。")
        sceneId
    }

    private fun callImageEdit(
        apiKey: String,
        b64Image: String,
        aspectRatio: String,
        prompt: String
    ): ByteArray {
        val url = URL("https://generativelanguage.googleapis.com/v1beta/interactions")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 120_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("x-goog-api-key", apiKey)
            setRequestProperty("Api-Revision", "2026-05-20")
        }

        val body = JSONObject().apply {
            put("model", "gemini-nano-banana-3")
            put(
                "input",
                JSONArray().apply {
                    put(JSONObject().put("type", "text").put("text", prompt))
                    put(
                        JSONObject()
                            .put("type", "image")
                            .put("data", b64Image)
                            .put("mime_type", "image/jpeg")
                    )
                }
            )
            put(
                "response_format",
                JSONObject().apply {
                    put("type", "image")
                    put("mime_type", "image/png")
                    put("aspect_ratio", aspectRatio)
                    put("image_size", "1K")
                }
            )
        }

        conn.outputStream.use { os ->
            os.write(body.toString().toByteArray(Charsets.UTF_8))
        }

        val code = conn.responseCode
        val respText = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            ?: ""
        if (code !in 200..299) {
            throw RuntimeException("Nano Banana 3 API error ($code): ${respText.take(280)}")
        }

        val root = JSONObject(respText)
        val b64Out = extractOutputImageB64(root)
            ?: throw RuntimeException("No image payload found in Nano Banana 3 response")
        return Base64.decode(b64Out, Base64.DEFAULT)
    }

    private fun extractOutputImageB64(root: JSONObject): String? {
        // Check modern steps schema first
        val steps = root.optJSONArray("steps")
        if (steps != null) {
            for (i in steps.length() - 1 downTo 0) {
                val step = steps.optJSONObject(i) ?: continue
                val content = step.optJSONArray("content") ?: continue
                for (j in content.length() - 1 downTo 0) {
                    val part = content.optJSONObject(j) ?: continue
                    if (part.optString("type") == "image") {
                        val d = part.optString("data")
                        if (d.isNotEmpty()) return d
                    }
                }
            }
        }
        // Fallback: outputs array
        val outputs = root.optJSONArray("outputs")
        if (outputs != null) {
            for (i in outputs.length() - 1 downTo 0) {
                val part = outputs.optJSONObject(i) ?: continue
                if (part.optString("type") == "image") {
                    val d = part.optString("data")
                    if (d.isNotEmpty()) return d
                }
            }
        }
        return null
    }
}
