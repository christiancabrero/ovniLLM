#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <inttypes.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/resource.h>
#include <sys/stat.h>
#include <sys/time.h>
#include <time.h>
#include <unistd.h>

static double now_sec(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (double)ts.tv_sec + (double)ts.tv_nsec * 1e-9;
}

static int cmp_double(const void *a, const void *b) {
    double da = *(const double *)a;
    double db = *(const double *)b;
    return (da > db) - (da < db);
}

/* ---------- 1. FastRPC / Hexagon DSP probe ---------- */
struct remote_rpc_control_unsigned_module {
    int domain;
    int enable;
};

struct remote_dsp_capability {
    uint32_t domain;
    uint32_t attribute_ID;
    uint32_t capability;
};

static void probe_hexagon(void) {
    printf("=== 1. HEXAGON / FASTRPC PROBE ===\n");
    int fd_ro = open("/dev/adsprpc-smd", O_RDONLY);
    printf("open(/dev/adsprpc-smd, O_RDONLY): fd=%d errno=%d (%s)\n",
           fd_ro, fd_ro < 0 ? errno : 0, fd_ro < 0 ? strerror(errno) : "OK");
    if (fd_ro >= 0) close(fd_ro);

    int fd_rw = open("/dev/adsprpc-smd", O_RDWR);
    printf("open(/dev/adsprpc-smd, O_RDWR):   fd=%d errno=%d (%s)\n",
           fd_rw, fd_rw < 0 ? errno : 0, fd_rw < 0 ? strerror(errno) : "OK");
    if (fd_rw >= 0) close(fd_rw);

    int fd_sec = open("/dev/adsprpc-smd-secure", O_RDONLY);
    printf("open(/dev/adsprpc-smd-secure, O_RDONLY): fd=%d errno=%d (%s)\n",
           fd_sec, fd_sec < 0 ? errno : 0, fd_sec < 0 ? strerror(errno) : "OK");
    if (fd_sec >= 0) close(fd_sec);

    void *lib = dlopen("libcdsprpc.so", RTLD_NOW);
    if (!lib) {
        printf("dlopen(libcdsprpc.so) failed: %s\n", dlerror());
        lib = dlopen("/vendor/lib64/libcdsprpc.so", RTLD_NOW);
    }
    if (!lib) {
        printf("dlopen(/vendor/lib64/libcdsprpc.so) failed: %s\n", dlerror());
        return;
    }
    printf("dlopen(libcdsprpc.so): OK (%p)\n", lib);

    typedef void *(*rpcmem_alloc_fn)(int, uint32_t, int);
    typedef void (*rpcmem_free_fn)(void *);
    typedef int (*rpcmem_to_fd_fn)(void *);
    typedef int (*remote_session_control_fn)(uint32_t, void *, uint32_t);
    typedef int (*remote_handle_control_fn)(uint32_t, void *, uint32_t);
    typedef int (*dspqueue_create_fn)(int, uint32_t, uint32_t, uint32_t, void *, void *, void *, void **);
    typedef int (*dspqueue_close_fn)(void *);

    rpcmem_alloc_fn p_alloc = (rpcmem_alloc_fn)dlsym(lib, "rpcmem_alloc");
    rpcmem_free_fn p_free = (rpcmem_free_fn)dlsym(lib, "rpcmem_free");
    rpcmem_to_fd_fn p_to_fd = (rpcmem_to_fd_fn)dlsym(lib, "rpcmem_to_fd");
    remote_session_control_fn p_sess_ctrl = (remote_session_control_fn)dlsym(lib, "remote_session_control");
    remote_handle_control_fn p_hdl_ctrl = (remote_handle_control_fn)dlsym(lib, "remote_handle_control");
    dspqueue_create_fn p_qcreate = (dspqueue_create_fn)dlsym(lib, "dspqueue_create");
    dspqueue_close_fn p_qclose = (dspqueue_close_fn)dlsym(lib, "dspqueue_close");

    printf("Symbols: rpcmem_alloc=%p sess_ctrl=%p hdl_ctrl=%p dspqueue_create=%p\n",
           (void *)p_alloc, (void *)p_sess_ctrl, (void *)p_hdl_ctrl, (void *)p_qcreate);

    if (p_alloc && p_free && p_to_fd) {
        void *buf = p_alloc(25, 1, 65536); /* RPCMEM_HEAP_ID_SYSTEM=25, DEFAULT_FLAGS=1 */
        if (buf) {
            int fd = p_to_fd(buf);
            printf("rpcmem_alloc(64KB): OK ptr=%p fd=%d\n", buf, fd);
            p_free(buf);
        } else {
            printf("rpcmem_alloc(64KB): FAILED (NULL)\n");
        }
    }

    if (p_sess_ctrl) {
        /* DSPRPC_CONTROL_UNSIGNED_MODULE = 8, CDSP_DOMAIN_ID = 3 */
        struct remote_rpc_control_unsigned_module req = { .domain = 3, .enable = 1 };
        int err = p_sess_ctrl(8, &req, sizeof(req));
        printf("remote_session_control(UNSIGNED_PD, CDSP=3): ret=0x%x (%d)\n", (unsigned)err, err);
    }

    if (p_hdl_ctrl) {
        /* DSPRPC_GET_DSP_INFO = 2 */
        const struct { uint32_t id; const char *name; } attrs[] = {
            { 0, "DOMAIN_SUPPORT" },
            { 1, "UNSIGNED_PD_SUPPORT" },
            { 2, "HVX_SUPPORT_64B" },
            { 3, "HVX_SUPPORT_128B" },
            { 4, "VTCM_PAGE_MB" },
            { 5, "VTCM_COUNT" },
            { 6, "ARCH_VER" },
            { 7, "HMX_SUPPORT_DEPTH" },
            { 8, "HMX_SUPPORT_SPATIAL" },
            { 9, "ASYNC_FASTRPC_SUPPORT" },
            { 10, "STATUS_NOTIFICATION_SUPPORT" },
        };
        for (size_t i = 0; i < sizeof(attrs) / sizeof(attrs[0]); i++) {
            struct remote_dsp_capability cap = { .domain = 3, .attribute_ID = attrs[i].id, .capability = 0 };
            int err = p_hdl_ctrl(2, &cap, sizeof(cap));
            printf("  CDSP cap %-28s (id=%u): ret=0x%x val=%u (0x%x)\n",
                   attrs[i].name, attrs[i].id, (unsigned)err, cap.capability, cap.capability);
        }
    }

    if (p_qcreate && p_qclose) {
        void *q = NULL;
        int err = p_qcreate(3, 0, 65536, 65536, NULL, NULL, NULL, &q);
        printf("dspqueue_create(CDSP=3): ret=0x%x q=%p\n", (unsigned)err, q);
        if (err == 0 && q) p_qclose(q);
    }
}

/* ---------- 2. OpenCL (Adreno 750) probe ---------- */
typedef int32_t cl_int;
typedef uint32_t cl_uint;
typedef uint64_t cl_ulong;
typedef void *cl_platform_id;
typedef void *cl_device_id;

static void probe_opencl(void) {
    printf("\n=== 2. OPENCL (ADRENO GPU) PROBE ===\n");
    void *lib = dlopen("libOpenCL.so", RTLD_NOW);
    if (!lib) lib = dlopen("/vendor/lib64/libOpenCL.so", RTLD_NOW);
    if (!lib) {
        printf("dlopen(libOpenCL.so) failed: %s\n", dlerror());
        return;
    }
    typedef cl_int (*get_plat_fn)(cl_uint, cl_platform_id *, cl_uint *);
    typedef cl_int (*get_dev_fn)(cl_platform_id, cl_ulong, cl_uint, cl_device_id *, cl_uint *);
    typedef cl_int (*get_dev_info_fn)(cl_device_id, cl_uint, size_t, void *, size_t *);

    get_plat_fn clGetPlatformIDs = (get_plat_fn)dlsym(lib, "clGetPlatformIDs");
    get_dev_fn clGetDeviceIDs = (get_dev_fn)dlsym(lib, "clGetDeviceIDs");
    get_dev_info_fn clGetDeviceInfo = (get_dev_info_fn)dlsym(lib, "clGetDeviceInfo");

    cl_platform_id plats[4];
    cl_uint nplat = 0;
    cl_int err = clGetPlatformIDs(4, plats, &nplat);
    printf("clGetPlatformIDs: err=%d count=%u\n", err, nplat);
    for (cl_uint p = 0; p < nplat; p++) {
        cl_device_id devs[4];
        cl_uint ndev = 0;
        err = clGetDeviceIDs(plats[p], 0xFFFFFFFFULL /* CL_DEVICE_TYPE_ALL */, 4, devs, &ndev);
        for (cl_uint d = 0; d < ndev; d++) {
            char name[256] = {0}, ver[256] = {0}, ext[1024] = {0};
            cl_ulong gmem = 0, max_alloc = 0;
            cl_uint cu = 0;
            clGetDeviceInfo(devs[d], 0x102B /* NAME */, sizeof(name), name, NULL);
            clGetDeviceInfo(devs[d], 0x102F /* VERSION */, sizeof(ver), ver, NULL);
            clGetDeviceInfo(devs[d], 0x101F /* GLOBAL_MEM_SIZE */, sizeof(gmem), &gmem, NULL);
            clGetDeviceInfo(devs[d], 0x1010 /* MAX_MEM_ALLOC_SIZE */, sizeof(max_alloc), &max_alloc, NULL);
            clGetDeviceInfo(devs[d], 0x1002 /* MAX_COMPUTE_UNITS */, sizeof(cu), &cu, NULL);
            clGetDeviceInfo(devs[d], 0x1030 /* EXTENSIONS */, sizeof(ext), ext, NULL);
            printf("  Device: %s | %s | CUs=%u | GlobalMem=%.2f GiB | MaxAlloc=%.2f GiB\n",
                   name, ver, cu, (double)gmem / (1024.0 * 1024.0 * 1024.0),
                   (double)max_alloc / (1024.0 * 1024.0 * 1024.0));
            printf("  fp16=%s dot_prod=%s\n",
                   strstr(ext, "cl_khr_fp16") ? "YES" : "NO",
                   strstr(ext, "integer_dot_product") ? "YES" : "NO");
        }
    }
}

/* ---------- 3. UFS O_DIRECT Sequential + Random Read Benchmark ---------- */
static void bench_rand_read(int fd, size_t file_size, size_t block_size, int iters, void *buf) {
    double *lats = (double *)malloc((size_t)iters * sizeof(double));
    uint64_t rng = 0x123456789abcdef0ULL ^ (uint64_t)block_size;
    size_t max_blocks = file_size / block_size;
    double t_start = now_sec();
    for (int i = 0; i < iters; i++) {
        rng ^= rng << 13; rng ^= rng >> 7; rng ^= rng << 17;
        off_t off = (off_t)((rng % max_blocks) * block_size);
        double t0 = now_sec();
        ssize_t n = pread(fd, buf, block_size, off);
        double t1 = now_sec();
        if (n != (ssize_t)block_size) {
            printf("  [ERR] pread(%zu) failed: ret=%zd errno=%d (%s)\n", block_size, n, errno, strerror(errno));
            free(lats);
            return;
        }
        lats[i] = (t1 - t0) * 1e6; /* microseconds */
    }
    double elapsed = now_sec() - t_start;
    qsort(lats, (size_t)iters, sizeof(double), cmp_double);
    double mb_s = ((double)iters * (double)block_size) / (elapsed * 1024.0 * 1024.0);
    double iops = (double)iters / elapsed;
    printf("  RandRead O_DIRECT %4zu KB (%4d iters): %7.1f MB/s | %7.0f IOPS | p50=%6.1f us | p95=%6.1f us | p99=%6.1f us\n",
           block_size / 1024, iters, mb_s, iops,
           lats[iters / 2], lats[(int)(iters * 0.95)], lats[(int)(iters * 0.99)]);
    free(lats);
}

static void probe_ufs(const char *path) {
    printf("\n=== 3. UFS O_DIRECT BENCHMARK (%s) ===\n", path);
    const size_t FILE_MB = 256;
    const size_t FILE_SIZE = FILE_MB * 1024ULL * 1024ULL;
    const size_t BUF_SIZE = 4 * 1024 * 1024;
    void *buf = NULL;
    if (posix_memalign(&buf, 4096, BUF_SIZE) != 0) {
        printf("posix_memalign failed\n");
        return;
    }
    memset(buf, 0xA5, BUF_SIZE);

    /* Sequential Write */
    int fd = open(path, O_CREAT | O_TRUNC | O_WRONLY, 0600);
    if (fd < 0) {
        printf("open(%s) write failed: %s\n", path, strerror(errno));
        free(buf);
        return;
    }
    double t0 = now_sec();
    for (size_t off = 0; off < FILE_SIZE; off += BUF_SIZE) {
        if (write(fd, buf, BUF_SIZE) != (ssize_t)BUF_SIZE) {
            printf("write failed: %s\n", strerror(errno));
            break;
        }
    }
    fsync(fd);
    double t1 = now_sec();
    printf("  SeqWrite (256 MB, 4 MB + fsync):      %7.1f MB/s (%.3f s)\n",
           (double)FILE_MB / (t1 - t0), t1 - t0);
    posix_fadvise(fd, 0, (off_t)FILE_SIZE, POSIX_FADV_DONTNEED);
    close(fd);

    /* Sequential Read with O_DIRECT */
    int rfd = open(path, O_RDONLY | O_DIRECT);
    int used_direct = 1;
    if (rfd < 0) {
        printf("  O_DIRECT open failed (%s), falling back to POSIX_FADV_DONTNEED\n", strerror(errno));
        rfd = open(path, O_RDONLY);
        used_direct = 0;
    }
    if (rfd >= 0) {
        t0 = now_sec();
        for (size_t off = 0; off < FILE_SIZE; off += 1024 * 1024) {
            ssize_t n = pread(rfd, buf, 1024 * 1024, (off_t)off);
            if (n != 1024 * 1024) {
                printf("  seq pread failed: %zd (%s)\n", n, strerror(errno));
                break;
            }
        }
        t1 = now_sec();
        printf("  SeqRead  (%s, 256 MB, 1 MB): %7.1f MB/s (%.3f s)\n",
               used_direct ? "O_DIRECT" : "fadvise ",
               (double)FILE_MB / (t1 - t0), t1 - t0);

        bench_rand_read(rfd, FILE_SIZE, 4 * 1024, 2000, buf);
        bench_rand_read(rfd, FILE_SIZE, 64 * 1024, 1000, buf);
        bench_rand_read(rfd, FILE_SIZE, 256 * 1024, 512, buf);
        bench_rand_read(rfd, FILE_SIZE, 1024 * 1024, 256, buf);
        close(rfd);
    }

    unlink(path);
    free(buf);
}

int main(int argc, char **argv) {
    const char *ufs_path = (argc > 1) ? argv[1] : "/data/local/tmp/ufs_probe_256m.bin";
    probe_hexagon();
    probe_opencl();
    probe_ufs(ufs_path);
    return 0;
}
