package com.example.tools

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import androidx.core.content.FileProvider
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.util.concurrent.TimeUnit

private const val OPENAI_IMAGES_ENDPOINT = "https://api.openai.com/v1/images/generations"
private const val OPENAI_MODELS_ENDPOINT = "https://api.openai.com/v1/models"
private const val PLACEHOLDER_KEY = "OPENAI_API_KEY_DEFAULT_VALUE"
private const val GENERATED_IMAGES_DIR = "generated_images"
private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

sealed interface GeneratedImageResult {
    data class Success(
        val filePath: String,
        val modelUsed: String,
        val revisedPrompt: String
    ) : GeneratedImageResult

    data object NotConfigured : GeneratedImageResult

    data class Error(val message: String) : GeneratedImageResult
}

/**
 * Handles official OpenAI/ChatGPT image generation (using the user's encrypted OpenAI key from
 * Settings first, falling back to BuildConfig.OPENAI_API_KEY / AI Studio Secrets) plus
 * zero-permission local storage, sharing, and gallery export.
 */
object OpenAiImageGenerator {

    @Volatile
    var customKeyProvider: (() -> String?)? = null

    // Intentionally omits logging interceptors so Authorization headers are never logged.
    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    fun isKeyUsable(rawKey: String?): Boolean {
        val cleaned = rawKey?.trim().orEmpty()
        return cleaned.isNotEmpty() && cleaned != PLACEHOLDER_KEY && cleaned.length >= 16
    }

    private fun resolveApiKey(): String? {
        val userKey = customKeyProvider?.invoke()?.trim()
        if (isKeyUsable(userKey)) return userKey
        val buildKey = runCatching { BuildConfig.OPENAI_API_KEY }.getOrNull()?.trim()
        return if (isKeyUsable(buildKey)) buildKey else null
    }

    fun isConfigured(): Boolean = resolveApiKey() != null

    /**
     * Verifies an OpenAI API key safely against GET /v1/models without exposing or logging the key.
     */
    suspend fun testApiKey(rawKey: String): Result<String> = withContext(Dispatchers.IO) {
        val key = rawKey.trim()
        if (!isKeyUsable(key)) {
            return@withContext Result.failure(IllegalArgumentException("Enter a valid OpenAI API key starting with sk-."))
        }
        return@withContext try {
            val request = Request.Builder()
                .url(OPENAI_MODELS_ENDPOINT)
                .header("Authorization", "Bearer $key")
                .get()
                .build()
            httpClient.newCall(request).execute().use { response ->
                when (response.code) {
                    in 200..299 -> Result.success("OpenAI API key verified and ready for ChatGPT images.")
                    401 -> Result.failure(IllegalStateException("Invalid OpenAI API key (401 Unauthorized)."))
                    403 -> Result.failure(IllegalStateException("OpenAI API key was denied access (403 Forbidden)."))
                    429 -> Result.failure(IllegalStateException("OpenAI quota or rate limit reached (429)."))
                    else -> {
                        val raw = response.body?.string().orEmpty()
                        val msg = runCatching {
                            JSONObject(raw).optJSONObject("error")?.optString("message").orEmpty()
                        }.getOrDefault("").replace(key, "[REDACTED]")
                        Result.failure(
                            IllegalStateException(msg.ifBlank { "OpenAI verification failed (HTTP ${response.code})." })
                        )
                    }
                }
            }
        } catch (e: Exception) {
            val safe = e.localizedMessage?.replace(key, "[REDACTED]") ?: "Network error while verifying OpenAI key."
            Result.failure(IllegalStateException(safe))
        }
    }

    private fun ensureImagesDir(context: Context): File {
        val dir = File(context.filesDir, GENERATED_IMAGES_DIR)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    suspend fun generate(context: Context, prompt: String): GeneratedImageResult = withContext(Dispatchers.IO) {
        val apiKey = resolveApiKey() ?: return@withContext GeneratedImageResult.NotConfigured

        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isBlank()) {
            return@withContext GeneratedImageResult.Error("Please describe the image you want to generate.")
        }

        // Prefer gpt-image-1; fall back cleanly to dall-e-3 if unavailable for the key's tier.
        val models = listOf("gpt-image-1", "dall-e-3")
        var lastError = "Could not generate image."
        for (model in models) {
            when (val res = callSingleModel(context, apiKey, model, cleanPrompt)) {
                is GeneratedImageResult.Success -> return@withContext res
                is GeneratedImageResult.NotConfigured -> return@withContext res
                is GeneratedImageResult.Error -> {
                    lastError = res.message
                    val lower = res.message.lowercase()
                    val tryFallback = model == "gpt-image-1" &&
                        ("model" in lower || "404" in lower || "400" in lower || "verified" in lower)
                    if (!tryFallback) break
                }
            }
        }
        GeneratedImageResult.Error(lastError)
    }

    private fun callSingleModel(
        context: Context,
        apiKey: String,
        model: String,
        prompt: String
    ): GeneratedImageResult {
        return try {
            val body = JSONObject().apply {
                put("model", model)
                put("prompt", prompt)
                put("size", "1024x1024")
                put("n", 1)
                if (model == "dall-e-3") {
                    put("response_format", "b64_json")
                }
            }
            val request = Request.Builder()
                .url(OPENAI_IMAGES_ENDPOINT)
                .header("Authorization", "Bearer $apiKey")
                .header("Content-Type", "application/json")
                .post(body.toString().toRequestBody(JSON_TYPE))
                .build()

            httpClient.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val msg = runCatching {
                        JSONObject(rawBody).optJSONObject("error")?.optString("message").orEmpty()
                    }.getOrDefault("")
                    val safeMsg = msg.replace(apiKey, "[REDACTED]").ifBlank { "OpenAI error (HTTP ${response.code})" }
                    return GeneratedImageResult.Error(safeMsg)
                }

                val root = JSONObject(rawBody)
                val dataArr = root.optJSONArray("data")
                    ?: return GeneratedImageResult.Error("OpenAI returned no image data.")
                val first = dataArr.optJSONObject(0)
                    ?: return GeneratedImageResult.Error("OpenAI returned an empty image list.")
                val revised = first.optString("revised_prompt", prompt).ifBlank { prompt }

                val outFile = File(ensureImagesDir(context), "chatgpt_${System.currentTimeMillis()}.png")
                val b64 = first.optString("b64_json", "")
                val url = first.optString("url", "")
                when {
                    b64.isNotBlank() -> {
                        val bytes = Base64.decode(b64, Base64.DEFAULT)
                        FileOutputStream(outFile).use { it.write(bytes) }
                    }
                    url.isNotBlank() -> {
                        val dlReq = Request.Builder().url(url).build()
                        httpClient.newCall(dlReq).execute().use { dlResp ->
                            if (!dlResp.isSuccessful) {
                                return GeneratedImageResult.Error("Could not download generated image (HTTP ${dlResp.code}).")
                            }
                            dlResp.body?.byteStream()?.use { input ->
                                FileOutputStream(outFile).use { output -> input.copyTo(output) }
                            } ?: return GeneratedImageResult.Error("Downloaded image stream was empty.")
                        }
                    }
                    else -> return GeneratedImageResult.Error("OpenAI response contained neither image bytes nor URL.")
                }
                GeneratedImageResult.Success(
                    filePath = outFile.absolutePath,
                    modelUsed = model,
                    revisedPrompt = revised
                )
            }
        } catch (e: Exception) {
            val safe = e.localizedMessage?.replace(apiKey, "[REDACTED]") ?: "Network error while generating image."
            GeneratedImageResult.Error(safe)
        }
    }

    /**
     * Copies an incoming shared image URI (e.g. shared from ChatGPT app → NOVA AI)
     * into app-private storage so it renders reliably inside chat history.
     */
    suspend fun copyIncomingImageToInternal(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
        return@withContext try {
            val input: InputStream = context.contentResolver.openInputStream(uri) ?: return@withContext null
            val outFile = File(ensureImagesDir(context), "shared_${System.currentTimeMillis()}.png")
            input.use { src ->
                FileOutputStream(outFile).use { dst ->
                    src.copyTo(dst)
                }
            }
            if (outFile.length() > 0L) outFile.absolutePath else null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Saves a generated/shared local image into the device Gallery using zero-permission MediaStore (API 29+).
     */
    suspend fun saveToGallery(context: Context, filePath: String, title: String = "NOVA_ChatGPT"): Result<String> =
        withContext(Dispatchers.IO) {
            val srcFile = File(filePath)
            if (!srcFile.exists()) return@withContext Result.failure(IllegalStateException("Image file no longer exists."))
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                return@withContext Result.failure(IllegalStateException("Use Share to save on Android 9 and below."))
            }
            return@withContext try {
                val safeTitle = title.replace(Regex("[^A-Za-z0-9_]+"), "_").take(32).ifBlank { "NOVA_Image" }
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "${safeTitle}_${System.currentTimeMillis()}.png")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/NOVA AI")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val destUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return@withContext Result.failure(IllegalStateException("Could not create gallery entry."))
                resolver.openOutputStream(destUri)?.use { out ->
                    FileInputStream(srcFile).use { inp -> inp.copyTo(out) }
                } ?: return@withContext Result.failure(IllegalStateException("Could not write to gallery."))
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(destUri, values, null, null)
                Result.success("Saved image to Pictures/NOVA AI")
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    fun shareImage(context: Context, filePath: String, caption: String = ""): Result<Unit> {
        val file = File(filePath)
        if (!file.exists()) return Result.failure(IllegalStateException("Image file no longer exists."))
        return try {
            val authority = "${context.packageName}.fileprovider"
            val uri = FileProvider.getUriForFile(context, authority, file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                if (caption.isNotBlank()) putExtra(Intent.EXTRA_TEXT, caption.take(200))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(intent, "Share Image").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
