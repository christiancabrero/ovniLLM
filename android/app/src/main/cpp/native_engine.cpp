#include <android/log.h>
#include <jni.h>
#include <sched.h>
#include <stdlib.h>
#include <sys/stat.h>

#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <map>
#include <mutex>
#include <sstream>
#include <string>
#include <vector>

#pragma clang diagnostic push
#pragma clang diagnostic ignored "-Wdeprecated-declarations"

#include "ggml-backend.h"
#include "ggml.h"
#include "hw_telemetry.h"
#include "llama.h"

#define LOG_TAG "Fold4Engine"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

std::mutex g_engine_mutex;
bool g_backends_initialized = false;
std::string g_native_lib_dir;

llama_model * g_model = nullptr;
llama_context * g_ctx = nullptr;
ggml_threadpool_t g_threadpool = nullptr;
ggml_threadpool_t g_threadpool_batch = nullptr;
typedef struct ggml_threadpool * (*ggml_threadpool_new_fn)(struct ggml_threadpool_params *);
typedef void (*ggml_threadpool_free_fn)(struct ggml_threadpool *);
ggml_threadpool_free_fn g_threadpool_free_fn = nullptr;
std::string g_loaded_path;
std::string g_active_backend_label = "NONE";
int32_t g_n_ctx = 2048;
int32_t g_n_batch = 256;
int32_t g_n_past = 0;

std::atomic<bool> g_cancel{false};
std::atomic<bool> g_trace_ops{false};

std::mutex g_trace_mutex;
// key: "backend_buf|op_name" -> count
std::map<std::string, int64_t> g_op_counts;
std::map<std::string, int64_t> g_backend_op_totals;

static const char * dev_type_str(enum ggml_backend_dev_type t) {
    switch (t) {
        case GGML_BACKEND_DEVICE_TYPE_CPU:   return "CPU";
        case GGML_BACKEND_DEVICE_TYPE_GPU:   return "GPU";
        case GGML_BACKEND_DEVICE_TYPE_IGPU:  return "IGPU";
        case GGML_BACKEND_DEVICE_TYPE_ACCEL: return "ACCEL";
        default:                             return "OTHER";
    }
}

static bool eval_trace_cb(struct ggml_tensor * t, bool ask, void * /*user_data*/) {
    if (!ask || !t) {
        return false; // return false on ask=true to inspect without copying tensor data to host
    }
    if (!g_trace_ops.load(std::memory_order_relaxed)) {
        return false;
    }
    std::string bname = "CPU";
    if (t->buffer) {
        const char * n = ggml_backend_buffer_name(t->buffer);
        if (n && n[0] != '\0') bname = n;
    }
    std::string bucket = "CPU";
    if (bname.find("HTP") != std::string::npos || bname.find("Hexagon") != std::string::npos) {
        bucket = "NPU_HEXAGON";
    } else if (bname.find("OpenCL") != std::string::npos || bname.find("GPU") != std::string::npos ||
               bname.find("Vulkan") != std::string::npos) {
        bucket = "GPU_ADRENO";
    }
    const char * op = ggml_op_name(t->op);
    std::string key = bucket + "|" + (op ? op : "UNKNOWN");
    std::lock_guard<std::mutex> lk(g_trace_mutex);
    g_op_counts[key]++;
    g_backend_op_totals[bucket]++;
    return false;
}

static bool abort_cb(void * /*data*/) {
    return g_cancel.load(std::memory_order_relaxed);
}

struct ProgressCtx {
    JNIEnv * env;
    jobject callback;
    jmethodID method;
    float last_reported;
};

static bool progress_cb(float progress, void * user_data) {
    if (g_cancel.load(std::memory_order_relaxed)) {
        return false;
    }
    if (user_data) {
        auto * pc = static_cast<ProgressCtx *>(user_data);
        if (pc->callback && pc->method && (progress - pc->last_reported >= 0.02f || progress >= 0.99f)) {
            pc->last_reported = progress;
            pc->env->CallVoidMethod(pc->callback, pc->method, progress);
            if (pc->env->ExceptionCheck()) {
                pc->env->ExceptionClear();
            }
        }
    }
    return !g_cancel.load(std::memory_order_relaxed);
}

static enum ggml_type parse_kv_type(const std::string & s) {
    if (s == "Q8_0") return GGML_TYPE_Q8_0;
    if (s == "Q4_0") return GGML_TYPE_Q4_0;
    return GGML_TYPE_F16;
}

static void unload_internal() {
    if (g_ctx) {
        llama_detach_threadpool(g_ctx);
        llama_free(g_ctx);
        g_ctx = nullptr;
    }
    if (g_threadpool && g_threadpool_free_fn) {
        g_threadpool_free_fn(g_threadpool);
        g_threadpool = nullptr;
    }
    if (g_threadpool_batch && g_threadpool_free_fn) {
        g_threadpool_free_fn(g_threadpool_batch);
        g_threadpool_batch = nullptr;
    }
    if (g_model) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
    g_loaded_path.clear();
    g_active_backend_label = "NONE";
    g_n_past = 0;
}

static std::string jstr_to_std(JNIEnv * env, jstring s) {
    if (!s) return {};
    const char * c = env->GetStringUTFChars(s, nullptr);
    std::string out(c ? c : "");
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
}

// Safe UTF-8 -> JNI jstring via UTF-16 (NewString).
// Never triggers CheckJNI::NewStringUTF SIGABRT on 4-byte emojis or split BPE UTF-8 bytes.
static jstring utf8_to_jstring(JNIEnv * env, const std::string & s) {
    std::u16string out;
    out.reserve(s.size());
    size_t i = 0;
    const size_t n = s.size();
    while (i < n) {
        uint8_t c = static_cast<uint8_t>(s[i]);
        uint32_t cp = 0xFFFD;
        if (c < 0x80) {
            cp = c;
            i += 1;
        } else if ((c & 0xE0) == 0xC0 && i + 1 < n && (static_cast<uint8_t>(s[i + 1]) & 0xC0) == 0x80) {
            cp = ((c & 0x1F) << 6) | (static_cast<uint8_t>(s[i + 1]) & 0x3F);
            i += 2;
        } else if ((c & 0xF0) == 0xE0 && i + 2 < n &&
                   (static_cast<uint8_t>(s[i + 1]) & 0xC0) == 0x80 &&
                   (static_cast<uint8_t>(s[i + 2]) & 0xC0) == 0x80) {
            cp = ((c & 0x0F) << 12) |
                 ((static_cast<uint8_t>(s[i + 1]) & 0x3F) << 6) |
                 (static_cast<uint8_t>(s[i + 2]) & 0x3F);
            i += 3;
        } else if ((c & 0xF8) == 0xF0 && i + 3 < n &&
                   (static_cast<uint8_t>(s[i + 1]) & 0xC0) == 0x80 &&
                   (static_cast<uint8_t>(s[i + 2]) & 0xC0) == 0x80 &&
                   (static_cast<uint8_t>(s[i + 3]) & 0xC0) == 0x80) {
            cp = ((c & 0x07) << 18) |
                 ((static_cast<uint8_t>(s[i + 1]) & 0x3F) << 12) |
                 ((static_cast<uint8_t>(s[i + 2]) & 0x3F) << 6) |
                 (static_cast<uint8_t>(s[i + 3]) & 0x3F);
            i += 4;
        } else {
            cp = 0xFFFD;
            i += 1;
        }
        if (cp <= 0xFFFF) {
            out.push_back(static_cast<char16_t>(cp));
        } else if (cp <= 0x10FFFF) {
            cp -= 0x10000;
            out.push_back(static_cast<char16_t>(0xD800 + (cp >> 10)));
            out.push_back(static_cast<char16_t>(0xDC00 + (cp & 0x3FF)));
        } else {
            out.push_back(static_cast<char16_t>(0xFFFD));
        }
    }
    return env->NewString(reinterpret_cast<const jchar *>(out.data()), static_cast<jsize>(out.size()));
}

// Extract the longest prefix of `buf` containing complete UTF-8 sequences,
// leaving any incomplete trailing multibyte sequence in `buf` for the next BPE token.
static std::string take_complete_utf8(std::string & buf) {
    size_t n = buf.size();
    size_t valid_end = 0;
    size_t i = 0;
    while (i < n) {
        uint8_t c = static_cast<uint8_t>(buf[i]);
        size_t need = 1;
        if (c < 0x80) need = 1;
        else if ((c & 0xE0) == 0xC0) need = 2;
        else if ((c & 0xF0) == 0xE0) need = 3;
        else if ((c & 0xF8) == 0xF0) need = 4;
        else {
            // Stray continuation/invalid byte: flush it so buffer never stalls
            i += 1;
            valid_end = i;
            continue;
        }
        if (i + need > n) {
            break; // wait for remaining bytes from next token
        }
        i += need;
        valid_end = i;
    }
    std::string ready = buf.substr(0, valid_end);
    buf.erase(0, valid_end);
    return ready;
}

static std::string read_meta_str(const llama_model * model, const char * key) {
    char buf[256] = {0};
    int32_t r = llama_model_meta_val_str(model, key, buf, sizeof(buf));
    return (r > 0) ? std::string(buf) : std::string();
}

static std::vector<llama_token> tokenize_str(const llama_vocab * vocab, const std::string & text, bool add_special, bool parse_special) {
    int32_t cap = (int32_t)text.size() + 32;
    std::vector<llama_token> toks(cap);
    int32_t n = llama_tokenize(vocab, text.c_str(), (int32_t)text.size(), toks.data(), cap, add_special, parse_special);
    if (n < 0) {
        toks.resize((size_t)(-n) + 8);
        n = llama_tokenize(vocab, text.c_str(), (int32_t)text.size(), toks.data(), (int32_t)toks.size(), add_special, parse_special);
    }
    if (n < 0) n = 0;
    toks.resize((size_t)n);
    if (add_special && toks.size() >= 2) {
        llama_token bos = llama_vocab_bos(vocab);
        if (bos != LLAMA_TOKEN_NULL && toks[0] == bos && toks[1] == bos) {
            toks.erase(toks.begin());
        }
    }
    return toks;
}

static std::string token_to_str(const llama_vocab * vocab, llama_token tok) {
    char buf[128];
    int32_t n = llama_token_to_piece(vocab, tok, buf, sizeof(buf), 0, false);
    if (n < 0) {
        std::string big((size_t)(-n), '\0');
        n = llama_token_to_piece(vocab, tok, &big[0], (int32_t)big.size(), 0, false);
        if (n > 0) big.resize((size_t)n);
        else big.clear();
        return big;
    }
    return std::string(buf, (size_t)n);
}

static std::string build_devices_json() {
    std::ostringstream os;
    os << "[";
    size_t count = ggml_backend_dev_count();
    for (size_t i = 0; i < count; i++) {
        ggml_backend_dev_t dev = ggml_backend_dev_get(i);
        size_t free_b = 0, total_b = 0;
        ggml_backend_dev_memory(dev, &free_b, &total_b);
        if (i > 0) os << ",";
        os << "{\"index\":" << i
           << ",\"name\":\"" << fold4::json_escape(ggml_backend_dev_name(dev)) << "\""
           << ",\"description\":\"" << fold4::json_escape(ggml_backend_dev_description(dev)) << "\""
           << ",\"type\":\"" << dev_type_str(ggml_backend_dev_type(dev)) << "\""
           << ",\"freeMb\":" << (free_b / (1024 * 1024))
           << ",\"totalMb\":" << (total_b / (1024 * 1024))
           << "}";
    }
    os << "]";
    return os.str();
}

static std::string memory_to_json(const fold4::MemorySnapshot & m) {
    std::ostringstream os;
    os << "{\"memTotalMb\":" << (m.mem_total_kb / 1024)
       << ",\"memAvailMb\":" << (m.mem_avail_kb / 1024)
       << ",\"swapTotalMb\":" << (m.swap_total_kb / 1024)
       << ",\"swapFreeMb\":" << (m.swap_free_kb / 1024)
       << ",\"rssMb\":" << (m.rss_kb / 1024)
       << ",\"pssMb\":" << (m.pss_kb / 1024)
       << ",\"swapPssMb\":" << (m.swap_pss_kb / 1024)
       << ",\"dmaBufMb\":" << (m.dma_buf_kb / 1024)
       << ",\"majflt\":" << m.majflt
       << ",\"minflt\":" << m.minflt
       << "}";
    return os.str();
}

static std::string thermal_to_json(const fold4::ThermalSnapshot & t) {
    std::ostringstream os;
    os << "{\"cpuMaxC\":" << t.cpu_max_c
       << ",\"gpuMaxC\":" << t.gpu_max_c
       << ",\"nspMaxC\":" << t.nsp_max_c
       << ",\"ddrC\":" << t.ddr_c
       << ",\"skinC\":" << t.skin_c
       << ",\"batteryC\":" << t.battery_c
       << "}";
    return os.str();
}

static bool drop_file_page_cache(const std::string & path) {
    if (path.empty()) return false;
    int fd = open(path.c_str(), O_RDONLY);
    if (fd < 0) return false;
    struct stat st {};
    bool ok = false;
    if (fstat(fd, &st) == 0 && st.st_size > 0) {
        ok = (posix_fadvise(fd, 0, st.st_size, POSIX_FADV_DONTNEED) == 0);
    }
    close(fd);
    return ok;
}

} // namespace

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_fold4llm_app_nativebridge_NativeEngine_nativeInitBackends(
        JNIEnv * env, jobject /*thiz*/, jstring jNativeLibDir, jint hexagonNdev) {
    std::lock_guard<std::mutex> lk(g_engine_mutex);
    g_native_lib_dir = jstr_to_std(env, jNativeLibDir);

    if (!g_native_lib_dir.empty()) {
        setenv("ADSP_LIBRARY_PATH", g_native_lib_dir.c_str(), 1);
        setenv("CDSP_LIBRARY_PATH", g_native_lib_dir.c_str(), 1);
        setenv("CDSP1_LIBRARY_PATH", g_native_lib_dir.c_str(), 1);
        setenv("LD_LIBRARY_PATH", g_native_lib_dir.c_str(), 1);
    }
    // Expose 4 virtual Hexagon HTP sessions on CDSP (4 x 3.5 GB = ~14 GB virtual IOVA)
    // so 35B MoE checkpoints (~8.8 GiB) can run 100% on Hexagon v75 via layer split.
    int sessions = (hexagonNdev >= 1 && hexagonNdev <= 4) ? hexagonNdev : 4;
    if (sessions == 4) {
        setenv("GGML_HEXAGON_DEVICES", "HTP0:0,HTP0:1,HTP0:2,HTP0:3", 1);
    } else if (sessions == 2) {
        setenv("GGML_HEXAGON_DEVICES", "HTP0:0,HTP0:1", 1);
    } else {
        setenv("GGML_HEXAGON_DEVICES", "HTP0:0", 1);
    }

    if (!g_backends_initialized) {
        LOGI("Initializing GGML backends from: %s", g_native_lib_dir.c_str());
        if (!g_native_lib_dir.empty()) {
            ggml_backend_load_all_from_path(g_native_lib_dir.c_str());
        } else {
            ggml_backend_load_all();
        }
        llama_backend_init();
        g_backends_initialized = true;
    }

    std::ostringstream os;
    os << "{\"ok\":true,\"nativeLibDir\":\"" << fold4::json_escape(g_native_lib_dir)
       << "\",\"devices\":" << build_devices_json() << "}";
    return utf8_to_jstring(env, os.str());
}

JNIEXPORT jstring JNICALL
Java_com_fold4llm_app_nativebridge_NativeEngine_nativeRunHardwareProbe(
        JNIEnv * env, jobject /*thiz*/, jstring jScratchFilePath, jint ufsSizeMb) {
    std::string scratch = jstr_to_std(env, jScratchFilePath);
    auto hex = fold4::probe_hexagon_fastrpc();
    auto ocl = fold4::probe_opencl_gpu();
    auto ufs = fold4::run_ufs_o_direct_bench(scratch, ufsSizeMb > 0 ? (size_t)ufsSizeMb : 128);
    auto mem = fold4::read_memory_snapshot();
    auto thm = fold4::read_thermal_snapshot();

    std::ostringstream os;
    os << "{"
       << "\"hexagon\":{"
       << "\"libLoaded\":" << (hex.lib_loaded ? "true" : "false")
       << ",\"rpcmemOk\":" << (hex.rpcmem_ok ? "true" : "false")
       << ",\"unsignedPdOk\":" << (hex.unsigned_pd_ok ? "true" : "false")
       << ",\"archVer\":" << hex.arch_ver
       << ",\"hvx128bCount\":" << hex.hvx_128b_count
       << ",\"vtcmBytes\":" << hex.vtcm_bytes
       << ",\"asyncFastRpc\":" << hex.async_fastrpc
       << ",\"note\":\"" << fold4::json_escape(hex.note) << "\""
       << "},"
       << "\"opencl\":{"
       << "\"available\":" << (ocl.available ? "true" : "false")
       << ",\"deviceName\":\"" << fold4::json_escape(ocl.device_name) << "\""
       << ",\"version\":\"" << fold4::json_escape(ocl.version) << "\""
       << ",\"computeUnits\":" << ocl.compute_units
       << ",\"globalMemGib\":" << ocl.global_mem_gib
       << ",\"maxAllocGib\":" << ocl.max_alloc_gib
       << "},"
       << "\"ufs\":{"
       << "\"ok\":" << (ufs.ok ? "true" : "false")
       << ",\"usedODirect\":" << (ufs.used_o_direct ? "true" : "false")
       << ",\"seqWriteMbs\":" << ufs.seq_write_mbs
       << ",\"seqReadMbs\":" << ufs.seq_read_mbs
       << ",\"error\":\"" << fold4::json_escape(ufs.error) << "\""
       << ",\"randomReads\":[";
    for (size_t i = 0; i < ufs.random_reads.size(); i++) {
        const auto & r = ufs.random_reads[i];
        if (i > 0) os << ",";
        os << "{\"blockKb\":" << r.block_kb
           << ",\"mbS\":" << r.mb_s
           << ",\"iops\":" << r.iops
           << ",\"p50Us\":" << r.p50_us
           << ",\"p95Us\":" << r.p95_us << "}";
    }
    os << "]},"
       << "\"ggmlDevices\":" << build_devices_json() << ","
       << "\"memory\":" << memory_to_json(mem) << ","
       << "\"thermal\":" << thermal_to_json(thm)
       << "}";
    return utf8_to_jstring(env, os.str());
}

JNIEXPORT jstring JNICALL
Java_com_fold4llm_app_nativebridge_NativeEngine_nativeGetTelemetry(JNIEnv * env, jobject /*thiz*/) {
    auto mem = fold4::read_memory_snapshot();
    auto thm = fold4::read_thermal_snapshot();
    std::ostringstream os;
    os << "{\"memory\":" << memory_to_json(mem)
       << ",\"thermal\":" << thermal_to_json(thm)
       << ",\"loaded\":" << (g_model != nullptr && g_ctx != nullptr ? "true" : "false")
       << ",\"activeBackend\":\"" << fold4::json_escape(g_active_backend_label) << "\""
       << ",\"nPast\":" << g_n_past
       << ",\"nCtx\":" << g_n_ctx
       << "}";
    return utf8_to_jstring(env, os.str());
}

JNIEXPORT jstring JNICALL
Java_com_fold4llm_app_nativebridge_NativeEngine_nativeLoadModel(
        JNIEnv * env,
        jobject /*thiz*/,
        jstring jModelPath,
        jstring jBackendMode,
        jint nCtx,
        jint nGpuLayers,
        jint nThreads,
        jint nBatch,
        jint nUbatch,
        jstring jKvQuant,
        jstring jLoadMode,
        jstring jLazyMode,
        jint moeCacheMb,
        jboolean loadMtp,
        jobject jProgressCb) {
    std::lock_guard<std::mutex> lk(g_engine_mutex);
    g_cancel.store(false);
    unload_internal();

    std::string model_path = jstr_to_std(env, jModelPath);
    std::string backend_mode = jstr_to_std(env, jBackendMode);
    std::string kv_quant = jstr_to_std(env, jKvQuant);
    std::string load_mode_str = jstr_to_std(env, jLoadMode);
    std::string lazy_mode_str = jstr_to_std(env, jLazyMode);

    auto mem_before = fold4::read_memory_snapshot();
    double t0 = fold4::now_ms();

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = nGpuLayers;
    mparams.load_mtp = (loadMtp == JNI_TRUE);

    if (load_mode_str == "NONE") mparams.load_mode = LLAMA_LOAD_MODE_NONE;
    else if (load_mode_str == "DIRECT_IO") mparams.load_mode = LLAMA_LOAD_MODE_DIRECT_IO;
    else mparams.load_mode = LLAMA_LOAD_MODE_MMAP;

    if (lazy_mode_str == "OFF") mparams.lazy_mode = LLAMA_LAZY_MODE_OFF;
    else if (lazy_mode_str == "ON") mparams.lazy_mode = LLAMA_LAZY_MODE_ON;
    else mparams.lazy_mode = LLAMA_LAZY_MODE_AUTO;

    // Select backend devices explicitly based on requested mode
    std::vector<ggml_backend_dev_t> selected_devs;
    std::vector<ggml_backend_dev_t> htp_devs;
    std::vector<ggml_backend_dev_t> ocl_devs;
    ggml_backend_dev_t cpu_dev = nullptr;

    size_t dev_count = ggml_backend_dev_count();
    for (size_t i = 0; i < dev_count; i++) {
        ggml_backend_dev_t d = ggml_backend_dev_get(i);
        std::string dn = ggml_backend_dev_name(d);
        if (dn.find("HTP") != std::string::npos) htp_devs.push_back(d);
        else if (dn.find("GPUOpenCL") != std::string::npos || dn.find("OpenCL") != std::string::npos) ocl_devs.push_back(d);
        else if (ggml_backend_dev_type(d) == GGML_BACKEND_DEVICE_TYPE_CPU) cpu_dev = d;
    }

    struct stat st_model {};
    int64_t file_bytes = (stat(model_path.c_str(), &st_model) == 0) ? (int64_t)st_model.st_size : 0;
    // Xiaomi HyperOS 3 HyperStabilitySdkService enforces a hard 1,572,864 kB (1.50 GiB) DMA-BUF limit
    // on Android apps (untrusted_app). Only models <= ~1.25 GB fit safely inside DMA-BUF on Hexagon HTP
    // without triggering HyperOS force-stop; larger 35B MoE checkpoints run safely with ~0 MB DMA-BUF
    // on ARMv9 big-core CPU mmap (~12.6 tok/s prefill, ~8.5 tok/s decode on i1-IQ2_XXS).
    constexpr int64_t HYPEROS_SAFE_HTP_BYTES = 1250000000LL;
    bool is_large_model = (file_bytes > 3000000000LL);
    bool fits_hyperos_dmabuf = (file_bytes > 0 && file_bytes <= HYPEROS_SAFE_HTP_BYTES);

    std::string resolved_backend = "CPU";
    if (backend_mode == "CPU") {
        mparams.n_gpu_layers = 0;
        if (cpu_dev) selected_devs.push_back(cpu_dev);
        resolved_backend = "CPU ARMv9 (big-cores)";
    } else if (backend_mode == "HTP0" || backend_mode == "HTP_DUAL" || backend_mode == "HTP_QUAD") {
        if (!htp_devs.empty()) {
            size_t want = (backend_mode == "HTP_QUAD") ? 4 : (backend_mode == "HTP_DUAL" ? 2 : 1);
            size_t use_n = std::min(want, htp_devs.size());
            for (size_t i = 0; i < use_n; i++) selected_devs.push_back(htp_devs[i]);
            mparams.split_mode = (use_n > 1) ? LLAMA_SPLIT_MODE_LAYER : LLAMA_SPLIT_MODE_NONE;
            mparams.no_host = (is_large_model || use_n > 1);
            resolved_backend = "Hexagon NPU v75 (" + std::to_string(use_n) + "x HTP)";
        } else {
            mparams.n_gpu_layers = 0;
            resolved_backend = "CPU (HTP unavailable)";
        }
    } else if (backend_mode == "OPENCL") {
        if (!ocl_devs.empty()) {
            selected_devs.push_back(ocl_devs[0]);
            mparams.split_mode = LLAMA_SPLIT_MODE_NONE;
            resolved_backend = "Adreno 750 (OpenCL)";
        } else {
            mparams.n_gpu_layers = 0;
            resolved_backend = "CPU (OpenCL unavailable)";
        }
    } else {
        // AUTO: use Hexagon NPU v75 when DMA-BUF stays under HyperOS 3's 1.50 GiB sentinel cap;
        // for >1.25 GB MoE models use zero-DMA-BUF ARMv9 big-core mmap for stability.
        if (!htp_devs.empty() && fits_hyperos_dmabuf) {
            selected_devs.push_back(htp_devs[0]);
            mparams.split_mode = LLAMA_SPLIT_MODE_NONE;
            mparams.no_host = false;
            resolved_backend = "Hexagon NPU v75 (1x HTP Auto)";
        } else {
            mparams.n_gpu_layers = 0;
            if (cpu_dev) selected_devs.push_back(cpu_dev);
            resolved_backend = "CPU ARMv9 (big-cores Auto · DMA-BUF safe)";
        }
    }

    if (resolved_backend.find("CPU") != std::string::npos &&
        mparams.n_gpu_layers == 0 &&
        mparams.load_mode == LLAMA_LOAD_MODE_MMAP &&
        mparams.use_extra_bufts) {
        // CRITICAL HyperOS 3 RAM fix (empirically verified via dumpsys meminfo on MIX Fold 4):
        // Combining MMAP + CPU_REPACK (use_extra_bufts=true) keeps BOTH the 1x mmap RssFile
        // AND the 1x repacked Native Heap copy resident simultaneously (~2x model size in PSS,
        // e.g. 8.56 GB PSS for a 3.94 GiB model -> triggers HyperOS itgsa_mem_kill at 8.7 GB!).
        // Switching to LLAMA_LOAD_MODE_NONE avoids the duplicate mmap mapping, cutting PSS in HALF
        // (~4.3 GB instead of 8.6 GB) while preserving full ARMv9 i8mm repacked speed (27.5 tok/s).
        mparams.load_mode = LLAMA_LOAD_MODE_NONE;
        LOGI("Switched CPU+repack load_mode MMAP -> NONE to prevent 2x PSS duplication on HyperOS 3");
    }

    if (!selected_devs.empty()) {
        selected_devs.push_back(nullptr);
        mparams.devices = selected_devs.data();
    }

    ProgressCtx pctx { env, jProgressCb, nullptr, -1.0f };
    if (jProgressCb) {
        jclass cls = env->GetObjectClass(jProgressCb);
        pctx.method = env->GetMethodID(cls, "onProgress", "(F)V");
        mparams.progress_callback = progress_cb;
        mparams.progress_callback_user_data = &pctx;
    }

    LOGI("Loading model %s | backend=%s | ngl=%d | ctx=%d | load=%s | lazy=%s",
         model_path.c_str(), resolved_backend.c_str(), mparams.n_gpu_layers, nCtx,
         load_mode_str.c_str(), lazy_mode_str.c_str());

    g_model = llama_model_load_from_file(model_path.c_str(), mparams);
    if (g_model && mparams.load_mode == LLAMA_LOAD_MODE_NONE) {
        // Evict kernel page cache from the fread pass so it doesn't pressure MemAvailable
        drop_file_page_cache(model_path);
    }
    if (!g_model) {
        std::string err = g_cancel.load()
                ? "Carga cancelada por el usuario."
                : "No se pudo cargar el archivo GGUF (verifica RAM libre, formato compatible o permisos del archivo).";
        std::ostringstream os;
        os << "{\"ok\":false,\"error\":\"" << fold4::json_escape(err) << "\"}";
        return utf8_to_jstring(env, os.str());
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = (uint32_t)(nCtx > 0 ? nCtx : 2048);
    cparams.n_batch = (uint32_t)(nBatch > 0 ? nBatch : 256);
    cparams.n_ubatch = (uint32_t)(nUbatch > 0 ? nUbatch : std::min<int32_t>(nBatch > 0 ? nBatch : 256, 128));
    cparams.n_threads = (nThreads > 0 ? nThreads : 4);
    cparams.n_threads_batch = cparams.n_threads;
    cparams.type_k = parse_kv_type(kv_quant);
    cparams.type_v = parse_kv_type(kv_quant);
    // CRITICAL empirical finding on Snapdragon 8 Gen 3 (llama.cpp 6668410):
    // CPU Flash-Attention (AUTO) corrupts logits and runs 2.8x slower on hybrid MoE models
    // (e.g. Granite 4.0 H-Tiny: 9.7 tok/s garbage with FA vs 27.5 tok/s coherent Spanish with FA disabled).
    // Keep AUTO only when offloading layers to Hexagon HTP / OpenCL; disable FA on pure CPU.
    cparams.flash_attn_type = (mparams.n_gpu_layers > 0)
            ? LLAMA_FLASH_ATTN_TYPE_AUTO
            : LLAMA_FLASH_ATTN_TYPE_DISABLED;
    cparams.abort_callback = abort_cb;
    // CRITICAL: keep cb_eval = nullptr on the main inference context!
    // Setting a non-null cb_eval forces per-node synchronization on Hexagon HTP,
    // causing a ~10x slowdown on decode. Benchmark #6 spawns a tiny temporary trace
    // context only when traceOps=true.
    cparams.cb_eval = nullptr;
    if (moeCacheMb > 0) {
        cparams.moe_cache_size = (size_t)moeCacheMb * 1024ULL * 1024ULL;
    }

    g_ctx = llama_init_from_model(g_model, cparams);
    if (!g_ctx) {
        unload_internal();
        std::ostringstream os;
        os << "{\"ok\":false,\"error\":\"No se pudo inicializar el contexto (probable falta de RAM para n_ctx=" << nCtx << " o tipo KV " << kv_quant << ").\"}";
        return utf8_to_jstring(env, os.str());
    }

    // Pin CPU worker threads to Snapdragon 8 Gen 3 big cores for rock-solid, low-jitter tok/s:
    // - Decode (batch=1) is memory-bandwidth bound and saturates on the 4 fastest cores (cpu2,3,4,7:
    //   3x3.15 GHz + 1x3.30 GHz). Pinning decode strictly 1-to-1 avoids cross-cluster straggler stalls
    //   and lowers thermal throttling vs 6-core decode.
    // - Prefill (batch>1) scales across all requested big/mid cores (up to 6: cpu2..7).
    if (cpu_dev) {
        ggml_backend_reg_t cpu_reg = ggml_backend_dev_backend_reg(cpu_dev);
        auto tp_new = (ggml_threadpool_new_fn)ggml_backend_reg_get_proc_address(cpu_reg, "ggml_threadpool_new");
        g_threadpool_free_fn = (ggml_threadpool_free_fn)ggml_backend_reg_get_proc_address(cpu_reg, "ggml_threadpool_free");
        if (tp_new && g_threadpool_free_fn) {
            int decode_threads = std::min<int>(cparams.n_threads, 4);
            struct ggml_threadpool_params tpp_dec = ggml_threadpool_params_default(decode_threads);
            tpp_dec.cpumask[2] = true;
            tpp_dec.cpumask[3] = true;
            tpp_dec.cpumask[4] = true;
            tpp_dec.cpumask[7] = true;
            tpp_dec.strict_cpu = true;
            tpp_dec.poll = 80;
            g_threadpool = tp_new(&tpp_dec);

            ggml_threadpool_t batch_tp = g_threadpool;
            if (cparams.n_threads_batch > decode_threads) {
                struct ggml_threadpool_params tpp_batch = ggml_threadpool_params_default(cparams.n_threads_batch);
                if (cparams.n_threads_batch <= 6) {
                    for (int c = 2; c <= 7; c++) tpp_batch.cpumask[c] = true;
                }
                tpp_batch.strict_cpu = true;
                tpp_batch.poll = 80;
                g_threadpool_batch = tp_new(&tpp_batch);
                if (g_threadpool_batch) batch_tp = g_threadpool_batch;
            }
            if (g_threadpool) {
                llama_attach_threadpool(g_ctx, g_threadpool, batch_tp);
                LOGI("Attached Snapdragon 8 Gen 3 strict threadpools (decode=%d big cores, prefill=%d cores)",
                     decode_threads, cparams.n_threads_batch);
            }
        }
    }

    double load_ms = fold4::now_ms() - t0;
    auto mem_after = fold4::read_memory_snapshot();
    g_loaded_path = model_path;
    g_active_backend_label = resolved_backend;
    g_n_ctx = (int32_t)cparams.n_ctx;
    g_n_batch = (int32_t)cparams.n_batch;
    g_n_past = 0;

    std::string arch = read_meta_str(g_model, "general.architecture");
    std::string mname = read_meta_str(g_model, "general.name");
    uint64_t n_params = llama_model_n_params(g_model);
    uint64_t m_size = llama_model_size(g_model);
    int32_t n_layers = llama_model_n_layer(g_model);
    int32_t n_nextn = llama_model_n_layer_nextn(g_model);

    std::ostringstream os;
    os << "{\"ok\":true"
       << ",\"loadMs\":" << load_ms
       << ",\"backend\":\"" << fold4::json_escape(resolved_backend) << "\""
       << ",\"architecture\":\"" << fold4::json_escape(arch) << "\""
       << ",\"modelName\":\"" << fold4::json_escape(mname) << "\""
       << ",\"nParams\":" << n_params
       << ",\"modelSizeBytes\":" << m_size
       << ",\"nLayers\":" << n_layers
       << ",\"nLayerNextn\":" << n_nextn
       << ",\"nCtx\":" << g_n_ctx
       << ",\"memBefore\":" << memory_to_json(mem_before)
       << ",\"memAfter\":" << memory_to_json(mem_after)
       << "}";
    return utf8_to_jstring(env, os.str());
}

JNIEXPORT void JNICALL
Java_com_fold4llm_app_nativebridge_NativeEngine_nativeUnloadModel(JNIEnv * /*env*/, jobject /*thiz*/) {
    g_cancel.store(true);
    std::lock_guard<std::mutex> lk(g_engine_mutex);
    unload_internal();
    g_cancel.store(false);
}

JNIEXPORT void JNICALL
Java_com_fold4llm_app_nativebridge_NativeEngine_nativeCancel(JNIEnv * /*env*/, jobject /*thiz*/) {
    g_cancel.store(true);
}

JNIEXPORT void JNICALL
Java_com_fold4llm_app_nativebridge_NativeEngine_nativeClearContext(JNIEnv * /*env*/, jobject /*thiz*/) {
    std::lock_guard<std::mutex> lk(g_engine_mutex);
    if (g_ctx) {
        llama_memory_clear(llama_get_memory(g_ctx), true);
        g_n_past = 0;
    }
}

JNIEXPORT jstring JNICALL
Java_com_fold4llm_app_nativebridge_NativeEngine_nativeApplyChatTemplate(
        JNIEnv * env,
        jobject /*thiz*/,
        jobjectArray jRoles,
        jobjectArray jContents,
        jboolean addAssistant) {
    std::lock_guard<std::mutex> lk(g_engine_mutex);
    if (!g_model || !jRoles || !jContents) {
        return utf8_to_jstring(env, "");
    }
    jsize n = env->GetArrayLength(jRoles);
    if (n <= 0 || n != env->GetArrayLength(jContents)) {
        return utf8_to_jstring(env, "");
    }
    std::vector<std::string> roles((size_t)n);
    std::vector<std::string> contents((size_t)n);
    std::vector<llama_chat_message> msgs((size_t)n);
    for (jsize i = 0; i < n; i++) {
        jstring jr = (jstring)env->GetObjectArrayElement(jRoles, i);
        jstring jc = (jstring)env->GetObjectArrayElement(jContents, i);
        roles[(size_t)i] = jstr_to_std(env, jr);
        contents[(size_t)i] = jstr_to_std(env, jc);
        if (jr) env->DeleteLocalRef(jr);
        if (jc) env->DeleteLocalRef(jc);
        msgs[(size_t)i] = { roles[(size_t)i].c_str(), contents[(size_t)i].c_str() };
    }

    const char * tmpl = llama_model_chat_template(g_model, nullptr);
    int32_t needed = llama_chat_apply_template(tmpl, msgs.data(), msgs.size(), addAssistant == JNI_TRUE, nullptr, 0);
    if (needed <= 0) {
        // Fallback to ChatML if GGUF template is absent or unsupported by built-in matcher
        needed = llama_chat_apply_template("chatml", msgs.data(), msgs.size(), addAssistant == JNI_TRUE, nullptr, 0);
        tmpl = "chatml";
    }
    if (needed <= 0) {
        return utf8_to_jstring(env, "");
    }
    std::string out((size_t)needed + 1, '\0');
    int32_t written = llama_chat_apply_template(tmpl, msgs.data(), msgs.size(), addAssistant == JNI_TRUE, &out[0], (int32_t)out.size());
    if (written > 0) out.resize((size_t)written);
    else out.clear();
    return utf8_to_jstring(env, out);
}

JNIEXPORT jstring JNICALL
Java_com_fold4llm_app_nativebridge_NativeEngine_nativeGenerate(
        JNIEnv * env,
        jobject /*thiz*/,
        jstring jPrompt,
        jint maxTokens,
        jfloat temp,
        jfloat topP,
        jint topK,
        jfloat minP,
        jfloat repeatPenalty,
        jboolean clearHistory,
        jobject jTokenCb) {
    std::lock_guard<std::mutex> lk(g_engine_mutex);
    if (!g_model || !g_ctx) {
        return env->NewStringUTF("{\"ok\":false,\"error\":\"No hay ningún modelo cargado.\"}");
    }

    g_cancel.store(false);
    std::string prompt = jstr_to_std(env, jPrompt);
    const llama_vocab * vocab = llama_model_get_vocab(g_model);

    if (clearHistory == JNI_TRUE) {
        llama_memory_clear(llama_get_memory(g_ctx), true);
        g_n_past = 0;
    }

    auto tokens = tokenize_str(vocab, prompt, g_n_past == 0, true);
    if (tokens.empty()) {
        return env->NewStringUTF("{\"ok\":false,\"error\":\"Prompt vacío tras tokenizar.\"}");
    }
    if (g_n_past + (int32_t)tokens.size() + 16 >= g_n_ctx) {
        llama_memory_clear(llama_get_memory(g_ctx), true);
        g_n_past = 0;
        if ((int32_t)tokens.size() >= g_n_ctx - 16) {
            tokens.resize((size_t)(g_n_ctx - 16));
        }
    }

    jmethodID on_token_mid = nullptr;
    if (jTokenCb) {
        jclass cls = env->GetObjectClass(jTokenCb);
        on_token_mid = env->GetMethodID(cls, "onToken", "(Ljava/lang/String;)V");
    }

    // Build sampler chain (apply top-k/top-p/min-p BEFORE penalties as required by llama.h
    // to avoid scanning all 248k Qwen3/3.5 vocab logits on every generated token)
    auto sparams = llama_sampler_chain_default_params();
    llama_sampler * smpl = llama_sampler_chain_init(sparams);
    if (temp <= 0.0f) {
        if (repeatPenalty > 1.0f) {
            llama_sampler_chain_add(smpl, llama_sampler_init_top_k(64));
            llama_sampler_chain_add(smpl, llama_sampler_init_penalties(
                    llama_vocab_n_tokens(vocab), 64, repeatPenalty, 0.0f, 0.0f));
        }
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    } else {
        if (topK > 0) llama_sampler_chain_add(smpl, llama_sampler_init_top_k(topK));
        if (topP < 1.0f) llama_sampler_chain_add(smpl, llama_sampler_init_top_p(topP, 1));
        if (minP > 0.0f) llama_sampler_chain_add(smpl, llama_sampler_init_min_p(minP, 1));
        if (repeatPenalty > 1.0f) {
            llama_sampler_chain_add(smpl, llama_sampler_init_penalties(
                    llama_vocab_n_tokens(vocab), 64, repeatPenalty, 0.0f, 0.0f));
        }
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(temp));
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }

    llama_batch batch = llama_batch_init(g_n_batch, 0, 1);

    // Prefill
    double t_prefill_start = fold4::now_ms();
    int32_t n_prompt = (int32_t)tokens.size();
    bool failed = false;
    std::string error_msg;

    for (int32_t i = 0; i < n_prompt; i += g_n_batch) {
        if (g_cancel.load()) break;
        int32_t chunk = std::min<int32_t>(g_n_batch, n_prompt - i);
        batch.n_tokens = chunk;
        for (int32_t j = 0; j < chunk; j++) {
            batch.token[j] = tokens[(size_t)(i + j)];
            batch.pos[j] = g_n_past + j;
            batch.n_seq_id[j] = 1;
            batch.seq_id[j][0] = 0;
            batch.logits[j] = (i + j == n_prompt - 1) ? 1 : 0;
        }
        int32_t rc = llama_decode(g_ctx, batch);
        if (rc != 0) {
            failed = true;
            error_msg = (rc == 2) ? "Generación cancelada." : ("llama_decode falló en prefill (rc=" + std::to_string(rc) + ")");
            break;
        }
        g_n_past += chunk;
    }
    double t_prefill_end = fold4::now_ms();

    // Decode
    std::string generated_text;
    std::string utf8_pending;
    int32_t n_gen = 0;
    double ttft_ms = t_prefill_end - t_prefill_start;
    double t_decode_start = t_prefill_end;
    bool cancelled = g_cancel.load();

    bool pss_guard_logged = false;
    if (!failed && !cancelled) {
        for (int32_t step = 0; step < maxTokens; step++) {
            if (g_cancel.load()) {
                cancelled = true;
                break;
            }
            if (g_n_past >= g_n_ctx - 1) break;

            llama_token next_tok = llama_sampler_sample(smpl, g_ctx, -1);
            llama_sampler_accept(smpl, next_tok);

            if (step == 0) {
                ttft_ms = fold4::now_ms() - t_prefill_start;
                t_decode_start = fold4::now_ms();
            }

            if (llama_vocab_is_eog(vocab, next_tok)) {
                break;
            }

            std::string piece = token_to_str(vocab, next_tok);
            generated_text += piece;
            utf8_pending += piece;
            n_gen++;

            if (jTokenCb && on_token_mid && !utf8_pending.empty()) {
                std::string ready = take_complete_utf8(utf8_pending);
                if (!ready.empty()) {
                    jstring jp = utf8_to_jstring(env, ready);
                    if (jp) {
                        env->CallVoidMethod(jTokenCb, on_token_mid, jp);
                        env->DeleteLocalRef(jp);
                    }
                    if (env->ExceptionCheck()) {
                        env->ExceptionClear();
                    }
                }
            }

            batch.n_tokens = 1;
            batch.token[0] = next_tok;
            batch.pos[0] = g_n_past;
            batch.n_seq_id[0] = 1;
            batch.seq_id[0][0] = 0;
            batch.logits[0] = 1;

            int32_t rc = llama_decode(g_ctx, batch);
            if (rc != 0) {
                if (rc == 2) {
                    cancelled = true;
                } else {
                    failed = true;
                    error_msg = "llama_decode falló en generación (rc=" + std::to_string(rc) + ")";
                }
                break;
            }
            g_n_past++;

            // HyperOS 3 itgsa_mem_kill guard: shed cold file-backed pages if PSS >= 7.2 GiB
            // (measured HyperOS 3 kill threshold is ~8.7 GiB PSS on 16 GB MIX Fold 4)
            if ((step & 31) == 31 && !g_loaded_path.empty()) {
                auto snap = fold4::read_memory_snapshot();
                if (snap.pss_kb >= 7200LL * 1024LL) {
                    drop_file_page_cache(g_loaded_path);
                    if (!pss_guard_logged) {
                        pss_guard_logged = true;
                        LOGW("HyperOS PSS guard triggered at %lld MB PSS (techo itgsa_mem_kill ~8700 MB)", (long long)(snap.pss_kb / 1024));
                    }
                }
            }
        }
    }

    double t_decode_end = fold4::now_ms();
    double prefill_ms = std::max(0.001, t_prefill_end - t_prefill_start);
    double decode_ms = std::max(0.001, t_decode_end - t_decode_start);
    double prefill_tps = (double)n_prompt / (prefill_ms / 1000.0);
    double decode_tps = (n_gen > 1) ? ((double)(n_gen - 1) / (decode_ms / 1000.0)) : ((double)n_gen / (decode_ms / 1000.0));

    llama_batch_free(batch);
    llama_sampler_free(smpl);

    auto mem_end = fold4::read_memory_snapshot();
    auto thm_end = fold4::read_thermal_snapshot();

    std::ostringstream os;
    os << "{\"ok\":" << (!failed ? "true" : "false")
       << ",\"cancelled\":" << (cancelled ? "true" : "false")
       << ",\"error\":\"" << fold4::json_escape(error_msg) << "\""
       << ",\"promptTokens\":" << n_prompt
       << ",\"genTokens\":" << n_gen
       << ",\"prefillMs\":" << prefill_ms
       << ",\"prefillTps\":" << prefill_tps
       << ",\"decodeMs\":" << decode_ms
       << ",\"decodeTps\":" << decode_tps
       << ",\"ttftMs\":" << ttft_ms
       << ",\"nPast\":" << g_n_past
       << ",\"text\":\"" << fold4::json_escape(generated_text) << "\""
       << ",\"memory\":" << memory_to_json(mem_end)
       << ",\"thermal\":" << thermal_to_json(thm_end)
       << "}";
    return utf8_to_jstring(env, os.str());
}

JNIEXPORT jstring JNICALL
Java_com_fold4llm_app_nativebridge_NativeEngine_nativeRunBenchPrefillDecode(
        JNIEnv * env,
        jobject /*thiz*/,
        jint promptTokens,
        jint genTokens,
        jboolean dropCache,
        jboolean traceOps) {
    std::lock_guard<std::mutex> lk(g_engine_mutex);
    if (!g_model || !g_ctx) {
        return env->NewStringUTF("{\"ok\":false,\"error\":\"No hay ningún modelo cargado.\"}");
    }
    g_cancel.store(false);

    if (dropCache == JNI_TRUE) {
        drop_file_page_cache(g_loaded_path);
    }

    {
        std::lock_guard<std::mutex> tlk(g_trace_mutex);
        g_op_counts.clear();
        g_backend_op_totals.clear();
    }

    llama_context * run_ctx = g_ctx;
    llama_context * temp_trace_ctx = nullptr;
    if (traceOps == JNI_TRUE) {
        llama_context_params tc = llama_context_default_params();
        tc.n_ctx = 256;
        tc.n_batch = 64;
        tc.n_ubatch = 64;
        tc.n_threads = 4;
        tc.n_threads_batch = 4;
        tc.flash_attn_type = (g_active_backend_label.find("CPU") != std::string::npos)
                ? LLAMA_FLASH_ATTN_TYPE_DISABLED
                : LLAMA_FLASH_ATTN_TYPE_AUTO;
        tc.cb_eval = eval_trace_cb;
        temp_trace_ctx = llama_init_from_model(g_model, tc);
        if (temp_trace_ctx) {
            run_ctx = temp_trace_ctx;
            g_trace_ops.store(true);
        }
    }

    if (!temp_trace_ctx) {
        llama_memory_clear(llama_get_memory(run_ctx), true);
        g_n_past = 0;
    }

    const llama_vocab * vocab = llama_model_get_vocab(g_model);
    int32_t n_vocab = llama_vocab_n_tokens(vocab);
    int32_t max_ctx_run = temp_trace_ctx ? 256 : g_n_ctx;
    int32_t max_batch_run = temp_trace_ctx ? 64 : g_n_batch;
    int32_t p_len = std::min<int32_t>(promptTokens, max_ctx_run - genTokens - 8);
    if (p_len < 1) p_len = 1;

    std::vector<llama_token> p_toks((size_t)p_len);
    for (int32_t i = 0; i < p_len; i++) {
        p_toks[(size_t)i] = (llama_token)(100 + (i * 37) % std::max<int32_t>(1000, n_vocab - 200));
    }

    auto mem_before = fold4::read_memory_snapshot();
    llama_batch batch = llama_batch_init(max_batch_run, 0, 1);

    // Prefill phase
    double t0 = fold4::now_ms();
    int32_t rc = 0;
    int32_t pos_cur = 0;
    for (int32_t i = 0; i < p_len; i += max_batch_run) {
        if (g_cancel.load()) { rc = 2; break; }
        int32_t chunk = std::min<int32_t>(max_batch_run, p_len - i);
        batch.n_tokens = chunk;
        for (int32_t j = 0; j < chunk; j++) {
            batch.token[j] = p_toks[(size_t)(i + j)];
            batch.pos[j] = pos_cur + j;
            batch.n_seq_id[j] = 1;
            batch.seq_id[j][0] = 0;
            batch.logits[j] = (i + j == p_len - 1) ? 1 : 0;
        }
        rc = llama_decode(run_ctx, batch);
        if (rc != 0) break;
        pos_cur += chunk;
    }
    double t1 = fold4::now_ms();

    // Decode phase (pure autoregressive greedy sampling, ignoring EOG so length is exact)
    llama_sampler * greedy = llama_sampler_init_greedy();
    int32_t n_gen_done = 0;
    double ttft_ms = t1 - t0;
    double t_gen_start = t1;

    if (rc == 0 && !g_cancel.load()) {
        for (int32_t s = 0; s < genTokens; s++) {
            if (g_cancel.load()) { rc = 2; break; }
            llama_token tok = llama_sampler_sample(greedy, run_ctx, -1);
            if (s == 0) {
                ttft_ms = fold4::now_ms() - t0;
                t_gen_start = fold4::now_ms();
            }
            n_gen_done++;
            if (s == genTokens - 1) break;

            batch.n_tokens = 1;
            batch.token[0] = tok;
            batch.pos[0] = pos_cur;
            batch.n_seq_id[0] = 1;
            batch.seq_id[0][0] = 0;
            batch.logits[0] = 1;
            rc = llama_decode(run_ctx, batch);
            if (rc != 0) break;
            pos_cur++;
        }
    }
    double t2 = fold4::now_ms();
    g_trace_ops.store(false);
    if (!temp_trace_ctx) {
        g_n_past = pos_cur;
    } else {
        llama_free(temp_trace_ctx);
        temp_trace_ctx = nullptr;
    }

    llama_sampler_free(greedy);
    llama_batch_free(batch);
    auto mem_after = fold4::read_memory_snapshot();
    auto thm_after = fold4::read_thermal_snapshot();

    double prefill_ms = std::max(0.001, t1 - t0);
    double decode_ms = std::max(0.001, t2 - t_gen_start);
    double prefill_tps = (double)p_len / (prefill_ms / 1000.0);
    double decode_tps = (n_gen_done > 1) ? ((double)(n_gen_done - 1) / (decode_ms / 1000.0)) : 0.0;

    std::ostringstream os;
    os << "{\"ok\":" << (rc == 0 ? "true" : "false")
       << ",\"rc\":" << rc
       << ",\"promptTokens\":" << p_len
       << ",\"genTokens\":" << n_gen_done
       << ",\"prefillMs\":" << prefill_ms
       << ",\"prefillTps\":" << prefill_tps
       << ",\"decodeMs\":" << decode_ms
       << ",\"decodeTps\":" << decode_tps
       << ",\"ttftMs\":" << ttft_ms
       << ",\"deltaMajflt\":" << (mem_after.majflt - mem_before.majflt)
       << ",\"deltaMinflt\":" << (mem_after.minflt - mem_before.minflt)
       << ",\"memoryBefore\":" << memory_to_json(mem_before)
       << ",\"memoryAfter\":" << memory_to_json(mem_after)
       << ",\"thermal\":" << thermal_to_json(thm_after);

    if (traceOps == JNI_TRUE) {
        std::lock_guard<std::mutex> tlk(g_trace_mutex);
        os << ",\"backendTotals\":{";
        bool first = true;
        for (const auto & kv : g_backend_op_totals) {
            if (!first) os << ",";
            first = false;
            os << "\"" << fold4::json_escape(kv.first) << "\":" << kv.second;
        }
        os << "},\"opBreakdown\":[";
        first = true;
        for (const auto & kv : g_op_counts) {
            if (!first) os << ",";
            first = false;
            auto sep = kv.first.find('|');
            std::string bk = (sep != std::string::npos) ? kv.first.substr(0, sep) : "CPU";
            std::string op = (sep != std::string::npos) ? kv.first.substr(sep + 1) : kv.first;
            os << "{\"backend\":\"" << fold4::json_escape(bk)
               << "\",\"op\":\"" << fold4::json_escape(op)
               << "\",\"count\":" << kv.second << "}";
        }
        os << "]";
    }

    os << "}";
    return utf8_to_jstring(env, os.str());
}

} // extern "C"

#pragma clang diagnostic pop
