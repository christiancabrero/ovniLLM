#pragma once

#include <dirent.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <sys/resource.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>

#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <set>
#include <sstream>
#include <string>
#include <vector>

namespace fold4 {

inline double now_ms() {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (double)ts.tv_sec * 1000.0 + (double)ts.tv_nsec * 1e-6;
}

inline std::string json_escape(const std::string & s) {
    std::string out;
    out.reserve(s.size() + 16);
    for (unsigned char c : s) {
        switch (c) {
            case '\"': out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\b': out += "\\b";  break;
            case '\f': out += "\\f";  break;
            case '\n': out += "\\n";  break;
            case '\r': out += "\\r";  break;
            case '\t': out += "\\t";  break;
            default:
                if (c < 0x20) {
                    char buf[8];
                    snprintf(buf, sizeof(buf), "\\u%04x", c);
                    out += buf;
                } else {
                    out.push_back((char)c);
                }
        }
    }
    return out;
}

struct MemorySnapshot {
    int64_t mem_total_kb = 0;
    int64_t mem_avail_kb = 0;
    int64_t swap_total_kb = 0;
    int64_t swap_free_kb = 0;
    int64_t rss_kb = 0;
    int64_t pss_kb = 0;
    int64_t swap_pss_kb = 0;
    int64_t dma_buf_kb = 0;
    int64_t majflt = 0;
    int64_t minflt = 0;
};

inline MemorySnapshot read_memory_snapshot() {
    MemorySnapshot m;
    {
        std::ifstream f("/proc/meminfo");
        std::string line;
        while (std::getline(f, line)) {
            int64_t val = 0;
            if (sscanf(line.c_str(), "MemTotal: %lld kB", (long long *)&val) == 1) m.mem_total_kb = val;
            else if (sscanf(line.c_str(), "MemAvailable: %lld kB", (long long *)&val) == 1) m.mem_avail_kb = val;
            else if (sscanf(line.c_str(), "SwapTotal: %lld kB", (long long *)&val) == 1) m.swap_total_kb = val;
            else if (sscanf(line.c_str(), "SwapFree: %lld kB", (long long *)&val) == 1) m.swap_free_kb = val;
        }
    }
    {
        std::ifstream f("/proc/self/smaps_rollup");
        std::string line;
        while (std::getline(f, line)) {
            int64_t val = 0;
            if (sscanf(line.c_str(), "Rss: %lld kB", (long long *)&val) == 1) m.rss_kb = val;
            else if (sscanf(line.c_str(), "Pss: %lld kB", (long long *)&val) == 1) m.pss_kb = val;
            else if (sscanf(line.c_str(), "SwapPss: %lld kB", (long long *)&val) == 1) m.swap_pss_kb = val;
        }
    }
    // Deduplicate DMA-BUF allocations by inode via /proc/self/fdinfo/* (critical for HTP/RPCMEM)
    {
        DIR * d = opendir("/proc/self/fdinfo");
        if (d) {
            std::set<uint64_t> seen_inodes;
            int64_t total_dma_bytes = 0;
            struct dirent * ent;
            while ((ent = readdir(d)) != nullptr) {
                if (ent->d_name[0] == '.') continue;
                std::string p = std::string("/proc/self/fdinfo/") + ent->d_name;
                std::ifstream f(p);
                if (!f.is_open()) continue;
                std::string line;
                int64_t sz = -1;
                uint64_t ino = 0;
                bool is_dmabuf = false;
                while (std::getline(f, line)) {
                    if (line.rfind("exp_name:", 0) == 0) is_dmabuf = true;
                    else if (line.rfind("size:", 0) == 0) sz = strtoll(line.c_str() + 5, nullptr, 10);
                    else if (line.rfind("ino:", 0) == 0) ino = strtoull(line.c_str() + 4, nullptr, 10);
                }
                if (is_dmabuf && sz > 0) {
                    if (ino == 0 || seen_inodes.insert(ino).second) {
                        total_dma_bytes += sz;
                    }
                }
            }
            closedir(d);
            m.dma_buf_kb = total_dma_bytes / 1024;
        }
    }
    struct rusage ru {};
    if (getrusage(RUSAGE_SELF, &ru) == 0) {
        m.majflt = ru.ru_majflt;
        m.minflt = ru.ru_minflt;
    }
    return m;
}

struct ThermalSnapshot {
    float cpu_max_c = -1.0f;
    float gpu_max_c = -1.0f;
    float nsp_max_c = -1.0f;
    float ddr_c = -1.0f;
    float skin_c = -1.0f;
    float battery_c = -1.0f;
};

inline ThermalSnapshot read_thermal_snapshot() {
    ThermalSnapshot t;
    DIR * d = opendir("/sys/class/thermal");
    if (!d) return t;
    struct dirent * ent;
    while ((ent = readdir(d)) != nullptr) {
        if (strncmp(ent->d_name, "thermal_zone", 12) != 0) continue;
        std::string base = std::string("/sys/class/thermal/") + ent->d_name;
        std::ifstream ft(base + "/type");
        std::ifstream fv(base + "/temp");
        if (!ft.is_open() || !fv.is_open()) continue;
        std::string type;
        int64_t raw = 0;
        std::getline(ft, type);
        fv >> raw;
        float c = (raw > 1000) ? ((float)raw / 1000.0f) : (float)raw;
        if (c < -20.0f || c > 130.0f) continue;

        if (type.find("cpu") != std::string::npos) {
            if (c > t.cpu_max_c) t.cpu_max_c = c;
        } else if (type.find("gpu") != std::string::npos) {
            if (c > t.gpu_max_c) t.gpu_max_c = c;
        } else if (type.find("nsp") != std::string::npos || type.find("cdsp") != std::string::npos) {
            if (c > t.nsp_max_c) t.nsp_max_c = c;
        } else if (type == "ddr") {
            t.ddr_c = c;
        } else if (type.find("skin") != std::string::npos || type.find("quiet") != std::string::npos) {
            if (t.skin_c < 0 || c > t.skin_c) t.skin_c = c;
        } else if (type == "battery") {
            t.battery_c = c;
        }
    }
    closedir(d);
    return t;
}

struct HexagonProbeResult {
    bool lib_loaded = false;
    bool rpcmem_ok = false;
    bool unsigned_pd_ok = false;
    uint32_t arch_ver = 0;
    uint32_t hvx_128b_count = 0;
    uint32_t vtcm_bytes = 0;
    uint32_t async_fastrpc = 0;
    std::string note;
};

struct remote_rpc_control_unsigned_module {
    int domain;
    int enable;
};

struct remote_dsp_capability {
    uint32_t domain;
    uint32_t attribute_ID;
    uint32_t capability;
};

inline HexagonProbeResult probe_hexagon_fastrpc() {
    HexagonProbeResult r;
    void * lib = dlopen("libcdsprpc.so", RTLD_NOW);
    if (!lib) lib = dlopen("/vendor/lib64/libcdsprpc.so", RTLD_NOW);
    if (!lib) {
        r.note = std::string("dlopen(libcdsprpc.so) failed: ") + (dlerror() ? dlerror() : "unknown");
        return r;
    }
    r.lib_loaded = true;

    typedef void * (*rpcmem_alloc_fn)(int, uint32_t, int);
    typedef void   (*rpcmem_free_fn)(void *);
    typedef int    (*rpcmem_to_fd_fn)(void *);
    typedef int    (*remote_session_control_fn)(uint32_t, void *, uint32_t);
    typedef int    (*remote_handle_control_fn)(uint32_t, void *, uint32_t);

    auto p_alloc = (rpcmem_alloc_fn)dlsym(lib, "rpcmem_alloc");
    auto p_free  = (rpcmem_free_fn)dlsym(lib, "rpcmem_free");
    auto p_to_fd = (rpcmem_to_fd_fn)dlsym(lib, "rpcmem_to_fd");
    auto p_sctrl = (remote_session_control_fn)dlsym(lib, "remote_session_control");
    auto p_hctrl = (remote_handle_control_fn)dlsym(lib, "remote_handle_control");

    if (p_alloc && p_free && p_to_fd) {
        void * buf = p_alloc(25, 1, 65536);
        if (buf) {
            r.rpcmem_ok = (p_to_fd(buf) >= 0);
            p_free(buf);
        }
    }
    if (p_sctrl) {
        remote_rpc_control_unsigned_module req { 3, 1 };
        int err = p_sctrl(8, &req, sizeof(req));
        r.unsigned_pd_ok = (err == 0);
        if (err != 0) {
            char b[96];
            snprintf(b, sizeof(b), "UNSIGNED_PD ret=0x%x (puede estar ya abierto por ggml-hexagon)", (unsigned)err);
            r.note = b;
        }
    }
    if (p_hctrl) {
        auto q = [&](uint32_t attr) -> uint32_t {
            remote_dsp_capability c { 3, attr, 0 };
            return (p_hctrl(2, &c, sizeof(c)) == 0) ? c.capability : 0;
        };
        uint32_t unsigned_cap = q(1);
        r.hvx_128b_count = q(3);
        r.vtcm_bytes     = q(4);
        r.arch_ver       = q(6);
        r.async_fastrpc  = q(9);
        if (!r.unsigned_pd_ok && unsigned_cap == 1 && r.arch_ver > 0) {
            r.unsigned_pd_ok = true;
            r.note = "CDSP unsigned PD soportado y sesión activa (ggml-hexagon)";
        }
    }
    if (r.note.empty()) {
        r.note = r.unsigned_pd_ok ? "FastRPC CDSP unsigned PD accessible" : "FastRPC loaded, unsigned PD check incomplete";
    }
    return r;
}

struct OpenClProbeResult {
    bool available = false;
    std::string device_name;
    std::string version;
    uint32_t compute_units = 0;
    double global_mem_gib = 0.0;
    double max_alloc_gib = 0.0;
};

inline OpenClProbeResult probe_opencl_gpu() {
    OpenClProbeResult r;
    void * lib = dlopen("libOpenCL.so", RTLD_NOW);
    if (!lib) lib = dlopen("/vendor/lib64/libOpenCL.so", RTLD_NOW);
    if (!lib) return r;

    typedef int32_t  cl_int;
    typedef uint32_t cl_uint;
    typedef uint64_t cl_ulong;
    typedef void *   cl_platform_id;
    typedef void *   cl_device_id;

    auto clGetPlatformIDs = (cl_int(*)(cl_uint, cl_platform_id *, cl_uint *))dlsym(lib, "clGetPlatformIDs");
    auto clGetDeviceIDs   = (cl_int(*)(cl_platform_id, cl_ulong, cl_uint, cl_device_id *, cl_uint *))dlsym(lib, "clGetDeviceIDs");
    auto clGetDeviceInfo  = (cl_int(*)(cl_device_id, cl_uint, size_t, void *, size_t *))dlsym(lib, "clGetDeviceInfo");
    if (!clGetPlatformIDs || !clGetDeviceIDs || !clGetDeviceInfo) return r;

    cl_platform_id plat = nullptr;
    cl_uint nplat = 0;
    if (clGetPlatformIDs(1, &plat, &nplat) == 0 && nplat > 0) {
        cl_device_id dev = nullptr;
        cl_uint ndev = 0;
        if (clGetDeviceIDs(plat, 0xFFFFFFFFULL, 1, &dev, &ndev) == 0 && ndev > 0) {
            char name[256] = {0}, ver[256] = {0};
            cl_ulong gmem = 0, maxa = 0;
            cl_uint cu = 0;
            clGetDeviceInfo(dev, 0x102B, sizeof(name), name, nullptr);
            clGetDeviceInfo(dev, 0x102F, sizeof(ver), ver, nullptr);
            clGetDeviceInfo(dev, 0x101F, sizeof(gmem), &gmem, nullptr);
            clGetDeviceInfo(dev, 0x1010, sizeof(maxa), &maxa, nullptr);
            clGetDeviceInfo(dev, 0x1002, sizeof(cu), &cu, nullptr);
            r.available = true;
            r.device_name = name;
            r.version = ver;
            r.compute_units = cu;
            r.global_mem_gib = (double)gmem / (1024.0 * 1024.0 * 1024.0);
            r.max_alloc_gib = (double)maxa / (1024.0 * 1024.0 * 1024.0);
        }
    }
    return r;
}

struct UfsBenchRow {
    int block_kb = 0;
    double mb_s = 0.0;
    double iops = 0.0;
    double p50_us = 0.0;
    double p95_us = 0.0;
};

struct UfsBenchResult {
    bool ok = false;
    bool used_o_direct = false;
    double seq_write_mbs = 0.0;
    double seq_read_mbs = 0.0;
    std::vector<UfsBenchRow> random_reads;
    std::string error;
};

inline UfsBenchResult run_ufs_o_direct_bench(const std::string & path, size_t file_mb = 128) {
    UfsBenchResult res;
    const size_t file_bytes = file_mb * 1024ULL * 1024ULL;
    const size_t chunk = 4 * 1024 * 1024;
    void * buf = nullptr;
    if (posix_memalign(&buf, 4096, chunk) != 0 || !buf) {
        res.error = "posix_memalign failed";
        return res;
    }
    memset(buf, 0x5A, chunk);

    int wfd = open(path.c_str(), O_CREAT | O_TRUNC | O_WRONLY, 0600);
    if (wfd < 0) {
        res.error = std::string("open write failed: ") + strerror(errno);
        free(buf);
        return res;
    }
    double t0 = now_ms();
    for (size_t off = 0; off < file_bytes; off += chunk) {
        if (write(wfd, buf, chunk) != (ssize_t)chunk) {
            res.error = std::string("write failed: ") + strerror(errno);
            close(wfd);
            unlink(path.c_str());
            free(buf);
            return res;
        }
    }
    fsync(wfd);
    double t1 = now_ms();
    res.seq_write_mbs = (double)file_mb / ((t1 - t0) / 1000.0);
    posix_fadvise(wfd, 0, (off_t)file_bytes, POSIX_FADV_DONTNEED);
    close(wfd);

    int rfd = open(path.c_str(), O_RDONLY | O_DIRECT);
    res.used_o_direct = (rfd >= 0);
    if (rfd < 0) {
        rfd = open(path.c_str(), O_RDONLY);
    }
    if (rfd < 0) {
        res.error = std::string("open read failed: ") + strerror(errno);
        unlink(path.c_str());
        free(buf);
        return res;
    }

    t0 = now_ms();
    for (size_t off = 0; off < file_bytes; off += 1024 * 1024) {
        if (pread(rfd, buf, 1024 * 1024, (off_t)off) != 1024 * 1024) break;
    }
    t1 = now_ms();
    res.seq_read_mbs = (double)file_mb / ((t1 - t0) / 1000.0);

    const struct { int kb; int iters; } cases[] = {
        { 4,    800 },
        { 64,   400 },
        { 256,  256 },
        { 1024, 128 },
    };
    for (const auto & c : cases) {
        size_t bs = (size_t)c.kb * 1024ULL;
        size_t nblocks = file_bytes / bs;
        std::vector<double> lats;
        lats.reserve(c.iters);
        uint64_t rng = 0x9e3779b97f4a7c15ULL ^ bs;
        double ts = now_ms();
        for (int i = 0; i < c.iters; i++) {
            rng ^= rng << 13; rng ^= rng >> 7; rng ^= rng << 17;
            off_t off = (off_t)((rng % nblocks) * bs);
            double a = now_ms();
            ssize_t n = pread(rfd, buf, bs, off);
            double b = now_ms();
            if (n != (ssize_t)bs) break;
            lats.push_back((b - a) * 1000.0);
        }
        double el_s = (now_ms() - ts) / 1000.0;
        if (!lats.empty() && el_s > 0.0) {
            std::sort(lats.begin(), lats.end());
            UfsBenchRow row;
            row.block_kb = c.kb;
            row.mb_s = ((double)lats.size() * (double)bs) / (el_s * 1024.0 * 1024.0);
            row.iops = (double)lats.size() / el_s;
            row.p50_us = lats[lats.size() / 2];
            row.p95_us = lats[(size_t)(lats.size() * 0.95)];
            res.random_reads.push_back(row);
        }
    }

    close(rfd);
    unlink(path.c_str());
    free(buf);
    res.ok = true;
    return res;
}

} // namespace fold4
