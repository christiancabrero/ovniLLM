package com.fold4llm.app.nativebridge

/**
 * JNI wrapper for on-device whisper.cpp speech-to-text, compiled directly into libfold4_engine.so
 * sharing the existing GGML runtime (CPU-only, 0 MB DMA-BUF).
 */
object WhisperEngine {
    private fun ensureLoaded(): Boolean {
        return runCatching {
            // NativeEngine already loads libfold4_engine.so and initializes GGML backends
            System.loadLibrary("fold4_engine")
            true
        }.getOrDefault(false)
    }

    private external fun nativeLoadWhisper(modelPath: String): Boolean
    private external fun nativeTranscribePcm(samples: FloatArray, language: String, nThreads: Int): String
    private external fun nativeUnloadWhisper()

    fun load(modelPath: String): Boolean {
        if (!ensureLoaded()) return false
        return runCatching { nativeLoadWhisper(modelPath) }.getOrDefault(false)
    }

    fun transcribe(samples: FloatArray, language: String = "es", nThreads: Int = 4): String {
        if (!ensureLoaded()) return ""
        return runCatching { nativeTranscribePcm(samples, language, nThreads).trim() }.getOrDefault("")
    }

    fun unload() {
        runCatching { nativeUnloadWhisper() }
    }
}
