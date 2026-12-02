package com.example.ai

import android.util.Log
import com.example.model.AiEngineMode
import com.example.model.LocalLlmConfig
import com.example.model.NanoAvailability
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

private const val TAG = "OnDeviceAiEngine"
private const val CLOUD_MODEL_NAME = "gemini-3.8-flash"

sealed class OnDeviceGenerationChunk {
    data class Token(val text: String, val engineLabel: String) : OnDeviceGenerationChunk()
    data class LocalOnlyFallback(val reason: String) : OnDeviceGenerationChunk()
    data class Error(val message: String) : OnDeviceGenerationChunk()
}

class OnDeviceAiEngine {

    private var nanoModel: GenerativeModel? = null

    private val cloudModel by lazy {
        Firebase.ai.generativeModel(CLOUD_MODEL_NAME)
    }

    private fun getOrCreateNano(): GenerativeModel {
        val existing = nanoModel
        if (existing != null) return existing
        val created = Generation.getClient()
        nanoModel = created
        return created
    }

    suspend fun checkGeminiNanoStatus(): NanoAvailability = withContext(Dispatchers.IO) {
        try {
            when (getOrCreateNano().checkStatus()) {
                FeatureStatus.AVAILABLE -> {
                    runCatching { getOrCreateNano().warmup() }
                    NanoAvailability.AVAILABLE
                }
                FeatureStatus.DOWNLOADABLE -> NanoAvailability.DOWNLOADABLE
                FeatureStatus.DOWNLOADING -> NanoAvailability.DOWNLOADING
                else -> NanoAvailability.UNAVAILABLE
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w(TAG, "Gemini Nano checkStatus unavailable: ${t.message}")
            NanoAvailability.UNAVAILABLE
        }
    }

    fun downloadGeminiNano(): Flow<String> = flow {
        try {
            val model = getOrCreateNano()
            model.download().collect { status ->
                when (status) {
                    is DownloadStatus.DownloadStarted -> emit("Downloading Gemini Nano weights...")
                    is DownloadStatus.DownloadProgress -> emit("Downloaded ${status.totalBytesDownloaded / (1024 * 1024)} MB...")
                    DownloadStatus.DownloadCompleted -> emit("COMPLETED")
                    is DownloadStatus.DownloadFailed -> emit("FAILED: ${status.e.message}")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            emit("FAILED: ${t.message ?: "AICore unavailable"}")
        }
    }.flowOn(Dispatchers.IO)

    suspend fun probeLocalEndpoint(baseUrl: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (cleanBase.isBlank()) return@withContext false to "Empty URL"
        val client = OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .build()

        val paths = listOf("/api/tags", "/v1/models")
        for (path in paths) {
            val result = runCatching {
                val req = Request.Builder().url("$cleanBase$path").build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string().orEmpty()
                        val modelCount = Regex("\"name\"|\"id\"").findAll(body).count()
                        true to "Online ($path • $modelCount models)"
                    } else null
                }
            }.getOrNull()
            if (result != null) return@withContext result
        }
        false to "Not running at $cleanBase"
    }

    fun generateReply(
        userPrompt: String,
        webContext: String,
        config: LocalLlmConfig,
        nanoStatus: NanoAvailability
    ): Flow<OnDeviceGenerationChunk> = flow {
        val fullPrompt = buildString {
            append(
                "You are NetPulse AI, an expert Android network diagnostics and technical assistant. " +
                    "Answer clearly and accurately. If live internet context is provided below, ground your answer in it and cite source URLs.\n\n"
            )
            if (webContext.isNotBlank()) {
                append(webContext).append("\n")
            }
            append("User Query: ").append(userPrompt)
        }.take(16_000)

        // 1. Try AICore Gemini Nano when selected or in on-device/hybrid auto mode
        val tryNano = config.engineMode == AiEngineMode.GEMINI_NANO ||
            ((config.engineMode == AiEngineMode.STRICT_ON_DEVICE || config.engineMode == AiEngineMode.AUTO_HYBRID) &&
                nanoStatus == NanoAvailability.AVAILABLE)

        if (tryNano) {
            if (nanoStatus == NanoAvailability.AVAILABLE) {
                var emittedNano = false
                try {
                    val req = generateContentRequest(TextPart(fullPrompt)) {
                        temperature = 0.3f
                        maxOutputTokens = 768
                    }
                    getOrCreateNano().generateContentStream(req).collect { chunk ->
                        val piece = chunk.candidates.firstOrNull()?.text.orEmpty()
                        if (piece.isNotEmpty()) {
                            emittedNano = true
                            emit(OnDeviceGenerationChunk.Token(piece, "Gemini Nano (On-Device)"))
                        }
                    }
                    if (emittedNano) return@flow
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    Log.w(TAG, "Gemini Nano stream failed: ${t.message}")
                    if (config.engineMode == AiEngineMode.GEMINI_NANO) {
                        emit(OnDeviceGenerationChunk.Error("Gemini Nano inference failed: ${t.message ?: "Unknown error"}"))
                        return@flow
                    }
                }
            } else if (config.engineMode == AiEngineMode.GEMINI_NANO) {
                emit(
                    OnDeviceGenerationChunk.LocalOnlyFallback(
                        "Gemini Nano (AICore) status is ${nanoStatus.name} on this device."
                    )
                )
                return@flow
            }
        }

        // 2. Try Local Loopback Runtime (Ollama / llama.cpp at 127.0.0.1)
        val tryLocal = config.engineMode == AiEngineMode.LOCAL_ENDPOINT ||
            config.engineMode == AiEngineMode.STRICT_ON_DEVICE ||
            config.engineMode == AiEngineMode.AUTO_HYBRID

        if (tryLocal && config.localEndpointUrl.isNotBlank()) {
            val localText = callLocalEndpoint(
                baseUrl = config.localEndpointUrl,
                modelName = config.localModelName,
                prompt = fullPrompt
            )
            if (!localText.isNullOrBlank()) {
                emit(OnDeviceGenerationChunk.Token(localText, "Local LLM (${config.localModelName})"))
                return@flow
            } else if (config.engineMode == AiEngineMode.LOCAL_ENDPOINT) {
                emit(
                    OnDeviceGenerationChunk.LocalOnlyFallback(
                        "Local model server at ${config.localEndpointUrl} is offline."
                    )
                )
                return@flow
            }
        }

        // 3. Enforce strict zero-server privacy unless user explicitly opted into Cloud AI
        val cloudPermitted = config.allowCloudAi &&
            (config.engineMode == AiEngineMode.AUTO_HYBRID || config.engineMode == AiEngineMode.FIREBASE_CLOUD)

        if (!cloudPermitted) {
            emit(
                OnDeviceGenerationChunk.LocalOnlyFallback(
                    "Zero-Server Privacy Mode: Prompt kept strictly on-device (no data sent to external AI servers)."
                )
            )
            return@flow
        }

        // 4. Opt-in Firebase AI Logic (Gemini 3.8 Flash)
        try {
            var emittedCloud = false
            withTimeout(60_000L) {
                cloudModel.generateContentStream(fullPrompt).collect { chunk ->
                    val piece = chunk.text.orEmpty()
                    if (piece.isNotEmpty()) {
                        emittedCloud = true
                        emit(OnDeviceGenerationChunk.Token(piece, "Gemini 3.8 Flash (Cloud Opt-In)"))
                    }
                }
            }
            if (!emittedCloud) {
                emit(OnDeviceGenerationChunk.Error("Gemini 3.8 Flash returned an empty response."))
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Firebase AI generation timed out", e)
            emit(OnDeviceGenerationChunk.Error("AI generation timed out after 60 seconds. Please try again."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI generation failed", e)
            emit(OnDeviceGenerationChunk.Error(e.localizedMessage ?: "Firebase AI generation failed."))
        }
    }.flowOn(Dispatchers.IO)

    private fun callLocalEndpoint(baseUrl: String, modelName: String, prompt: String): String? {
        val cleanBase = baseUrl.trim().trimEnd('/')
        val client = OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .build()
        val jsonMedia = "application/json; charset=utf-8".toMediaType()

        runCatching {
            val payload = JSONObject().apply {
                put("model", modelName)
                put("stream", false)
                put(
                    "messages",
                    JSONArray().put(
                        JSONObject().apply {
                            put("role", "user")
                            put("content", prompt)
                        }
                    )
                )
            }
            val req = Request.Builder()
                .url("$cleanBase/v1/chat/completions")
                .post(payload.toString().toRequestBody(jsonMedia))
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val obj = JSONObject(resp.body?.string().orEmpty())
                    val text = obj.optJSONArray("choices")
                        ?.optJSONObject(0)
                        ?.optJSONObject("message")
                        ?.optString("content")
                    if (!text.isNullOrBlank()) return text
                }
            }
        }

        return runCatching {
            val payload = JSONObject().apply {
                put("model", modelName)
                put("prompt", prompt)
                put("stream", false)
            }
            val req = Request.Builder()
                .url("$cleanBase/api/generate")
                .post(payload.toString().toRequestBody(jsonMedia))
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val obj = JSONObject(resp.body?.string().orEmpty())
                    obj.optString("response").takeIf { it.isNotBlank() }
                } else null
            }
        }.getOrNull()
    }

    fun close() {
        runCatching { nanoModel?.close() }
        nanoModel = null
    }
}
