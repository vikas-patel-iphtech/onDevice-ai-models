package com.lora.myllmapp

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession
import com.google.mediapipe.tasks.genai.llminference.ProgressListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.Executor
import java.util.concurrent.Executors

class LLMRepository(private val context: Context) {

    private var llm: LlmInference? = null
    private var session: LlmInferenceSession? = null

    // Executor for background operations
    private val executor: Executor = Executors.newSingleThreadExecutor()

    // Main thread handler for UI callbacks
    private val main = Handler(Looper.getMainLooper())

    // -----------------------------------------------------------
    // INITIALIZE: Load base model + optional LoRA
    // -----------------------------------------------------------
    suspend fun initialize(baseModel: String, loraFile: String?) {
        withContext(Dispatchers.IO) {

            // LLM inference optionsLlmInferenceOptions
            val options = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(baseModel)
                .setMaxTokens(512)
                .setMaxTopK(40)
                .setSupportedLoraRanks(listOf(4, 8, 16, 32, 64))
                .setPreferredBackend(LlmInference.Backend.GPU)
                .build()

            llm = LlmInference.createFromOptions(context, options)

            // SESSION OPTIONS (apply LoRA here!)
            val sessionOptions = LlmInferenceSession.LlmInferenceSessionOptions.builder()
                .setLoraPath(loraFile!!)  // force non-null
                .setTemperature(0f)
                .setTopK(1)
                .setTopP(1f)
                .setRandomSeed(42)
                .build()

            // Create explicit session
            session = LlmInferenceSession.createFromOptions(llm!!, sessionOptions)
        }
    }

    // -----------------------------------------------------------
    // STREAMING RESPONSE (background)
    // -----------------------------------------------------------
    fun generateStreaming(
        prompt: String,
        onChunk: (String) -> Unit,
        onDone: (String) -> Unit,
        onError: (Exception) -> Unit
    ) {
        val s = session ?: run {
            main.post { onError(IllegalStateException("Session not initialized")) }
            return
        }

        executor.execute {
            try {
                val chatPrompt = """
                    <start_of_turn>user
                    $prompt
                    <end_of_turn>
                    <start_of_turn>assistant
                """.trimIndent()

                s.addQueryChunk(chatPrompt)

                s.generateResponseAsync(
                    ProgressListener<String> { partial, done ->
                        if (done) main.post { onDone(partial ?: "") }
                        else main.post { onChunk(partial ?: "") }
                    }
                ).get() // wait for completion

            } catch (e: Exception) {
                main.post { onError(e) }
            }
        }
    }

    // -----------------------------------------------------------
    // SYNC RESPONSE (background)
    // -----------------------------------------------------------
    suspend fun generateSync(prompt: String): String {
        return withContext(Dispatchers.IO) {
            val s = session ?: error("Session not initialized")
            s.addQueryChunk(prompt)
            s.generateResponse() // use explicit session
        }
    }

    // -----------------------------------------------------------
    // CLEANUP
    // -----------------------------------------------------------
    fun cleanup() {
        session?.close()
        llm?.close()
        session = null
        llm = null
    }
}
