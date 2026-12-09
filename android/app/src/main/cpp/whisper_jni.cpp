#include <jni.h>
#include <android/log.h>

#include <mutex>
#include <string>
#include <vector>

#include "whisper/whisper.h"

#define WLOG_TAG "Fold4Whisper"
#define WLOGI(...) __android_log_print(ANDROID_LOG_INFO, WLOG_TAG, __VA_ARGS__)
#define WLOGE(...) __android_log_print(ANDROID_LOG_ERROR, WLOG_TAG, __VA_ARGS__)

namespace {

std::mutex g_whisper_mutex;
whisper_context * g_whisper_ctx = nullptr;
std::string g_whisper_path;

std::string jstr_to_string(JNIEnv * env, jstring s) {
    if (!s) return "";
    const char * utf = env->GetStringUTFChars(s, nullptr);
    if (!utf) return "";
    std::string out(utf);
    env->ReleaseStringUTFChars(s, utf);
    return out;
}

} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_fold4llm_app_nativebridge_WhisperEngine_nativeLoadWhisper(
        JNIEnv * env, jobject /*thiz*/, jstring jModelPath) {
    std::lock_guard<std::mutex> lk(g_whisper_mutex);
    const std::string path = jstr_to_string(env, jModelPath);
    if (path.empty()) return JNI_FALSE;

    if (g_whisper_ctx != nullptr && g_whisper_path == path) {
        return JNI_TRUE;
    }
    if (g_whisper_ctx != nullptr) {
        whisper_free(g_whisper_ctx);
        g_whisper_ctx = nullptr;
        g_whisper_path.clear();
    }

    whisper_context_params cparams = whisper_context_default_params();
    cparams.use_gpu = false; // Keep 0 MB DMA-BUF so HyperOS never kills the app while an LLM is loaded
    cparams.flash_attn = false;

    WLOGI("Loading whisper model: %s", path.c_str());
    g_whisper_ctx = whisper_init_from_file_with_params(path.c_str(), cparams);
    if (!g_whisper_ctx) {
        WLOGE("Failed to load whisper model: %s", path.c_str());
        return JNI_FALSE;
    }
    g_whisper_path = path;
    WLOGI("Whisper model loaded successfully");
    return JNI_TRUE;
}

JNIEXPORT jstring JNICALL
Java_com_fold4llm_app_nativebridge_WhisperEngine_nativeTranscribePcm(
        JNIEnv * env, jobject /*thiz*/, jfloatArray jSamples, jstring jLanguage, jint nThreads) {
    std::lock_guard<std::mutex> lk(g_whisper_mutex);
    if (!g_whisper_ctx || !jSamples) {
        return env->NewStringUTF("");
    }

    const jsize len = env->GetArrayLength(jSamples);
    if (len <= 0) {
        return env->NewStringUTF("");
    }

    std::vector<float> pcm(static_cast<size_t>(len));
    env->GetFloatArrayRegion(jSamples, 0, len, pcm.data());

    const std::string lang = jstr_to_string(env, jLanguage);
    whisper_full_params wparams = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    wparams.n_threads = (nThreads >= 1 && nThreads <= 8) ? nThreads : 4;
    wparams.language = lang.empty() ? "es" : lang.c_str();
    wparams.translate = false;
    wparams.no_timestamps = true;
    wparams.single_segment = false;
    wparams.print_special = false;
    wparams.print_progress = false;
    wparams.print_realtime = false;
    wparams.print_timestamps = false;
    wparams.suppress_blank = true;
    wparams.suppress_nst = true;
    wparams.no_context = true;
    wparams.temperature = 0.0f;
    wparams.no_speech_thold = 0.55f;

    WLOGI("Running whisper_full: samples=%d (%.2fs), lang=%s, threads=%d",
          static_cast<int>(pcm.size()),
          static_cast<float>(pcm.size()) / 16000.0f,
          wparams.language,
          wparams.n_threads);

    const int rc = whisper_full(g_whisper_ctx, wparams, pcm.data(), static_cast<int>(pcm.size()));
    if (rc != 0) {
        WLOGE("whisper_full failed with rc=%d", rc);
        return env->NewStringUTF("");
    }

    std::string result;
    const int n_seg = whisper_full_n_segments(g_whisper_ctx);
    for (int i = 0; i < n_seg; ++i) {
        const float no_speech = whisper_full_get_segment_no_speech_prob(g_whisper_ctx, i);
        const char * seg = whisper_full_get_segment_text(g_whisper_ctx, i);
        WLOGI("seg[%d] no_speech=%.2f text=%s", i, no_speech, seg ? seg : "");
        if (no_speech > 0.60f) continue;
        if (seg && seg[0] != '\0') {
            if (!result.empty() && result.back() != ' ' && seg[0] != ' ') {
                result.push_back(' ');
            }
            result += seg;
        }
    }
    WLOGI("whisper_full final (%d segs): %s", n_seg, result.c_str());
    return env->NewStringUTF(result.c_str());
}

JNIEXPORT void JNICALL
Java_com_fold4llm_app_nativebridge_WhisperEngine_nativeUnloadWhisper(
        JNIEnv * /*env*/, jobject /*thiz*/) {
    std::lock_guard<std::mutex> lk(g_whisper_mutex);
    if (g_whisper_ctx) {
        whisper_free(g_whisper_ctx);
        g_whisper_ctx = nullptr;
        g_whisper_path.clear();
    }
}

} // extern "C"
