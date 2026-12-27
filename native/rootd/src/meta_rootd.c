/*
 * meta_rootd - Isolated dual-ABI persistent privileged helper daemon for Meta.
 *
 * Security invariants:
 * - Strictly opt-in; launched only when the user enables Root power features.
 * - Authenticates every abstract Unix socket peer via SO_PEERCRED (uid == expectedUid).
 * - Enforces MRD1 binary framing with a hard 16 MiB payload cap.
 * - Uses component-by-component openat(O_NOFOLLOW) to prevent symlink traversal.
 * - Strictly restricts destructive/ownership ops to allowlisted roots and app data dirs.
 * - Clamps oom_score_adj to [-100, 0] and mlock total to <= 64 MiB on >= 6 GiB RAM.
 * - Uses dedicated iptables/ip6tables chain META_DPI_OUT with --queue-bypass + fail-open
 *   and parent-PID watchdog teardown so app death/crash never blackholes network or leaks mounts.
 * - Zero shell interpolation (fork/execv only); read-only access to legacy NClientV3 data.
 */

#define _GNU_SOURCE

#include <arpa/inet.h>
#include <ctype.h>
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <inttypes.h>
#include <limits.h>
#include <linux/fs.h>
#include <linux/netfilter.h>
#include <linux/netfilter/nfnetlink.h>
#include <linux/netfilter/nfnetlink_queue.h>
#include <linux/netlink.h>
#include <netinet/in.h>
#include <netinet/ip.h>
#include <netinet/ip6.h>
#include <netinet/tcp.h>
#include <netinet/udp.h>
#include <poll.h>
#include <pthread.h>
#include <signal.h>
#include <stdatomic.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <sys/mount.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/types.h>
#include <sys/un.h>
#include <sys/vfs.h>
#include <sys/wait.h>
#include <sys/xattr.h>
#include <unistd.h>

#ifndef F2FS_SUPER_MAGIC
#define F2FS_SUPER_MAGIC 0xF2F52010
#endif

#ifndef FS_COMPR_FL
#define FS_COMPR_FL 0x00000004
#endif

#ifndef MNT_DETACH
#define MNT_DETACH 2
#endif

#ifndef NFQA_CFG_F_FAIL_OPEN
#define NFQA_CFG_F_FAIL_OPEN (1 << 0)
#endif

#ifndef NFQA_CFG_F_GSO
#define NFQA_CFG_F_GSO (1 << 2)
#endif

#ifndef SOL_NETLINK
#define SOL_NETLINK 270
#endif

#ifndef NETLINK_NO_ENOBUFS
#define NETLINK_NO_ENOBUFS 5
#endif

#ifndef IOPRIO_WHO_PROCESS
#define IOPRIO_WHO_PROCESS 1
#endif

#define MRD_MAGIC 0x4D524431u
#define MRD_VERSION 1u
#define MRD_HEADER_SIZE 16u
#define MRD_MAX_PAYLOAD (16u * 1024u * 1024u)
#define MRD_MAX_ALLOWED_ROOTS 16
#define MRD_MAX_MLOCK_SLOTS 8
#define MRD_MAX_MLOCK_BYTES (64u * 1024u * 1024u)
#define MRD_MIN_RAM_MB_MLOCK 6144u
#define MRD_MAX_NOMEDIA_BYTES (64u * 1024u)
#define MRD_MAX_LEGACY_FILE_BYTES (128u * 1024u * 1024u)
#define MRD_NFQUEUE_NUM 24042u
#define MRD_NFQUEUE_MARK 0x40000000u
#define MRD_NFQUEUE_MARK_STR "0x40000000/0x40000000"
#define MRD_NFQUEUE_CHAIN "META_DPI_OUT"

/* Opcodes */
#define OP_PING 0x0001u
#define OP_SHUTDOWN 0x0002u
#define OP_LIST_ROOT_DIRS 0x0010u
#define OP_SCAN_GALLERY_BATCH 0x0011u
#define OP_OPEN_FD_RO 0x0012u
#define OP_DELETE_TREE 0x0013u
#define OP_FIX_OWNERSHIP 0x0014u
#define OP_SET_IOPRIO 0x0020u
#define OP_SET_OOM_ADJ 0x0021u
#define OP_MOUNT_TMPFS 0x0030u
#define OP_UMOUNT_TMPFS 0x0031u
#define OP_F2FS_COMPRESS 0x0032u
#define OP_MLOCK_FILE 0x0033u
#define OP_MUNLOCK_ALL 0x0034u
#define OP_NFQUEUE_START 0x0040u
#define OP_NFQUEUE_STOP 0x0041u
#define OP_NFQUEUE_STATUS 0x0042u
#define OP_COPY_LEGACY_DATA 0x0050u

/* Capability bitmask (mirrors RootModels.kt RootCapability) */
#define CAP_FUSE_BYPASS (1ULL << 0)
#define CAP_SCM_RIGHTS_FD (1ULL << 1)
#define CAP_IOPRIO_RT (1ULL << 2)
#define CAP_ART_COMPILE (1ULL << 3)
#define CAP_SILENT_OTA (1ULL << 4)
#define CAP_DOZE_WHITELIST (1ULL << 5)
#define CAP_OOM_ADJ (1ULL << 6)
#define CAP_DATA_MIGRATION (1ULL << 7)
#define CAP_TMPFS (1ULL << 8)
#define CAP_MLOCK (1ULL << 9)
#define CAP_F2FS_COMPRESS (1ULL << 10)
#define CAP_FSTRIM (1ULL << 11)
#define CAP_NFQUEUE_DPI (1ULL << 12)
#define CAP_TCP_BBR (1ULL << 13)
#define CAP_TCP_FASTOPEN (1ULL << 14)
#define CAP_REFRESH_RATE (1ULL << 15)

/* NFQUEUE desync modes */
#define NFQ_MODE_SPLIT_SNI 1u
#define NFQ_MODE_FAKE_BADSUM 2u
#define NFQ_MODE_FAKE_TTL 3u
#define NFQ_MODE_DISORDER 4u
#define NFQ_MODE_QUIC_SPLIT 5u

struct linux_dirent64 {
    uint64_t d_ino;
    int64_t d_off;
    unsigned short d_reclen;
    unsigned char d_type;
    char d_name[];
};

typedef struct {
    void *addr;
    size_t len;
    char path[PATH_MAX];
} mlock_slot_t;

typedef struct {
    uint8_t *data;
    size_t len;
    size_t cap;
} byte_buf_t;

typedef struct {
    uid_t expected_uid;
    gid_t expected_gid;
    pid_t app_pid;
    char sock_name[104];
    char app_cache_dir[PATH_MAX];
    char app_files_dir[PATH_MAX];
    char app_data_dir[PATH_MAX];
    char tmpfs_target[PATH_MAX];
    char allowed_roots[MRD_MAX_ALLOWED_ROOTS][PATH_MAX];
    int allowed_root_count;
} daemon_cfg_t;

static daemon_cfg_t g_cfg;
static atomic_int g_stop = 0;
static int g_listen_fd = -1;

static pthread_mutex_t g_state_mu = PTHREAD_MUTEX_INITIALIZER;
static bool g_tmpfs_mounted = false;
static uint32_t g_tmpfs_size_mb = 0;

static mlock_slot_t g_mlock_slots[MRD_MAX_MLOCK_SLOTS];
static size_t g_mlock_total_bytes = 0;

static pthread_mutex_t g_nfq_mu = PTHREAD_MUTEX_INITIALIZER;
static atomic_int g_nfq_running = 0;
static bool g_nfq_thread_started = false;
static pthread_t g_nfq_thread;
static int g_nfq_nl_fd = -1;
static uint8_t g_nfq_mode = 0;
static uint8_t g_nfq_ttl = 5;
static uint8_t g_nfq_include_quic = 0;
static uint8_t g_nfq_ipv6 = 0;
static atomic_uint_fast64_t g_nfq_packets_seen = 0;
static atomic_uint_fast64_t g_nfq_packets_desynced = 0;

/* ---------------- Little-endian helpers & dynamic buffer ---------------- */

static uint16_t read_le16(const uint8_t *p) {
    return (uint16_t)p[0] | ((uint16_t)p[1] << 8);
}

static uint32_t read_le32(const uint8_t *p) {
    return (uint32_t)p[0] |
           ((uint32_t)p[1] << 8) |
           ((uint32_t)p[2] << 16) |
           ((uint32_t)p[3] << 24);
}

static int32_t read_le32s(const uint8_t *p) {
    return (int32_t)read_le32(p);
}

static void write_le16(uint8_t *p, uint16_t v) {
    p[0] = (uint8_t)(v & 0xFFu);
    p[1] = (uint8_t)((v >> 8) & 0xFFu);
}

static void write_le32(uint8_t *p, uint32_t v) {
    p[0] = (uint8_t)(v & 0xFFu);
    p[1] = (uint8_t)((v >> 8) & 0xFFu);
    p[2] = (uint8_t)((v >> 16) & 0xFFu);
    p[3] = (uint8_t)((v >> 24) & 0xFFu);
}

static void write_le64(uint8_t *p, uint64_t v) {
    write_le32(p, (uint32_t)(v & 0xFFFFFFFFu));
    write_le32(p + 4, (uint32_t)((v >> 32) & 0xFFFFFFFFu));
}

static bool buf_reserve(byte_buf_t *b, size_t extra) {
    if (extra > MRD_MAX_PAYLOAD || b->len > MRD_MAX_PAYLOAD - extra) {
        return false;
    }
    size_t need = b->len + extra;
    if (need <= b->cap) {
        return true;
    }
    size_t new_cap = b->cap == 0 ? 4096u : b->cap * 2u;
    while (new_cap < need) {
        if (new_cap >= MRD_MAX_PAYLOAD) {
            new_cap = MRD_MAX_PAYLOAD;
            break;
        }
        new_cap *= 2u;
    }
    uint8_t *np = (uint8_t *)realloc(b->data, new_cap);
    if (!np) {
        return false;
    }
    b->data = np;
    b->cap = new_cap;
    return true;
}

static bool buf_append(byte_buf_t *b, const void *src, size_t n) {
    if (n == 0) {
        return true;
    }
    if (!buf_reserve(b, n)) {
        return false;
    }
    memcpy(b->data + b->len, src, n);
    b->len += n;
    return true;
}

static bool buf_append_u8(byte_buf_t *b, uint8_t v) {
    return buf_append(b, &v, 1u);
}

static bool buf_append_u16(byte_buf_t *b, uint16_t v) {
    uint8_t tmp[2];
    write_le16(tmp, v);
    return buf_append(b, tmp, 2u);
}

static bool buf_append_u32(byte_buf_t *b, uint32_t v) {
    uint8_t tmp[4];
    write_le32(tmp, v);
    return buf_append(b, tmp, 4u);
}

static bool buf_append_i32(byte_buf_t *b, int32_t v) {
    return buf_append_u32(b, (uint32_t)v);
}

static bool buf_append_i64(byte_buf_t *b, int64_t v) {
    uint8_t tmp[8];
    write_le64(tmp, (uint64_t)v);
    return buf_append(b, tmp, 8u);
}

static bool buf_append_u64(byte_buf_t *b, uint64_t v) {
    uint8_t tmp[8];
    write_le64(tmp, v);
    return buf_append(b, tmp, 8u);
}

static void buf_free(byte_buf_t *b) {
    free(b->data);
    b->data = NULL;
    b->len = 0;
    b->cap = 0;
}

/* ---------------- Strict path validation & safe syscalls ---------------- */

static bool path_is_clean_abs(const char *path) {
    if (!path || path[0] != '/') {
        return false;
    }
    size_t len = strlen(path);
    if (len == 0 || len >= PATH_MAX) {
        return false;
    }
    const char *p = path;
    while (*p) {
        unsigned char c = (unsigned char)*p;
        if (c < 0x20u || c == 0x7Fu) {
            return false;
        }
        if (p[0] == '/' && p[1] == '.' && p[2] == '.' && (p[3] == '/' || p[3] == '\0')) {
            return false;
        }
        p++;
    }
    return true;
}

static void trim_trailing_slashes(char *path) {
    size_t n = strlen(path);
    while (n > 1u && path[n - 1u] == '/') {
        path[n - 1u] = '\0';
        n--;
    }
}

static bool path_is_under_prefix(const char *path, const char *prefix, bool strict_child) {
    if (!path || !prefix || prefix[0] != '/') {
        return false;
    }
    size_t plen = strlen(prefix);
    while (plen > 1u && prefix[plen - 1u] == '/') {
        plen--;
    }
    size_t len = strlen(path);
    if (len < plen) {
        return false;
    }
    if (memcmp(path, prefix, plen) != 0) {
        return false;
    }
    if (len == plen) {
        return !strict_child;
    }
    return path[plen] == '/';
}

static bool path_is_strict_child_of_allowed_root(const char *path) {
    if (!path_is_clean_abs(path)) {
        return false;
    }
    if (strcmp(path, "/data/media") == 0 || strcmp(path, "/data/media/0") == 0) {
        return false;
    }
    for (int i = 0; i < g_cfg.allowed_root_count; i++) {
        if (path_is_under_prefix(path, g_cfg.allowed_roots[i], true)) {
            return true;
        }
    }
    return false;
}

static bool path_is_under_app_data(const char *path) {
    if (!path_is_clean_abs(path)) {
        return false;
    }
    if (g_cfg.app_data_dir[0] != '\0' && path_is_under_prefix(path, g_cfg.app_data_dir, false)) {
        return true;
    }
    if (g_cfg.app_files_dir[0] != '\0' && path_is_under_prefix(path, g_cfg.app_files_dir, false)) {
        return true;
    }
    if (g_cfg.app_cache_dir[0] != '\0' && path_is_under_prefix(path, g_cfg.app_cache_dir, false)) {
        return true;
    }
    return false;
}

/*
 * Component-by-component openat(O_NOFOLLOW) traversal starting from base_dir.
 * Guarantees no intermediate or final symlink can escape base_dir.
 */
static int open_under_base_nofollow(const char *base_dir, const char *full_path, int final_flags) {
    if (!path_is_under_prefix(full_path, base_dir, false)) {
        errno = EACCES;
        return -1;
    }
    size_t blen = strlen(base_dir);
    while (blen > 1u && base_dir[blen - 1u] == '/') {
        blen--;
    }
    char base_copy[PATH_MAX];
    if (blen >= sizeof(base_copy)) {
        errno = ENAMETOOLONG;
        return -1;
    }
    memcpy(base_copy, base_dir, blen);
    base_copy[blen] = '\0';

    int dirfd = open(base_copy, O_RDONLY | O_DIRECTORY | O_CLOEXEC);
    if (dirfd < 0) {
        return -1;
    }

    const char *rel = full_path + blen;
    while (*rel == '/') {
        rel++;
    }
    if (*rel == '\0') {
        if ((final_flags & O_DIRECTORY) != 0) {
            return dirfd;
        }
        close(dirfd);
        errno = EISDIR;
        return -1;
    }

    char comp[NAME_MAX + 1];
    while (*rel != '\0') {
        const char *slash = strchr(rel, '/');
        size_t clen = slash ? (size_t)(slash - rel) : strlen(rel);
        if (clen == 0) {
            rel++;
            continue;
        }
        if (clen > NAME_MAX) {
            close(dirfd);
            errno = ENAMETOOLONG;
            return -1;
        }
        memcpy(comp, rel, clen);
        comp[clen] = '\0';
        if (strcmp(comp, ".") == 0 || strcmp(comp, "..") == 0) {
            close(dirfd);
            errno = EACCES;
            return -1;
        }
        const char *next_rel = slash ? slash + 1 : "";
        while (*next_rel == '/') {
            next_rel++;
        }
        bool is_last = (*next_rel == '\0');
        int flags = is_last ? (final_flags | O_NOFOLLOW | O_CLOEXEC)
                            : (O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
        int next_fd = openat(dirfd, comp, flags);
        close(dirfd);
        if (next_fd < 0) {
            return -1;
        }
        dirfd = next_fd;
        rel = next_rel;
    }
    return dirfd;
}

static const char *find_matching_base_for_read(const char *path) {
    if (path_is_under_prefix(path, "/data/media", true)) {
        return "/data/media";
    }
    for (int i = 0; i < g_cfg.allowed_root_count; i++) {
        if (path_is_under_prefix(path, g_cfg.allowed_roots[i], false)) {
            return g_cfg.allowed_roots[i];
        }
    }
    return NULL;
}

static int run_execv_quiet(const char *const argv[]) {
    pid_t pid = fork();
    if (pid < 0) {
        return -errno;
    }
    if (pid == 0) {
        int devnull = open("/dev/null", O_RDWR);
        if (devnull >= 0) {
            dup2(devnull, STDIN_FILENO);
            dup2(devnull, STDOUT_FILENO);
            dup2(devnull, STDERR_FILENO);
            if (devnull > STDERR_FILENO) {
                close(devnull);
            }
        }
        execv(argv[0], (char *const *)argv);
        _exit(127);
    }
    int status = 0;
    while (waitpid(pid, &status, 0) < 0) {
        if (errno != EINTR) {
            return -errno;
        }
    }
    if (WIFEXITED(status)) {
        return WEXITSTATUS(status);
    }
    return -EIO;
}

static bool file_contains_token(const char *path, const char *needle) {
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) {
        return false;
    }
    char buf[4096];
    ssize_t n = read(fd, buf, sizeof(buf) - 1u);
    close(fd);
    if (n <= 0) {
        return false;
    }
    buf[n] = '\0';
    return strstr(buf, needle) != NULL;
}

static uint32_t read_mem_total_mb(void) {
    FILE *fp = fopen("/proc/meminfo", "re");
    if (!fp) {
        return 0;
    }
    char line[256];
    uint64_t kb = 0;
    while (fgets(line, sizeof(line), fp)) {
        if (strncmp(line, "MemTotal:", 9) == 0) {
            unsigned long long val = 0;
            if (sscanf(line + 9, "%llu", &val) == 1) {
                kb = (uint64_t)val;
            }
            break;
        }
    }
    fclose(fp);
    return (uint32_t)(kb / 1024u);
}

static bool probe_f2fs_on_app_data(void) {
    const char *target = g_cfg.app_files_dir[0] != '\0' ? g_cfg.app_files_dir : "/data";
    struct statfs sfs;
    if (statfs(target, &sfs) != 0) {
        return false;
    }
    return (uint64_t)sfs.f_type == (uint64_t)F2FS_SUPER_MAGIC;
}

static bool probe_nfqueue_support(void) {
    int nl = socket(AF_NETLINK, SOCK_RAW | SOCK_CLOEXEC, NETLINK_NETFILTER);
    if (nl < 0) {
        return false;
    }
    close(nl);
    if (access("/system/bin/iptables", X_OK) != 0) {
        return false;
    }
    const char *const argv[] = {"/system/bin/iptables", "-m", "connbytes", "--help", NULL};
    int rc = run_execv_quiet(argv);
    if (rc != 0) {
        return false;
    }
    const char *const argv2[] = {"/system/bin/iptables", "-j", "NFQUEUE", "--help", NULL};
    return run_execv_quiet(argv2) == 0;
}

static uint64_t probe_capabilities(uint32_t *out_mem_mb, uint8_t *out_f2fs, uint8_t *out_nfq,
                                   uint8_t *out_bbr, uint8_t *out_tfo) {
    uint64_t caps = 0;
    struct stat st;
    if (stat("/data/media/0", &st) == 0 && S_ISDIR(st.st_mode)) {
        caps |= CAP_FUSE_BYPASS | CAP_SCM_RIGHTS_FD;
    }
    caps |= CAP_ART_COMPILE | CAP_SILENT_OTA | CAP_DOZE_WHITELIST | CAP_OOM_ADJ |
            CAP_REFRESH_RATE | CAP_TMPFS | CAP_FSTRIM;

    /* Probe ioprio_set on self with current best-effort value */
    long iop = syscall(SYS_ioprio_get, IOPRIO_WHO_PROCESS, 0);
    if (iop >= 0) {
        caps |= CAP_IOPRIO_RT;
    }

    if (stat("/data/data/com.IlFforever.nclientv3", &st) == 0 && S_ISDIR(st.st_mode)) {
        caps |= CAP_DATA_MIGRATION;
    }

    uint32_t mem_mb = read_mem_total_mb();
    if (mem_mb >= MRD_MIN_RAM_MB_MLOCK) {
        caps |= CAP_MLOCK;
    }

    bool f2fs = probe_f2fs_on_app_data();
    if (f2fs) {
        caps |= CAP_F2FS_COMPRESS;
    }

    bool nfq = probe_nfqueue_support();
    if (nfq) {
        caps |= CAP_NFQUEUE_DPI;
    }

    bool bbr = file_contains_token("/proc/sys/net/ipv4/tcp_available_congestion_control", "bbr");
    if (bbr) {
        caps |= CAP_TCP_BBR;
    }

    bool tfo = (access("/proc/sys/net/ipv4/tcp_fastopen", W_OK) == 0);
    if (tfo) {
        caps |= CAP_TCP_FASTOPEN;
    }

    if (out_mem_mb) *out_mem_mb = mem_mb;
    if (out_f2fs) *out_f2fs = f2fs ? 1u : 0u;
    if (out_nfq) *out_nfq = nfq ? 1u : 0u;
    if (out_bbr) *out_bbr = bbr ? 1u : 0u;
    if (out_tfo) *out_tfo = tfo ? 1u : 0u;
    return caps;
}

/* ---------------- Socket I/O (exact read/write + SCM_RIGHTS) ---------------- */

static bool read_exact(int fd, uint8_t *dst, size_t n) {
    size_t got = 0;
    while (got < n) {
        ssize_t r = recv(fd, dst + got, n - got, 0);
        if (r < 0) {
            if (errno == EINTR) {
                continue;
            }
            return false;
        }
        if (r == 0) {
            return false;
        }
        got += (size_t)r;
    }
    return true;
}

static bool write_exact(int fd, const uint8_t *src, size_t n) {
    size_t sent = 0;
    while (sent < n) {
        ssize_t w = send(fd, src + sent, n - sent, MSG_NOSIGNAL);
        if (w < 0) {
            if (errno == EINTR) {
                continue;
            }
            return false;
        }
        if (w == 0) {
            return false;
        }
        sent += (size_t)w;
    }
    return true;
}

static bool send_mrd_response(int cfd, uint16_t opcode, uint32_t req_id,
                              const uint8_t *payload, uint32_t payload_len, int attach_fd) {
    uint8_t hdr[MRD_HEADER_SIZE];
    write_le32(hdr + 0, MRD_MAGIC);
    write_le16(hdr + 4, MRD_VERSION);
    write_le16(hdr + 6, opcode);
    write_le32(hdr + 8, req_id);
    write_le32(hdr + 12, payload_len);

    if (attach_fd >= 0) {
        struct iovec iov;
        iov.iov_base = hdr;
        iov.iov_len = sizeof(hdr);

        union {
            char buf[CMSG_SPACE(sizeof(int))];
            struct cmsghdr align;
        } u;
        memset(&u, 0, sizeof(u));

        struct msghdr msg;
        memset(&msg, 0, sizeof(msg));
        msg.msg_iov = &iov;
        msg.msg_iovlen = 1;
        msg.msg_control = u.buf;
        msg.msg_controllen = sizeof(u.buf);

        struct cmsghdr *cmsg = CMSG_FIRSTHDR(&msg);
        cmsg->cmsg_level = SOL_SOCKET;
        cmsg->cmsg_type = SCM_RIGHTS;
        cmsg->cmsg_len = CMSG_LEN(sizeof(int));
        memcpy(CMSG_DATA(cmsg), &attach_fd, sizeof(int));

        ssize_t s = -1;
        do {
            s = sendmsg(cfd, &msg, MSG_NOSIGNAL);
        } while (s < 0 && errno == EINTR);
        if (s != (ssize_t)sizeof(hdr)) {
            return false;
        }
    } else {
        if (!write_exact(cfd, hdr, sizeof(hdr))) {
            return false;
        }
    }
    if (payload_len > 0 && payload != NULL) {
        if (!write_exact(cfd, payload, payload_len)) {
            return false;
        }
    }
    return true;
}

static bool send_status_only(int cfd, uint16_t opcode, uint32_t req_id, int32_t status) {
    uint8_t p[4];
    write_le32(p, (uint32_t)status);
    return send_mrd_response(cfd, opcode, req_id, p, 4u, -1);
}

/* ---------------- Directory scan & gallery batch helpers ---------------- */

static bool is_image_ext(const char *name) {
    const char *dot = strrchr(name, '.');
    if (!dot || dot == name) {
        return false;
    }
    char ext[12];
    size_t i = 0;
    dot++;
    while (dot[i] != '\0' && i < sizeof(ext) - 1u) {
        ext[i] = (char)tolower((unsigned char)dot[i]);
        i++;
    }
    ext[i] = '\0';
    return strcmp(ext, "jpg") == 0 || strcmp(ext, "jpeg") == 0 ||
           strcmp(ext, "png") == 0 || strcmp(ext, "webp") == 0 ||
           strcmp(ext, "gif") == 0 || strcmp(ext, "bmp") == 0;
}

static bool is_dot_numeric_id(const char *name, int32_t *out_id) {
    if (name[0] != '.' || !isdigit((unsigned char)name[1])) {
        return false;
    }
    int64_t val = 0;
    for (size_t i = 1; name[i] != '\0'; i++) {
        if (!isdigit((unsigned char)name[i])) {
            return false;
        }
        val = val * 10 + (name[i] - '0');
        if (val > INT32_MAX) {
            return false;
        }
    }
    if (val <= 0) {
        return false;
    }
    *out_id = (int32_t)val;
    return true;
}

static bool read_clean_path_field(const uint8_t *src, size_t avail, size_t *io_pos,
                                  char *out_path, size_t out_cap) {
    if (*io_pos + 2u > avail) {
        return false;
    }
    uint16_t path_len = read_le16(src + *io_pos);
    *io_pos += 2u;
    if (path_len == 0 || path_len >= out_cap || *io_pos + path_len > avail) {
        return false;
    }
    if (memchr(src + *io_pos, '\0', path_len) != NULL) {
        return false;
    }
    memcpy(out_path, src + *io_pos, path_len);
    out_path[path_len] = '\0';
    *io_pos += path_len;
    if (!path_is_clean_abs(out_path)) {
        return false;
    }
    trim_trailing_slashes(out_path);
    return path_is_clean_abs(out_path);
}

static bool read_app_selinux_context(char *out_ctx, size_t out_cap) {
    if (g_cfg.app_cache_dir[0] == '\0' || out_cap < 8u) {
        return false;
    }
    ssize_t n = getxattr(g_cfg.app_cache_dir, "security.selinux", out_ctx, out_cap - 1u);
    if (n <= 0) {
        return false;
    }
    out_ctx[n] = '\0';
    while (n > 0 && out_ctx[n - 1] == '\0') {
        n--;
    }
    return n > 0;
}

static void apply_selinux_context_fd(int fd, const char *ctx) {
    if (fd < 0 || !ctx || ctx[0] == '\0') {
        return;
    }
    (void)fsetxattr(fd, "security.selinux", ctx, strlen(ctx) + 1u, 0);
}

static void handle_list_root_dirs(int cfd, uint32_t req_id, const uint8_t *payload, uint32_t plen) {
    size_t pos = 0;
    char dir_path[PATH_MAX];
    if (!read_clean_path_field(payload, plen, &pos, dir_path, sizeof(dir_path))) {
        send_status_only(cfd, OP_LIST_ROOT_DIRS, req_id, -EINVAL);
        return;
    }

    const char *base = find_matching_base_for_read(dir_path);
    if (!base) {
        send_status_only(cfd, OP_LIST_ROOT_DIRS, req_id, -EACCES);
        return;
    }
    int dfd = open_under_base_nofollow(base, dir_path, O_RDONLY | O_DIRECTORY);
    if (dfd < 0) {
        send_status_only(cfd, OP_LIST_ROOT_DIRS, req_id, -errno);
        return;
    }

    byte_buf_t out = {0};
    if (!buf_append_i32(&out, 0) || !buf_append_u32(&out, 0)) {
        close(dfd);
        buf_free(&out);
        send_status_only(cfd, OP_LIST_ROOT_DIRS, req_id, -ENOMEM);
        return;
    }

    uint8_t dbuf[32768];
    uint32_t count = 0;
    for (;;) {
        long nread = syscall(SYS_getdents64, dfd, dbuf, sizeof(dbuf));
        if (nread < 0) {
            close(dfd);
            buf_free(&out);
            send_status_only(cfd, OP_LIST_ROOT_DIRS, req_id, -errno);
            return;
        }
        if (nread == 0) {
            break;
        }
        long bpos = 0;
        while (bpos < nread) {
            struct linux_dirent64 *d = (struct linux_dirent64 *)(dbuf + bpos);
            bpos += d->d_reclen;
            if (strcmp(d->d_name, ".") == 0 || strcmp(d->d_name, "..") == 0) {
                continue;
            }
            if (d->d_type != DT_DIR && d->d_type != DT_UNKNOWN) {
                continue;
            }
            struct stat st;
            if (fstatat(dfd, d->d_name, &st, AT_SYMLINK_NOFOLLOW) != 0) {
                continue;
            }
            if (!S_ISDIR(st.st_mode)) {
                continue;
            }
            size_t nlen = strlen(d->d_name);
            if (nlen == 0 || nlen > 65535u) {
                continue;
            }
            if (!buf_append_u16(&out, (uint16_t)nlen) ||
                !buf_append(&out, d->d_name, nlen) ||
                !buf_append_i64(&out, (int64_t)st.st_mtim.tv_sec)) {
                close(dfd);
                buf_free(&out);
                send_status_only(cfd, OP_LIST_ROOT_DIRS, req_id, -ENOMEM);
                return;
            }
            count++;
        }
    }
    close(dfd);
    write_le32(out.data + 4, count);
    send_mrd_response(cfd, OP_LIST_ROOT_DIRS, req_id, out.data, (uint32_t)out.len, -1);
    buf_free(&out);
}

static void handle_scan_gallery_batch(int cfd, uint32_t req_id, const uint8_t *payload, uint32_t plen) {
    if (plen < 4u) {
        send_status_only(cfd, OP_SCAN_GALLERY_BATCH, req_id, -EINVAL);
        return;
    }
    uint32_t dir_count = read_le32(payload);
    if (dir_count > 4096u) {
        send_status_only(cfd, OP_SCAN_GALLERY_BATCH, req_id, -EINVAL);
        return;
    }

    byte_buf_t out = {0};
    if (!buf_append_i32(&out, 0) || !buf_append_u32(&out, dir_count)) {
        buf_free(&out);
        send_status_only(cfd, OP_SCAN_GALLERY_BATCH, req_id, -ENOMEM);
        return;
    }

    size_t pos = 4u;
    uint8_t dbuf[32768];
    uint8_t *nomedia_buf = (uint8_t *)malloc(MRD_MAX_NOMEDIA_BYTES);
    if (!nomedia_buf) {
        buf_free(&out);
        send_status_only(cfd, OP_SCAN_GALLERY_BATCH, req_id, -ENOMEM);
        return;
    }

    for (uint32_t i = 0; i < dir_count; i++) {
        char dir_path[PATH_MAX];
        if (!read_clean_path_field(payload, plen, &pos, dir_path, sizeof(dir_path))) {
            free(nomedia_buf);
            buf_free(&out);
            send_status_only(cfd, OP_SCAN_GALLERY_BATCH, req_id, -EINVAL);
            return;
        }

        const char *base = find_matching_base_for_read(dir_path);
        int dfd = base ? open_under_base_nofollow(base, dir_path, O_RDONLY | O_DIRECTORY) : -1;
        if (dfd < 0) {
            /* Record missing/unreadable gallery slot cleanly */
            if (!buf_append_u8(&out, 0u)) {
                free(nomedia_buf);
                buf_free(&out);
                send_status_only(cfd, OP_SCAN_GALLERY_BATCH, req_id, -ENOMEM);
                return;
            }
            continue;
        }

        struct stat dst;
        int64_t dir_mtime = (fstat(dfd, &dst) == 0) ? (int64_t)dst.st_mtim.tv_sec : 0;
        int32_t dot_id = -1;
        size_t nomedia_len = 0;
        uint64_t total_bytes = 0;
        uint32_t page_count = 0;

        /* Read .nomedia if present */
        int nfd = openat(dfd, ".nomedia", O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
        if (nfd >= 0) {
            struct stat nst;
            if (fstat(nfd, &nst) == 0 && S_ISREG(nst.st_mode)) {
                size_t want = (size_t)nst.st_size;
                if (want > MRD_MAX_NOMEDIA_BYTES) {
                    want = MRD_MAX_NOMEDIA_BYTES;
                }
                while (nomedia_len < want) {
                    ssize_t r = read(nfd, nomedia_buf + nomedia_len, want - nomedia_len);
                    if (r <= 0) {
                        break;
                    }
                    nomedia_len += (size_t)r;
                }
            }
            close(nfd);
        }

        byte_buf_t pages_buf = {0};
        for (;;) {
            long nread = syscall(SYS_getdents64, dfd, dbuf, sizeof(dbuf));
            if (nread <= 0) {
                break;
            }
            long bpos = 0;
            while (bpos < nread) {
                struct linux_dirent64 *d = (struct linux_dirent64 *)(dbuf + bpos);
                bpos += d->d_reclen;
                if (strcmp(d->d_name, ".") == 0 || strcmp(d->d_name, "..") == 0) {
                    continue;
                }
                int32_t parsed_id = -1;
                if (dot_id <= 0 && is_dot_numeric_id(d->d_name, &parsed_id)) {
                    dot_id = parsed_id;
                    continue;
                }
                if (d->d_name[0] == '.') {
                    continue;
                }
                if (!is_image_ext(d->d_name)) {
                    continue;
                }
                struct stat pst;
                if (fstatat(dfd, d->d_name, &pst, AT_SYMLINK_NOFOLLOW) != 0 || !S_ISREG(pst.st_mode)) {
                    continue;
                }
                if (pst.st_size <= 0) {
                    continue;
                }
                total_bytes += (uint64_t)pst.st_size;
                size_t fnlen = strlen(d->d_name);
                if (fnlen > 0 && fnlen <= 65535u) {
                    if (!buf_append_u16(&pages_buf, (uint16_t)fnlen) ||
                        !buf_append(&pages_buf, d->d_name, fnlen) ||
                        !buf_append_u64(&pages_buf, (uint64_t)pst.st_size)) {
                        close(dfd);
                        buf_free(&pages_buf);
                        free(nomedia_buf);
                        buf_free(&out);
                        send_status_only(cfd, OP_SCAN_GALLERY_BATCH, req_id, -ENOMEM);
                        return;
                    }
                    page_count++;
                }
            }
        }
        close(dfd);

        bool ok = buf_append_u8(&out, 1u) &&
                  buf_append_i64(&out, dir_mtime) &&
                  buf_append_i32(&out, dot_id) &&
                  buf_append_u64(&out, total_bytes) &&
                  buf_append_u32(&out, (uint32_t)nomedia_len) &&
                  buf_append(&out, nomedia_buf, nomedia_len) &&
                  buf_append_u32(&out, page_count) &&
                  buf_append(&out, pages_buf.data, pages_buf.len);
        buf_free(&pages_buf);
        if (!ok) {
            free(nomedia_buf);
            buf_free(&out);
            send_status_only(cfd, OP_SCAN_GALLERY_BATCH, req_id, -ENOMEM);
            return;
        }
    }

    free(nomedia_buf);
    send_mrd_response(cfd, OP_SCAN_GALLERY_BATCH, req_id, out.data, (uint32_t)out.len, -1);
    buf_free(&out);
}

static void handle_open_fd_ro(int cfd, uint32_t req_id, const uint8_t *payload, uint32_t plen) {
    size_t pos = 0;
    char path[PATH_MAX];
    if (!read_clean_path_field(payload, plen, &pos, path, sizeof(path))) {
        send_status_only(cfd, OP_OPEN_FD_RO, req_id, -EINVAL);
        return;
    }

    const char *base = find_matching_base_for_read(path);
    if (!base) {
        send_status_only(cfd, OP_OPEN_FD_RO, req_id, -EACCES);
        return;
    }
    int fd = open_under_base_nofollow(base, path, O_RDONLY);
    if (fd < 0) {
        send_status_only(cfd, OP_OPEN_FD_RO, req_id, -errno);
        return;
    }
    struct stat st;
    if (fstat(fd, &st) != 0 || !S_ISREG(st.st_mode)) {
        int err = (errno != 0) ? errno : EINVAL;
        close(fd);
        send_status_only(cfd, OP_OPEN_FD_RO, req_id, -err);
        return;
    }
    uint8_t resp[12];
    write_le32(resp + 0, 0u);
    write_le64(resp + 4, (uint64_t)st.st_size);
    send_mrd_response(cfd, OP_OPEN_FD_RO, req_id, resp, sizeof(resp), fd);
    close(fd);
}

static int unlink_tree_dirfd(int dfd, int depth) {
    if (depth > 32) {
        return -ELOOP;
    }
    uint8_t dbuf[16384];
    for (;;) {
        long nread = syscall(SYS_getdents64, dfd, dbuf, sizeof(dbuf));
        if (nread < 0) {
            return -errno;
        }
        if (nread == 0) {
            break;
        }
        long bpos = 0;
        while (bpos < nread) {
            struct linux_dirent64 *d = (struct linux_dirent64 *)(dbuf + bpos);
            bpos += d->d_reclen;
            if (strcmp(d->d_name, ".") == 0 || strcmp(d->d_name, "..") == 0) {
                continue;
            }
            struct stat st;
            if (fstatat(dfd, d->d_name, &st, AT_SYMLINK_NOFOLLOW) != 0) {
                continue;
            }
            if (S_ISDIR(st.st_mode)) {
                int sub = openat(dfd, d->d_name, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
                if (sub >= 0) {
                    int rc = unlink_tree_dirfd(sub, depth + 1);
                    close(sub);
                    if (rc < 0) {
                        return rc;
                    }
                }
                if (unlinkat(dfd, d->d_name, AT_REMOVEDIR) != 0 && errno != ENOENT) {
                    return -errno;
                }
            } else {
                if (unlinkat(dfd, d->d_name, 0) != 0 && errno != ENOENT) {
                    return -errno;
                }
            }
        }
    }
    return 0;
}

static void handle_delete_tree(int cfd, uint32_t req_id, const uint8_t *payload, uint32_t plen) {
    size_t pos = 0;
    char path[PATH_MAX];
    if (!read_clean_path_field(payload, plen, &pos, path, sizeof(path))) {
        send_status_only(cfd, OP_DELETE_TREE, req_id, -EINVAL);
        return;
    }

    if (!path_is_strict_child_of_allowed_root(path)) {
        send_status_only(cfd, OP_DELETE_TREE, req_id, -EACCES);
        return;
    }

    const char *base = NULL;
    for (int i = 0; i < g_cfg.allowed_root_count; i++) {
        if (path_is_under_prefix(path, g_cfg.allowed_roots[i], true)) {
            base = g_cfg.allowed_roots[i];
            break;
        }
    }
    if (!base) {
        send_status_only(cfd, OP_DELETE_TREE, req_id, -EACCES);
        return;
    }

    char parent_path[PATH_MAX];
    const char *slash = strrchr(path, '/');
    if (!slash || slash == path) {
        send_status_only(cfd, OP_DELETE_TREE, req_id, -EINVAL);
        return;
    }
    size_t parent_len = (size_t)(slash - path);
    memcpy(parent_path, path, parent_len);
    parent_path[parent_len] = '\0';
    const char *leaf = slash + 1;
    if (leaf[0] == '\0' || strcmp(leaf, ".") == 0 || strcmp(leaf, "..") == 0) {
        send_status_only(cfd, OP_DELETE_TREE, req_id, -EINVAL);
        return;
    }

    int pfd = open_under_base_nofollow(base, parent_path, O_RDONLY | O_DIRECTORY);
    if (pfd < 0) {
        send_status_only(cfd, OP_DELETE_TREE, req_id, -errno);
        return;
    }

    struct stat st;
    if (fstatat(pfd, leaf, &st, AT_SYMLINK_NOFOLLOW) != 0) {
        int err = errno;
        close(pfd);
        send_status_only(cfd, OP_DELETE_TREE, req_id, err == ENOENT ? 0 : -err);
        return;
    }

    int rc = 0;
    if (S_ISDIR(st.st_mode)) {
        int tfd = openat(pfd, leaf, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
        if (tfd < 0) {
            rc = -errno;
        } else {
            rc = unlink_tree_dirfd(tfd, 0);
            close(tfd);
            if (rc == 0 && unlinkat(pfd, leaf, AT_REMOVEDIR) != 0 && errno != ENOENT) {
                rc = -errno;
            }
        }
    } else {
        if (unlinkat(pfd, leaf, 0) != 0 && errno != ENOENT) {
            rc = -errno;
        }
    }
    close(pfd);
    send_status_only(cfd, OP_DELETE_TREE, req_id, rc);
}

static int chown_tree_dirfd(int dfd, uid_t uid, gid_t gid, int depth) {
    if (depth > 32) {
        return -ELOOP;
    }
    if (fchown(dfd, uid, gid) != 0) {
        return -errno;
    }
    uint8_t dbuf[16384];
    for (;;) {
        long nread = syscall(SYS_getdents64, dfd, dbuf, sizeof(dbuf));
        if (nread <= 0) {
            break;
        }
        long bpos = 0;
        while (bpos < nread) {
            struct linux_dirent64 *d = (struct linux_dirent64 *)(dbuf + bpos);
            bpos += d->d_reclen;
            if (strcmp(d->d_name, ".") == 0 || strcmp(d->d_name, "..") == 0) {
                continue;
            }
            struct stat st;
            if (fstatat(dfd, d->d_name, &st, AT_SYMLINK_NOFOLLOW) != 0) {
                continue;
            }
            if (S_ISDIR(st.st_mode)) {
                int sub = openat(dfd, d->d_name, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
                if (sub >= 0) {
                    chown_tree_dirfd(sub, uid, gid, depth + 1);
                    close(sub);
                }
            } else {
                (void)fchownat(dfd, d->d_name, uid, gid, AT_SYMLINK_NOFOLLOW);
            }
        }
    }
    return 0;
}

static void run_restorecon(const char *path) {
    if (access("/system/bin/restorecon", X_OK) == 0) {
        const char *const argv[] = {"/system/bin/restorecon", "-D", "-R", path, NULL};
        (void)run_execv_quiet(argv);
    }
}

static void handle_fix_ownership(int cfd, uint32_t req_id, const uint8_t *payload, uint32_t plen) {
    size_t pos = 0;
    char path[PATH_MAX];
    if (!read_clean_path_field(payload, plen, &pos, path, sizeof(path))) {
        send_status_only(cfd, OP_FIX_OWNERSHIP, req_id, -EINVAL);
        return;
    }

    const char *base = NULL;
    uid_t target_uid = g_cfg.expected_uid;
    gid_t target_gid = g_cfg.expected_gid;
    bool apply_app_ctx = false;
    if (path_is_under_app_data(path)) {
        base = g_cfg.app_data_dir;
        apply_app_ctx = true;
    } else if (path_is_strict_child_of_allowed_root(path)) {
        for (int i = 0; i < g_cfg.allowed_root_count; i++) {
            if (path_is_under_prefix(path, g_cfg.allowed_roots[i], true)) {
                base = g_cfg.allowed_roots[i];
                break;
            }
        }
        if (strncmp(path, "/data/media/", 12) == 0) {
            target_uid = (uid_t)1023;
            target_gid = (gid_t)1023;
        }
    }
    if (!base) {
        send_status_only(cfd, OP_FIX_OWNERSHIP, req_id, -EACCES);
        return;
    }

    int fd = open_under_base_nofollow(base, path, O_RDONLY);
    if (fd < 0) {
        send_status_only(cfd, OP_FIX_OWNERSHIP, req_id, -errno);
        return;
    }
    struct stat st;
    if (fstat(fd, &st) != 0) {
        int err = -errno;
        close(fd);
        send_status_only(cfd, OP_FIX_OWNERSHIP, req_id, err);
        return;
    }

    int rc = 0;
    char app_ctx[256];
    bool has_app_ctx = apply_app_ctx && read_app_selinux_context(app_ctx, sizeof(app_ctx));
    if (S_ISDIR(st.st_mode)) {
        rc = chown_tree_dirfd(fd, target_uid, target_gid, 0);
        if (rc == 0 && has_app_ctx) {
            apply_selinux_context_fd(fd, app_ctx);
        }
    } else if (S_ISREG(st.st_mode)) {
        if (fchown(fd, target_uid, target_gid) != 0) {
            rc = -errno;
        } else if (has_app_ctx) {
            apply_selinux_context_fd(fd, app_ctx);
        }
    }
    close(fd);
    if (rc == 0 && !has_app_ctx) {
        run_restorecon(path);
    }
    send_status_only(cfd, OP_FIX_OWNERSHIP, req_id, rc);
}

/* ---------------- Process tuning: ioprio_set & oom_score_adj ---------------- */

static bool verify_tid_belongs_to_app(pid_t tid) {
    if (tid <= 0) {
        return false;
    }
    char spath[64];
    snprintf(spath, sizeof(spath), "/proc/%d/status", (int)tid);
    FILE *fp = fopen(spath, "re");
    if (!fp) {
        return false;
    }
    char line[256];
    bool uid_ok = false;
    bool tgid_ok = false;
    while (fgets(line, sizeof(line), fp)) {
        if (strncmp(line, "Uid:", 4) == 0) {
            unsigned int ruid = 0;
            if (sscanf(line + 4, "%u", &ruid) == 1 && (uid_t)ruid == g_cfg.expected_uid) {
                uid_ok = true;
            }
        } else if (strncmp(line, "Tgid:", 5) == 0) {
            int tgid = 0;
            if (sscanf(line + 5, "%d", &tgid) == 1 && (pid_t)tgid == g_cfg.app_pid) {
                tgid_ok = true;
            }
        }
    }
    fclose(fp);
    return uid_ok && tgid_ok;
}

static void handle_set_ioprio(int cfd, uint32_t req_id, const uint8_t *payload, uint32_t plen) {
    if (plen < 8u) {
        send_status_only(cfd, OP_SET_IOPRIO, req_id, -EINVAL);
        return;
    }
    int32_t tid = read_le32s(payload + 0);
    int32_t ioprio = read_le32s(payload + 4);
    if (!verify_tid_belongs_to_app((pid_t)tid)) {
        send_status_only(cfd, OP_SET_IOPRIO, req_id, -EPERM);
        return;
    }
    if (syscall(SYS_ioprio_set, IOPRIO_WHO_PROCESS, (int)tid, (int)ioprio) != 0) {
        send_status_only(cfd, OP_SET_IOPRIO, req_id, -errno);
        return;
    }
    send_status_only(cfd, OP_SET_IOPRIO, req_id, 0);
}

static void handle_set_oom_adj(int cfd, uint32_t req_id, const uint8_t *payload, uint32_t plen) {
    if (plen < 4u) {
        send_status_only(cfd, OP_SET_OOM_ADJ, req_id, -EINVAL);
        return;
    }
    int32_t score = read_le32s(payload);
    if (score < -100 || score > 0) {
        send_status_only(cfd, OP_SET_OOM_ADJ, req_id, -EINVAL);
        return;
    }
    char path[64];
    snprintf(path, sizeof(path), "/proc/%d/oom_score_adj", (int)g_cfg.app_pid);
    int fd = open(path, O_WRONLY | O_CLOEXEC);
    if (fd < 0) {
        send_status_only(cfd, OP_SET_OOM_ADJ, req_id, -errno);
        return;
    }
    char buf[32];
    int len = snprintf(buf, sizeof(buf), "%d\n", (int)score);
    ssize_t w = write(fd, buf, (size_t)len);
    int err = (w == len) ? 0 : -errno;
    close(fd);
    send_status_only(cfd, OP_SET_OOM_ADJ, req_id, err);
}

/* ---------------- Kernel cache: tmpfs, F2FS compression, mlock ---------------- */

static bool is_path_mounted_tmpfs(const char *target) {
    FILE *fp = fopen("/proc/mounts", "re");
    if (!fp) {
        return false;
    }
    char line[1024];
    bool found = false;
    while (fgets(line, sizeof(line), fp)) {
        char dev[128], mnt[PATH_MAX], fstype[64];
        if (sscanf(line, "%127s %4095s %63s", dev, mnt, fstype) == 3) {
            if (strcmp(mnt, target) == 0 && strcmp(fstype, "tmpfs") == 0) {
                found = true;
                break;
            }
        }
    }
    fclose(fp);
    return found;
}

static void cleanup_tmpfs_internal(void) {
    pthread_mutex_lock(&g_state_mu);
    if (g_cfg.tmpfs_target[0] != '\0' && (g_tmpfs_mounted || is_path_mounted_tmpfs(g_cfg.tmpfs_target))) {
        (void)umount2(g_cfg.tmpfs_target, MNT_DETACH);
        g_tmpfs_mounted = false;
        g_tmpfs_size_mb = 0;
    }
    pthread_mutex_unlock(&g_state_mu);
}

static void handle_mount_tmpfs(int cfd, uint32_t req_id, const uint8_t *payload, uint32_t plen) {
    if (plen < 4u || g_cfg.tmpfs_target[0] == '\0' || g_cfg.app_cache_dir[0] == '\0') {
        send_status_only(cfd, OP_MOUNT_TMPFS, req_id, -EINVAL);
        return;
    }
    uint32_t size_mb = read_le32(payload);
    if (size_mb < 64u) size_mb = 64u;
    if (size_mb > 256u) size_mb = 256u;

    pthread_mutex_lock(&g_state_mu);
    if (g_tmpfs_mounted && g_tmpfs_size_mb == size_mb && is_path_mounted_tmpfs(g_cfg.tmpfs_target)) {
        pthread_mutex_unlock(&g_state_mu);
        send_status_only(cfd, OP_MOUNT_TMPFS, req_id, 0);
        return;
    }
    if (is_path_mounted_tmpfs(g_cfg.tmpfs_target)) {
        (void)umount2(g_cfg.tmpfs_target, MNT_DETACH);
        g_tmpfs_mounted = false;
    }

    int cache_dfd = open(g_cfg.app_cache_dir, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
    if (cache_dfd < 0) {
        int err = -errno;
        pthread_mutex_unlock(&g_state_mu);
        send_status_only(cfd, OP_MOUNT_TMPFS, req_id, err);
        return;
    }
    (void)mkdirat(cache_dfd, "meta_archive_pages", 0700);
    int target_dfd = openat(cache_dfd, "meta_archive_pages", O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
    close(cache_dfd);
    if (target_dfd < 0) {
        int err = -errno;
        pthread_mutex_unlock(&g_state_mu);
        send_status_only(cfd, OP_MOUNT_TMPFS, req_id, err);
        return;
    }
    (void)fchown(target_dfd, g_cfg.expected_uid, g_cfg.expected_gid);
    close(target_dfd);

    char app_ctx[256];
    bool has_ctx = read_app_selinux_context(app_ctx, sizeof(app_ctx));
    char opts[384];
    if (has_ctx && strchr(app_ctx, ',') == NULL) {
        snprintf(opts, sizeof(opts), "size=%um,uid=%u,gid=%u,mode=0700,rootcontext=%s",
                 size_mb, (unsigned int)g_cfg.expected_uid, (unsigned int)g_cfg.expected_gid, app_ctx);
    } else {
        snprintf(opts, sizeof(opts), "size=%um,uid=%u,gid=%u,mode=0700",
                 size_mb, (unsigned int)g_cfg.expected_uid, (unsigned int)g_cfg.expected_gid);
    }
    int rc = 0;
    if (mount("tmpfs", g_cfg.tmpfs_target, "tmpfs",
              MS_NOEXEC | MS_NOSUID | MS_NODEV, opts) != 0) {
        int merr = errno;
        if (merr == EBUSY && is_path_mounted_tmpfs(g_cfg.tmpfs_target)) {
            rc = 0;
        } else if (has_ctx) {
            snprintf(opts, sizeof(opts), "size=%um,uid=%u,gid=%u,mode=0700",
                     size_mb, (unsigned int)g_cfg.expected_uid, (unsigned int)g_cfg.expected_gid);
            if (mount("tmpfs", g_cfg.tmpfs_target, "tmpfs",
                      MS_NOEXEC | MS_NOSUID | MS_NODEV, opts) != 0) {
                int merr2 = errno;
                rc = (merr2 == EBUSY && is_path_mounted_tmpfs(g_cfg.tmpfs_target)) ? 0 : -merr2;
            }
        } else {
            rc = -merr;
        }
    }
    if (rc == 0) {
        int mfd = open(g_cfg.tmpfs_target, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
        if (mfd >= 0) {
            (void)fchown(mfd, g_cfg.expected_uid, g_cfg.expected_gid);
            (void)fchmod(mfd, 0700);
            if (has_ctx) {
                apply_selinux_context_fd(mfd, app_ctx);
            }
            close(mfd);
        }
        if (!has_ctx) {
            run_restorecon(g_cfg.tmpfs_target);
        }
        g_tmpfs_mounted = true;
        g_tmpfs_size_mb = size_mb;
    }
    pthread_mutex_unlock(&g_state_mu);
    send_status_only(cfd, OP_MOUNT_TMPFS, req_id, rc);
}

static void handle_umount_tmpfs(int cfd, uint32_t req_id) {
    pthread_mutex_lock(&g_state_mu);
    int rc = 0;
    if (g_cfg.tmpfs_target[0] != '\0' && is_path_mounted_tmpfs(g_cfg.tmpfs_target)) {
        if (umount2(g_cfg.tmpfs_target, MNT_DETACH) != 0) {
            rc = -errno;
        }
    }
    g_tmpfs_mounted = false;
    g_tmpfs_size_mb = 0;
    pthread_mutex_unlock(&g_state_mu);
    send_status_only(cfd, OP_UMOUNT_TMPFS, req_id, rc);
}

static bool has_allowed_f2fs_metadata_ext(const char *path) {
    const char *dot = strrchr(path, '.');
    if (!dot) {
        return false;
    }
    char ext[12];
    size_t i = 0;
    dot++;
    while (dot[i] != '\0' && i < sizeof(ext) - 1u) {
        ext[i] = (char)tolower((unsigned char)dot[i]);
        i++;
    }
    ext[i] = '\0';
    return strcmp(ext, "db") == 0 || strcmp(ext, "json") == 0 || strcmp(ext, "xml") == 0;
}

static void handle_f2fs_compress(int cfd, uint32_t req_id, const uint8_t *payload, uint32_t plen) {
    size_t pos = 0;
    char path[PATH_MAX];
    if (!read_clean_path_field(payload, plen, &pos, path, sizeof(path))) {
        send_status_only(cfd, OP_F2FS_COMPRESS, req_id, -EINVAL);
        return;
    }

    if (!path_is_under_app_data(path) || !has_allowed_f2fs_metadata_ext(path)) {
        send_status_only(cfd, OP_F2FS_COMPRESS, req_id, -EACCES);
        return;
    }
    int fd = open_under_base_nofollow(g_cfg.app_data_dir, path, O_RDONLY);
    if (fd < 0) {
        send_status_only(cfd, OP_F2FS_COMPRESS, req_id, -errno);
        return;
    }
    struct stat st;
    if (fstat(fd, &st) != 0 || !S_ISREG(st.st_mode)) {
        close(fd);
        send_status_only(cfd, OP_F2FS_COMPRESS, req_id, -EINVAL);
        return;
    }
    struct statfs sfs;
    if (fstatfs(fd, &sfs) != 0 || (uint64_t)sfs.f_type != (uint64_t)F2FS_SUPER_MAGIC) {
        close(fd);
        send_status_only(cfd, OP_F2FS_COMPRESS, req_id, -EOPNOTSUPP);
        return;
    }
    int flags = 0;
    int rc = 0;
    if (ioctl(fd, FS_IOC_GETFLAGS, &flags) != 0) {
        rc = -errno;
    } else if ((flags & FS_COMPR_FL) == 0) {
        flags |= FS_COMPR_FL;
        if (ioctl(fd, FS_IOC_SETFLAGS, &flags) != 0) {
            rc = -errno;
        }
    }
    close(fd);
    send_status_only(cfd, OP_F2FS_COMPRESS, req_id, rc);
}

static void cleanup_mlock_internal(void) {
    pthread_mutex_lock(&g_state_mu);
    for (int i = 0; i < MRD_MAX_MLOCK_SLOTS; i++) {
        if (g_mlock_slots[i].addr != NULL) {
            (void)munlock(g_mlock_slots[i].addr, g_mlock_slots[i].len);
            (void)munmap(g_mlock_slots[i].addr, g_mlock_slots[i].len);
            g_mlock_slots[i].addr = NULL;
            g_mlock_slots[i].len = 0;
            g_mlock_slots[i].path[0] = '\0';
        }
    }
    g_mlock_total_bytes = 0;
    pthread_mutex_unlock(&g_state_mu);
}

static void handle_mlock_file(int cfd, uint32_t req_id, const uint8_t *payload, uint32_t plen) {
    if (read_mem_total_mb() < MRD_MIN_RAM_MB_MLOCK) {
        send_status_only(cfd, OP_MLOCK_FILE, req_id, -EOPNOTSUPP);
        return;
    }
    size_t pos = 0;
    char path[PATH_MAX];
    if (!read_clean_path_field(payload, plen, &pos, path, sizeof(path))) {
        send_status_only(cfd, OP_MLOCK_FILE, req_id, -EINVAL);
        return;
    }

    if (!path_is_under_app_data(path)) {
        send_status_only(cfd, OP_MLOCK_FILE, req_id, -EACCES);
        return;
    }
    int fd = open_under_base_nofollow(g_cfg.app_data_dir, path, O_RDONLY);
    if (fd < 0) {
        send_status_only(cfd, OP_MLOCK_FILE, req_id, -errno);
        return;
    }
    struct stat st;
    if (fstat(fd, &st) != 0 || !S_ISREG(st.st_mode) || st.st_size <= 0) {
        close(fd);
        send_status_only(cfd, OP_MLOCK_FILE, req_id, -EINVAL);
        return;
    }
    size_t flen = (size_t)st.st_size;

    pthread_mutex_lock(&g_state_mu);
    int free_slot = -1;
    for (int i = 0; i < MRD_MAX_MLOCK_SLOTS; i++) {
        if (g_mlock_slots[i].addr != NULL && strcmp(g_mlock_slots[i].path, path) == 0) {
            /* Already locked */
            pthread_mutex_unlock(&g_state_mu);
            close(fd);
            send_status_only(cfd, OP_MLOCK_FILE, req_id, 0);
            return;
        }
        if (g_mlock_slots[i].addr == NULL && free_slot < 0) {
            free_slot = i;
        }
    }
    if (free_slot < 0 || flen > MRD_MAX_MLOCK_BYTES ||
        g_mlock_total_bytes > MRD_MAX_MLOCK_BYTES - flen) {
        pthread_mutex_unlock(&g_state_mu);
        close(fd);
        send_status_only(cfd, OP_MLOCK_FILE, req_id, -ENOMEM);
        return;
    }
    void *addr = mmap(NULL, flen, PROT_READ, MAP_SHARED, fd, 0);
    close(fd);
    if (addr == MAP_FAILED) {
        int err = -errno;
        pthread_mutex_unlock(&g_state_mu);
        send_status_only(cfd, OP_MLOCK_FILE, req_id, err);
        return;
    }
    if (mlock(addr, flen) != 0) {
        int err = -errno;
        (void)munmap(addr, flen);
        pthread_mutex_unlock(&g_state_mu);
        send_status_only(cfd, OP_MLOCK_FILE, req_id, err);
        return;
    }
    g_mlock_slots[free_slot].addr = addr;
    g_mlock_slots[free_slot].len = flen;
    strncpy(g_mlock_slots[free_slot].path, path, PATH_MAX - 1u);
    g_mlock_slots[free_slot].path[PATH_MAX - 1u] = '\0';
    g_mlock_total_bytes += flen;
    pthread_mutex_unlock(&g_state_mu);
    send_status_only(cfd, OP_MLOCK_FILE, req_id, 0);
}

static void handle_munlock_all(int cfd, uint32_t req_id) {
    cleanup_mlock_internal();
    send_status_only(cfd, OP_MUNLOCK_ALL, req_id, 0);
}

/* ---------------- Kernel NFQUEUE DPI Bypass (META_DPI_OUT) ---------------- */

static uint16_t ip_checksum(const void *data, size_t len) {
    const uint8_t *p = (const uint8_t *)data;
    uint32_t sum = 0;
    while (len > 1u) {
        sum += ((uint32_t)p[0] << 8) | (uint32_t)p[1];
        p += 2;
        len -= 2;
    }
    if (len == 1u) {
        sum += ((uint32_t)p[0] << 8);
    }
    while (sum >> 16) {
        sum = (sum & 0xFFFFu) + (sum >> 16);
    }
    return (uint16_t)(~sum);
}

static uint16_t tcp_checksum_v4(const struct iphdr *iph, const uint8_t *tcp_seg, size_t tcp_len) {
    uint32_t sum = 0;
    const uint8_t *s = (const uint8_t *)&iph->saddr;
    const uint8_t *d = (const uint8_t *)&iph->daddr;
    sum += ((uint32_t)s[0] << 8) | s[1];
    sum += ((uint32_t)s[2] << 8) | s[3];
    sum += ((uint32_t)d[0] << 8) | d[1];
    sum += ((uint32_t)d[2] << 8) | d[3];
    sum += (uint32_t)IPPROTO_TCP;
    sum += (uint32_t)tcp_len;

    const uint8_t *p = tcp_seg;
    size_t rem = tcp_len;
    while (rem > 1u) {
        sum += ((uint32_t)p[0] << 8) | (uint32_t)p[1];
        p += 2;
        rem -= 2;
    }
    if (rem == 1u) {
        sum += ((uint32_t)p[0] << 8);
    }
    while (sum >> 16) {
        sum = (sum & 0xFFFFu) + (sum >> 16);
    }
    return (uint16_t)(~sum);
}

static int find_tls_sni_split_pos(const uint8_t *payload, size_t len) {
    /* TLS record: 0x16 (Handshake), 0x03 0x01..0x04, len(2), 0x01 (ClientHello) */
    if (len < 44u || payload[0] != 0x16u || payload[1] != 0x03u || payload[5] != 0x01u) {
        return -1;
    }
    size_t pos = 43u; /* 5 rec + 4 hs + 2 ver + 32 random */
    if (pos >= len) {
        return -1;
    }
    uint8_t sid_len = payload[pos++];
    if (pos + sid_len + 2u > len) {
        return -1;
    }
    pos += sid_len;
    uint16_t cs_len = ((uint16_t)payload[pos] << 8) | payload[pos + 1u];
    pos += 2u;
    if (pos + cs_len + 1u > len) {
        return -1;
    }
    pos += cs_len;
    uint8_t comp_len = payload[pos++];
    if (pos + comp_len + 2u > len) {
        return -1;
    }
    pos += comp_len;
    uint16_t ext_total = ((uint16_t)payload[pos] << 8) | payload[pos + 1u];
    pos += 2u;
    size_t ext_end = pos + ext_total;
    if (ext_end > len) {
        ext_end = len;
    }
    while (pos + 4u <= ext_end) {
        uint16_t etype = ((uint16_t)payload[pos] << 8) | payload[pos + 1u];
        uint16_t elen = ((uint16_t)payload[pos + 2u] << 8) | payload[pos + 3u];
        pos += 4u;
        if (pos + elen > ext_end) {
            break;
        }
        if (etype == 0x0000u && elen >= 5u) {
            size_t host_start = pos + 5u;
            uint16_t hlen = ((uint16_t)payload[pos + 3u] << 8) | payload[pos + 4u];
            if (host_start + hlen <= pos + elen && hlen >= 2u) {
                return (int)(host_start + (hlen / 2u));
            }
        }
        pos += elen;
    }
    return (len > 12u) ? 8 : -1;
}

static bool send_raw_v4_segment(int raw_fd, const uint8_t *orig_pkt, size_t ip_hlen,
                                size_t tcp_hlen, uint32_t seq_host, const uint8_t *seg_data,
                                size_t seg_len, uint8_t override_ttl, bool corrupt_csum) {
    size_t total = ip_hlen + tcp_hlen + seg_len;
    if (total > 1500u) {
        return false;
    }
    uint8_t pkt[1600];
    memcpy(pkt, orig_pkt, ip_hlen + tcp_hlen);
    if (seg_len > 0) {
        memcpy(pkt + ip_hlen + tcp_hlen, seg_data, seg_len);
    }

    struct iphdr *iph = (struct iphdr *)pkt;
    iph->tot_len = htons((uint16_t)total);
    if (override_ttl > 0) {
        iph->ttl = override_ttl;
    }
    iph->check = 0;
    iph->check = htons(ip_checksum(pkt, ip_hlen));

    struct tcphdr *tcph = (struct tcphdr *)(pkt + ip_hlen);
    tcph->seq = htonl(seq_host);
    tcph->check = 0;
    uint16_t csum = tcp_checksum_v4(iph, pkt + ip_hlen, tcp_hlen + seg_len);
    if (corrupt_csum) {
        csum ^= 0xFFFFu;
    }
    tcph->check = htons(csum);

    struct sockaddr_in dst;
    memset(&dst, 0, sizeof(dst));
    dst.sin_family = AF_INET;
    dst.sin_addr.s_addr = iph->daddr;

    ssize_t s = sendto(raw_fd, pkt, total, 0, (struct sockaddr *)&dst, sizeof(dst));
    return s == (ssize_t)total;
}

static bool desync_ipv4_tcp_packet(int raw_fd, const uint8_t *pkt, size_t pkt_len,
                                   uint8_t mode, uint8_t fake_ttl) {
    if (raw_fd < 0 || pkt_len < sizeof(struct iphdr) + sizeof(struct tcphdr)) {
        return false;
    }
    const struct iphdr *iph = (const struct iphdr *)pkt;
    if (iph->version != 4u || iph->protocol != IPPROTO_TCP) {
        return false;
    }
    size_t ip_hlen = (size_t)iph->ihl * 4u;
    if (ip_hlen < 20u || pkt_len < ip_hlen + 20u) {
        return false;
    }
    const struct tcphdr *tcph = (const struct tcphdr *)(pkt + ip_hlen);
    size_t tcp_hlen = (size_t)tcph->doff * 4u;
    if (tcp_hlen < 20u || pkt_len <= ip_hlen + tcp_hlen) {
        return false;
    }
    const uint8_t *payload = pkt + ip_hlen + tcp_hlen;
    size_t payload_len = pkt_len - ip_hlen - tcp_hlen;
    int split_pos = find_tls_sni_split_pos(payload, payload_len);
    if (split_pos <= 0 || (size_t)split_pos >= payload_len) {
        return false;
    }

    uint32_t base_seq = ntohl(tcph->seq);
    size_t p1 = (size_t)split_pos;
    size_t p2 = payload_len - p1;

    if (mode == NFQ_MODE_FAKE_BADSUM || mode == NFQ_MODE_FAKE_TTL) {
        uint8_t fake_buf[64];
        size_t flen = p1 < sizeof(fake_buf) ? p1 : sizeof(fake_buf);
        memset(fake_buf, 0x00, flen);
        uint8_t ttl = (mode == NFQ_MODE_FAKE_TTL) ? fake_ttl : 0u;
        bool bad_csum = (mode == NFQ_MODE_FAKE_BADSUM);
        (void)send_raw_v4_segment(raw_fd, pkt, ip_hlen, tcp_hlen, base_seq,
                                  fake_buf, flen, ttl, bad_csum);
    }

    if (mode == NFQ_MODE_DISORDER) {
        bool ok2 = send_raw_v4_segment(raw_fd, pkt, ip_hlen, tcp_hlen,
                                       base_seq + (uint32_t)p1, payload + p1, p2, 0u, false);
        bool ok1 = send_raw_v4_segment(raw_fd, pkt, ip_hlen, tcp_hlen,
                                       base_seq, payload, p1, 0u, false);
        return ok1 && ok2;
    }

    bool ok1 = send_raw_v4_segment(raw_fd, pkt, ip_hlen, tcp_hlen,
                                   base_seq, payload, p1, 0u, false);
    bool ok2 = send_raw_v4_segment(raw_fd, pkt, ip_hlen, tcp_hlen,
                                   base_seq + (uint32_t)p1, payload + p1, p2, 0u, false);
    return ok1 && ok2;
}

static bool send_nfq_config(int nl_fd, uint16_t qnum, uint8_t cmd, uint16_t pf) {
    uint8_t buf[256];
    memset(buf, 0, sizeof(buf));
    struct nlmsghdr *nlh = (struct nlmsghdr *)buf;
    nlh->nlmsg_type = (uint16_t)((NFNL_SUBSYS_QUEUE << 8) | NFQNL_MSG_CONFIG);
    nlh->nlmsg_flags = NLM_F_REQUEST;
    nlh->nlmsg_seq = 1u;

    struct nfgenmsg *nfg = (struct nfgenmsg *)(buf + NLMSG_HDRLEN);
    nfg->nfgen_family = AF_UNSPEC;
    nfg->version = NFNETLINK_V0;
    nfg->res_id = htons(qnum);

    size_t off = NLMSG_HDRLEN + NLMSG_ALIGN(sizeof(struct nfgenmsg));
    struct nlattr *attr = (struct nlattr *)(buf + off);
    attr->nla_type = NFQA_CFG_CMD;
    attr->nla_len = (uint16_t)(NLA_HDRLEN + sizeof(struct nfqnl_msg_config_cmd));
    struct nfqnl_msg_config_cmd *c = (struct nfqnl_msg_config_cmd *)(buf + off + NLA_HDRLEN);
    c->command = cmd;
    c->pf = htons(pf);
    off += NLA_ALIGN(attr->nla_len);

    nlh->nlmsg_len = (uint32_t)off;
    struct sockaddr_nl dst;
    memset(&dst, 0, sizeof(dst));
    dst.nl_family = AF_NETLINK;
    return sendto(nl_fd, buf, off, 0, (struct sockaddr *)&dst, sizeof(dst)) == (ssize_t)off;
}

static bool send_nfq_params(int nl_fd, uint16_t qnum) {
    uint8_t buf[256];
    memset(buf, 0, sizeof(buf));
    struct nlmsghdr *nlh = (struct nlmsghdr *)buf;
    nlh->nlmsg_type = (uint16_t)((NFNL_SUBSYS_QUEUE << 8) | NFQNL_MSG_CONFIG);
    nlh->nlmsg_flags = NLM_F_REQUEST;
    nlh->nlmsg_seq = 2u;

    struct nfgenmsg *nfg = (struct nfgenmsg *)(buf + NLMSG_HDRLEN);
    nfg->nfgen_family = AF_UNSPEC;
    nfg->version = NFNETLINK_V0;
    nfg->res_id = htons(qnum);

    size_t off = NLMSG_HDRLEN + NLMSG_ALIGN(sizeof(struct nfgenmsg));
    struct nlattr *attr = (struct nlattr *)(buf + off);
    attr->nla_type = NFQA_CFG_PARAMS;
    attr->nla_len = (uint16_t)(NLA_HDRLEN + sizeof(struct nfqnl_msg_config_params));
    struct nfqnl_msg_config_params *p = (struct nfqnl_msg_config_params *)(buf + off + NLA_HDRLEN);
    p->copy_range = htonl(4096u);
    p->copy_mode = NFQNL_COPY_PACKET;
    off += NLA_ALIGN(attr->nla_len);

    /* Enable fail-open so kernel never stalls packets on queue pressure */
    struct nlattr *fattr = (struct nlattr *)(buf + off);
    fattr->nla_type = NFQA_CFG_FLAGS;
    fattr->nla_len = (uint16_t)(NLA_HDRLEN + sizeof(uint32_t));
    uint32_t flags_be = htonl(NFQA_CFG_F_FAIL_OPEN);
    memcpy(buf + off + NLA_HDRLEN, &flags_be, sizeof(uint32_t));
    off += NLA_ALIGN(fattr->nla_len);

    struct nlattr *mattr = (struct nlattr *)(buf + off);
    mattr->nla_type = NFQA_CFG_MASK;
    mattr->nla_len = (uint16_t)(NLA_HDRLEN + sizeof(uint32_t));
    memcpy(buf + off + NLA_HDRLEN, &flags_be, sizeof(uint32_t));
    off += NLA_ALIGN(mattr->nla_len);

    nlh->nlmsg_len = (uint32_t)off;
    struct sockaddr_nl dst;
    memset(&dst, 0, sizeof(dst));
    dst.nl_family = AF_NETLINK;
    return sendto(nl_fd, buf, off, 0, (struct sockaddr *)&dst, sizeof(dst)) == (ssize_t)off;
}

static void send_nfq_verdict(int nl_fd, uint16_t qnum, uint32_t pkt_id_be, uint32_t verdict) {
    uint8_t buf[128];
    memset(buf, 0, sizeof(buf));
    struct nlmsghdr *nlh = (struct nlmsghdr *)buf;
    nlh->nlmsg_type = (uint16_t)((NFNL_SUBSYS_QUEUE << 8) | NFQNL_MSG_VERDICT);
    nlh->nlmsg_flags = NLM_F_REQUEST;
    nlh->nlmsg_seq = 0u;

    struct nfgenmsg *nfg = (struct nfgenmsg *)(buf + NLMSG_HDRLEN);
    nfg->nfgen_family = AF_UNSPEC;
    nfg->version = NFNETLINK_V0;
    nfg->res_id = htons(qnum);

    size_t off = NLMSG_HDRLEN + NLMSG_ALIGN(sizeof(struct nfgenmsg));
    struct nlattr *attr = (struct nlattr *)(buf + off);
    attr->nla_type = NFQA_VERDICT_HDR;
    attr->nla_len = (uint16_t)(NLA_HDRLEN + sizeof(struct nfqnl_msg_verdict_hdr));
    struct nfqnl_msg_verdict_hdr *vh = (struct nfqnl_msg_verdict_hdr *)(buf + off + NLA_HDRLEN);
    vh->verdict = htonl(verdict);
    vh->id = pkt_id_be;
    off += NLA_ALIGN(attr->nla_len);

    nlh->nlmsg_len = (uint32_t)off;
    struct sockaddr_nl dst;
    memset(&dst, 0, sizeof(dst));
    dst.nl_family = AF_NETLINK;
    (void)sendto(nl_fd, buf, off, 0, (struct sockaddr *)&dst, sizeof(dst));
}

static void teardown_iptables_chain(const char *bin) {
    if (access(bin, X_OK) != 0) {
        return;
    }
    const char *const del_jump[] = {bin, "-w", "2", "-t", "mangle", "-D", "OUTPUT", "-j", MRD_NFQUEUE_CHAIN, NULL};
    const char *const flush_ch[] = {bin, "-w", "2", "-t", "mangle", "-F", MRD_NFQUEUE_CHAIN, NULL};
    const char *const del_ch[] = {bin, "-w", "2", "-t", "mangle", "-X", MRD_NFQUEUE_CHAIN, NULL};
    (void)run_execv_quiet(del_jump);
    (void)run_execv_quiet(flush_ch);
    (void)run_execv_quiet(del_ch);
}

static int install_iptables_chain(const char *bin, bool include_quic) {
    if (access(bin, X_OK) != 0) {
        return -ENOENT;
    }
    teardown_iptables_chain(bin);

    char uid_str[32];
    char qnum_str[16];
    snprintf(uid_str, sizeof(uid_str), "%u", (unsigned int)g_cfg.expected_uid);
    snprintf(qnum_str, sizeof(qnum_str), "%u", MRD_NFQUEUE_NUM);

    const char *const new_ch[] = {bin, "-w", "2", "-t", "mangle", "-N", MRD_NFQUEUE_CHAIN, NULL};
    if (run_execv_quiet(new_ch) != 0) {
        return -EIO;
    }

    const char *const add_tcp[] = {
        bin, "-w", "2", "-t", "mangle", "-A", MRD_NFQUEUE_CHAIN,
        "-m", "owner", "--uid-owner", uid_str,
        "-p", "tcp", "--dport", "443",
        "-m", "connbytes", "--connbytes", "1:4",
        "--connbytes-dir", "original", "--connbytes-mode", "packets",
        "-m", "mark", "!", "--mark", MRD_NFQUEUE_MARK_STR,
        "-j", "NFQUEUE", "--queue-num", qnum_str, "--queue-bypass",
        NULL
    };
    if (run_execv_quiet(add_tcp) != 0) {
        teardown_iptables_chain(bin);
        return -EOPNOTSUPP;
    }

    if (include_quic) {
        const char *const add_udp[] = {
            bin, "-w", "2", "-t", "mangle", "-A", MRD_NFQUEUE_CHAIN,
            "-m", "owner", "--uid-owner", uid_str,
            "-p", "udp", "--dport", "443",
            "-m", "connbytes", "--connbytes", "1:4",
            "--connbytes-dir", "original", "--connbytes-mode", "packets",
            "-m", "mark", "!", "--mark", MRD_NFQUEUE_MARK_STR,
            "-j", "NFQUEUE", "--queue-num", qnum_str, "--queue-bypass",
            NULL
        };
        (void)run_execv_quiet(add_udp);
    }

    const char *const add_jump[] = {
        bin, "-w", "2", "-t", "mangle", "-I", "OUTPUT", "1", "-j", MRD_NFQUEUE_CHAIN, NULL
    };
    if (run_execv_quiet(add_jump) != 0) {
        teardown_iptables_chain(bin);
        return -EIO;
    }
    return 0;
}

static void *nfqueue_worker_thread(void *arg) {
    (void)arg;
    int raw_v4 = socket(AF_INET, SOCK_RAW | SOCK_CLOEXEC, IPPROTO_RAW);
    if (raw_v4 >= 0) {
        int one = 1;
        uint32_t mark = MRD_NFQUEUE_MARK;
        (void)setsockopt(raw_v4, IPPROTO_IP, IP_HDRINCL, &one, sizeof(one));
        (void)setsockopt(raw_v4, SOL_SOCKET, SO_MARK, &mark, sizeof(mark));
    }

    uint8_t *rbuf = (uint8_t *)malloc(65536u);
    if (!rbuf) {
        if (raw_v4 >= 0) close(raw_v4);
        return NULL;
    }

    while (atomic_load(&g_nfq_running) && !atomic_load(&g_stop)) {
        int fd = g_nfq_nl_fd;
        if (fd < 0) {
            break;
        }
        ssize_t n = recv(fd, rbuf, 65536u, 0);
        if (n < 0) {
            if (errno == EINTR || errno == EAGAIN || errno == EWOULDBLOCK) {
                continue;
            }
            break;
        }
        if (n == 0) {
            break;
        }
        struct nlmsghdr *nlh = (struct nlmsghdr *)rbuf;
        while (NLMSG_OK(nlh, (unsigned int)n)) {
            if (nlh->nlmsg_type == (uint16_t)((NFNL_SUBSYS_QUEUE << 8) | NFQNL_MSG_PACKET)) {
                size_t hdr_size = NLMSG_HDRLEN + NLMSG_ALIGN(sizeof(struct nfgenmsg));
                if (nlh->nlmsg_len > hdr_size) {
                    const uint8_t *attr_p = ((const uint8_t *)nlh) + hdr_size;
                    size_t rem = nlh->nlmsg_len - hdr_size;
                    uint32_t pkt_id_be = 0;
                    bool has_id = false;
                    const uint8_t *pkt_data = NULL;
                    size_t pkt_len = 0;

                    while (rem >= NLA_HDRLEN) {
                        const struct nlattr *na = (const struct nlattr *)attr_p;
                        if (na->nla_len < NLA_HDRLEN || na->nla_len > rem) {
                            break;
                        }
                        uint16_t atype = na->nla_type & NLA_TYPE_MASK;
                        const uint8_t *adata = attr_p + NLA_HDRLEN;
                        size_t alen = na->nla_len - NLA_HDRLEN;
                        if (atype == NFQA_PACKET_HDR && alen >= sizeof(struct nfqnl_msg_packet_hdr)) {
                            const struct nfqnl_msg_packet_hdr *ph = (const struct nfqnl_msg_packet_hdr *)adata;
                            pkt_id_be = ph->packet_id;
                            has_id = true;
                        } else if (atype == NFQA_PAYLOAD) {
                            pkt_data = adata;
                            pkt_len = alen;
                        }
                        size_t step = NLA_ALIGN(na->nla_len);
                        if (step > rem) {
                            break;
                        }
                        attr_p += step;
                        rem -= step;
                    }

                    if (has_id) {
                        atomic_fetch_add(&g_nfq_packets_seen, 1u);
                        uint32_t verdict = NF_ACCEPT;
                        if (pkt_data != NULL && pkt_len >= 40u) {
                            if (desync_ipv4_tcp_packet(raw_v4, pkt_data, pkt_len, g_nfq_mode, g_nfq_ttl)) {
                                atomic_fetch_add(&g_nfq_packets_desynced, 1u);
                                verdict = NF_DROP;
                            }
                        }
                        send_nfq_verdict(fd, MRD_NFQUEUE_NUM, pkt_id_be, verdict);
                    }
                }
            }
            nlh = NLMSG_NEXT(nlh, n);
        }
    }

    free(rbuf);
    if (raw_v4 >= 0) {
        close(raw_v4);
    }
    return NULL;
}

static void stop_nfqueue_internal(void) {
    pthread_mutex_lock(&g_nfq_mu);
    atomic_store(&g_nfq_running, 0);
    teardown_iptables_chain("/system/bin/iptables");
    teardown_iptables_chain("/system/bin/ip6tables");
    if (g_nfq_nl_fd >= 0) {
        shutdown(g_nfq_nl_fd, SHUT_RDWR);
    }
    if (g_nfq_thread_started) {
        pthread_join(g_nfq_thread, NULL);
        g_nfq_thread_started = false;
    }
    if (g_nfq_nl_fd >= 0) {
        close(g_nfq_nl_fd);
        g_nfq_nl_fd = -1;
    }
    g_nfq_mode = 0;
    pthread_mutex_unlock(&g_nfq_mu);
}

static void handle_nfqueue_start(int cfd, uint32_t req_id, const uint8_t *payload, uint32_t plen) {
    if (plen < 4u) {
        send_status_only(cfd, OP_NFQUEUE_START, req_id, -EINVAL);
        return;
    }
    uint8_t mode = payload[0];
    uint8_t ttl = payload[1];
    uint8_t include_quic = payload[2];
    uint8_t enable_ipv6 = payload[3];
    if (mode < NFQ_MODE_SPLIT_SNI || mode > NFQ_MODE_QUIC_SPLIT) {
        mode = NFQ_MODE_SPLIT_SNI;
    }
    if (ttl < 3u) ttl = 3u;
    if (ttl > 8u) ttl = 8u;

    stop_nfqueue_internal();

    pthread_mutex_lock(&g_nfq_mu);
    int nl_fd = socket(AF_NETLINK, SOCK_RAW | SOCK_CLOEXEC, NETLINK_NETFILTER);
    if (nl_fd < 0) {
        int err = -errno;
        pthread_mutex_unlock(&g_nfq_mu);
        send_status_only(cfd, OP_NFQUEUE_START, req_id, err);
        return;
    }
    struct sockaddr_nl local;
    memset(&local, 0, sizeof(local));
    local.nl_family = AF_NETLINK;
    if (bind(nl_fd, (struct sockaddr *)&local, sizeof(local)) != 0) {
        int err = -errno;
        close(nl_fd);
        pthread_mutex_unlock(&g_nfq_mu);
        send_status_only(cfd, OP_NFQUEUE_START, req_id, err);
        return;
    }
    struct timeval tv;
    tv.tv_sec = 0;
    tv.tv_usec = 300000;
    (void)setsockopt(nl_fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    int no_enobufs = 1;
    (void)setsockopt(nl_fd, SOL_NETLINK, NETLINK_NO_ENOBUFS, &no_enobufs, sizeof(no_enobufs));

    (void)send_nfq_config(nl_fd, MRD_NFQUEUE_NUM, NFQNL_CFG_CMD_PF_UNBIND, AF_INET);
    (void)send_nfq_config(nl_fd, MRD_NFQUEUE_NUM, NFQNL_CFG_CMD_PF_BIND, AF_INET);
    if (enable_ipv6) {
        (void)send_nfq_config(nl_fd, MRD_NFQUEUE_NUM, NFQNL_CFG_CMD_PF_UNBIND, AF_INET6);
        (void)send_nfq_config(nl_fd, MRD_NFQUEUE_NUM, NFQNL_CFG_CMD_PF_BIND, AF_INET6);
    }
    if (!send_nfq_config(nl_fd, MRD_NFQUEUE_NUM, NFQNL_CFG_CMD_BIND, AF_INET) ||
        !send_nfq_params(nl_fd, MRD_NFQUEUE_NUM)) {
        close(nl_fd);
        pthread_mutex_unlock(&g_nfq_mu);
        send_status_only(cfd, OP_NFQUEUE_START, req_id, -EOPNOTSUPP);
        return;
    }

    int irc = install_iptables_chain("/system/bin/iptables", include_quic != 0);
    if (irc != 0) {
        close(nl_fd);
        pthread_mutex_unlock(&g_nfq_mu);
        send_status_only(cfd, OP_NFQUEUE_START, req_id, irc);
        return;
    }
    if (enable_ipv6) {
        (void)install_iptables_chain("/system/bin/ip6tables", include_quic != 0);
    }

    g_nfq_nl_fd = nl_fd;
    g_nfq_mode = mode;
    g_nfq_ttl = ttl;
    g_nfq_include_quic = include_quic;
    g_nfq_ipv6 = enable_ipv6;
    atomic_store(&g_nfq_packets_seen, 0u);
    atomic_store(&g_nfq_packets_desynced, 0u);
    atomic_store(&g_nfq_running, 1);

    if (pthread_create(&g_nfq_thread, NULL, nfqueue_worker_thread, NULL) != 0) {
        atomic_store(&g_nfq_running, 0);
        teardown_iptables_chain("/system/bin/iptables");
        teardown_iptables_chain("/system/bin/ip6tables");
        close(nl_fd);
        g_nfq_nl_fd = -1;
        pthread_mutex_unlock(&g_nfq_mu);
        send_status_only(cfd, OP_NFQUEUE_START, req_id, -EAGAIN);
        return;
    }
    g_nfq_thread_started = true;
    pthread_mutex_unlock(&g_nfq_mu);
    send_status_only(cfd, OP_NFQUEUE_START, req_id, 0);
}

static void handle_nfqueue_stop(int cfd, uint32_t req_id) {
    stop_nfqueue_internal();
    send_status_only(cfd, OP_NFQUEUE_STOP, req_id, 0);
}

static void handle_nfqueue_status(int cfd, uint32_t req_id) {
    byte_buf_t out = {0};
    bool ok = buf_append_i32(&out, 0) &&
              buf_append_u8(&out, atomic_load(&g_nfq_running) ? 1u : 0u) &&
              buf_append_u8(&out, g_nfq_mode) &&
              buf_append_u8(&out, g_nfq_ttl) &&
              buf_append_u8(&out, g_nfq_include_quic) &&
              buf_append_u64(&out, (uint64_t)atomic_load(&g_nfq_packets_seen)) &&
              buf_append_u64(&out, (uint64_t)atomic_load(&g_nfq_packets_desynced));
    if (!ok) {
        buf_free(&out);
        send_status_only(cfd, OP_NFQUEUE_STATUS, req_id, -ENOMEM);
        return;
    }
    send_mrd_response(cfd, OP_NFQUEUE_STATUS, req_id, out.data, (uint32_t)out.len, -1);
    buf_free(&out);
}

/* ---------------- Legacy NClientV3 read-only staging copy ---------------- */

static int copy_single_file_readonly_at(const char *legacy_root, const char *src_path,
                                        int stage_dfd, const char *dst_name, const char *app_ctx) {
    int sfd = open_under_base_nofollow(legacy_root, src_path, O_RDONLY);
    if (sfd < 0) {
        return -errno;
    }
    struct stat st;
    if (fstat(sfd, &st) != 0 || !S_ISREG(st.st_mode)) {
        close(sfd);
        return -EINVAL;
    }
    if ((uint64_t)st.st_size > MRD_MAX_LEGACY_FILE_BYTES) {
        close(sfd);
        return -EFBIG;
    }
    (void)unlinkat(stage_dfd, dst_name, 0);
    int dfd = openat(stage_dfd, dst_name, O_WRONLY | O_CREAT | O_EXCL | O_NOFOLLOW | O_CLOEXEC, 0600);
    if (dfd < 0) {
        int err = -errno;
        close(sfd);
        return err;
    }
    (void)fchown(dfd, g_cfg.expected_uid, g_cfg.expected_gid);
    (void)fchmod(dfd, 0600);
    apply_selinux_context_fd(dfd, app_ctx);

    uint8_t buf[32768];
    int rc = 0;
    for (;;) {
        ssize_t r = read(sfd, buf, sizeof(buf));
        if (r < 0) {
            if (errno == EINTR) continue;
            rc = -errno;
            break;
        }
        if (r == 0) break;
        ssize_t off = 0;
        while (off < r) {
            ssize_t w = write(dfd, buf + off, (size_t)(r - off));
            if (w < 0) {
                if (errno == EINTR) continue;
                rc = -errno;
                break;
            }
            off += w;
        }
        if (rc < 0) break;
    }
    close(dfd);
    close(sfd);
    if (rc != 0) {
        (void)unlinkat(stage_dfd, dst_name, 0);
    }
    return rc;
}

static void handle_copy_legacy_data(int cfd, uint32_t req_id) {
    if (g_cfg.app_cache_dir[0] == '\0') {
        send_status_only(cfd, OP_COPY_LEGACY_DATA, req_id, -EINVAL);
        return;
    }
    const char *legacy_root = "/data/data/com.IlFforever.nclientv3";
    int lfd = open(legacy_root, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
    if (lfd < 0) {
        send_status_only(cfd, OP_COPY_LEGACY_DATA, req_id, -ENOENT);
        return;
    }
    close(lfd);

    int cache_dfd = open(g_cfg.app_cache_dir, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
    if (cache_dfd < 0) {
        send_status_only(cfd, OP_COPY_LEGACY_DATA, req_id, -errno);
        return;
    }
    (void)mkdirat(cache_dfd, "meta_legacy_import_stage", 0700);
    int stage_dfd = openat(cache_dfd, "meta_legacy_import_stage", O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
    close(cache_dfd);
    if (stage_dfd < 0) {
        send_status_only(cfd, OP_COPY_LEGACY_DATA, req_id, -errno);
        return;
    }
    char app_ctx[256];
    bool has_ctx = read_app_selinux_context(app_ctx, sizeof(app_ctx));
    (void)fchown(stage_dfd, g_cfg.expected_uid, g_cfg.expected_gid);
    (void)fchmod(stage_dfd, 0700);
    if (has_ctx) {
        apply_selinux_context_fd(stage_dfd, app_ctx);
    }

    char stage_dir[PATH_MAX];
    snprintf(stage_dir, sizeof(stage_dir), "%s/meta_legacy_import_stage", g_cfg.app_cache_dir);

    static const char *const src_rel[] = {
        "databases/Entries.db",
        "shared_prefs/Settings.xml",
        "shared_prefs/History.xml",
        "shared_prefs/ScrapedTags.xml"
    };
    static const char *const dst_names[] = {
        "Entries.db",
        "Settings.xml",
        "History.xml",
        "ScrapedTags.xml"
    };

    static const char *const db_sidecars_src[] = {
        "databases/Entries.db-journal",
        "databases/Entries.db-wal",
        "databases/Entries.db-shm"
    };
    static const char *const db_sidecars_dst[] = {
        "Entries.db-journal",
        "Entries.db-wal",
        "Entries.db-shm"
    };
    for (size_t i = 0; i < 3u; i++) {
        (void)unlinkat(stage_dfd, db_sidecars_dst[i], 0);
    }

    uint32_t copied_mask = 0;
    for (size_t i = 0; i < 4u; i++) {
        char src_p[PATH_MAX];
        snprintf(src_p, sizeof(src_p), "%s/%s", legacy_root, src_rel[i]);
        if (copy_single_file_readonly_at(legacy_root, src_p, stage_dfd, dst_names[i], has_ctx ? app_ctx : NULL) == 0) {
            copied_mask |= (1u << i);
        }
    }
    if ((copied_mask & 1u) != 0u) {
        for (size_t i = 0; i < 3u; i++) {
            char src_p[PATH_MAX];
            snprintf(src_p, sizeof(src_p), "%s/%s", legacy_root, db_sidecars_src[i]);
            (void)copy_single_file_readonly_at(legacy_root, src_p, stage_dfd, db_sidecars_dst[i], has_ctx ? app_ctx : NULL);
        }
    }
    close(stage_dfd);
    if (!has_ctx) {
        run_restorecon(stage_dir);
    }

    byte_buf_t out = {0};
    uint16_t slen = (uint16_t)strlen(stage_dir);
    bool ok = buf_append_i32(&out, copied_mask == 0 ? -ENOENT : 0) &&
              buf_append_u32(&out, copied_mask) &&
              buf_append_u16(&out, slen) &&
              buf_append(&out, stage_dir, slen);
    if (!ok) {
        buf_free(&out);
        send_status_only(cfd, OP_COPY_LEGACY_DATA, req_id, -ENOMEM);
        return;
    }
    send_mrd_response(cfd, OP_COPY_LEGACY_DATA, req_id, out.data, (uint32_t)out.len, -1);
    buf_free(&out);
}

/* ---------------- Dispatch & Client Connection Loop ---------------- */

static void handle_ping(int cfd, uint32_t req_id) {
    uint32_t mem_mb = 0;
    uint8_t f2fs = 0, nfq = 0, bbr = 0, tfo = 0;
    uint64_t caps = probe_capabilities(&mem_mb, &f2fs, &nfq, &bbr, &tfo);

    byte_buf_t out = {0};
    bool ok = buf_append_i32(&out, 0) &&
              buf_append_u32(&out, MRD_VERSION) &&
              buf_append_u32(&out, (uint32_t)getpid()) &&
              buf_append_u64(&out, caps) &&
              buf_append_u32(&out, mem_mb) &&
              buf_append_u8(&out, f2fs) &&
              buf_append_u8(&out, nfq) &&
              buf_append_u8(&out, bbr) &&
              buf_append_u8(&out, tfo);
    if (!ok) {
        buf_free(&out);
        send_status_only(cfd, OP_PING, req_id, -ENOMEM);
        return;
    }
    send_mrd_response(cfd, OP_PING, req_id, out.data, (uint32_t)out.len, -1);
    buf_free(&out);
}

static void serve_client(int cfd) {
    struct ucred cred;
    socklen_t clen = sizeof(cred);
    if (getsockopt(cfd, SOL_SOCKET, SO_PEERCRED, &cred, &clen) != 0) {
        return;
    }
    if (cred.uid != g_cfg.expected_uid || cred.gid != g_cfg.expected_gid || cred.pid != g_cfg.app_pid) {
        return;
    }

    struct timeval tv;
    tv.tv_sec = 30;
    tv.tv_usec = 0;
    (void)setsockopt(cfd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    (void)setsockopt(cfd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));

    while (!atomic_load(&g_stop)) {
        struct pollfd pfd;
        pfd.fd = cfd;
        pfd.events = POLLIN;
        pfd.revents = 0;
        int pr = poll(&pfd, 1, 500);
        if (pr == 0) {
            continue;
        }
        if (pr < 0) {
            if (errno == EINTR) {
                continue;
            }
            break;
        }
        if ((pfd.revents & (POLLERR | POLLNVAL)) != 0) {
            break;
        }
        uint8_t hdr[MRD_HEADER_SIZE];
        if (!read_exact(cfd, hdr, sizeof(hdr))) {
            break;
        }
        uint32_t magic = read_le32(hdr + 0);
        uint16_t version = read_le16(hdr + 4);
        uint16_t opcode = read_le16(hdr + 6);
        uint32_t req_id = read_le32(hdr + 8);
        uint32_t plen = read_le32(hdr + 12);

        if (magic != MRD_MAGIC || version != MRD_VERSION || plen > MRD_MAX_PAYLOAD) {
            send_status_only(cfd, opcode, req_id, -EPROTO);
            break;
        }

        uint8_t *payload = NULL;
        if (plen > 0) {
            payload = (uint8_t *)malloc(plen);
            if (!payload) {
                send_status_only(cfd, opcode, req_id, -ENOMEM);
                break;
            }
            if (!read_exact(cfd, payload, plen)) {
                free(payload);
                break;
            }
        }

        switch (opcode) {
            case OP_PING:
                handle_ping(cfd, req_id);
                break;
            case OP_SHUTDOWN:
                send_status_only(cfd, OP_SHUTDOWN, req_id, 0);
                atomic_store(&g_stop, 1);
                break;
            case OP_LIST_ROOT_DIRS:
                handle_list_root_dirs(cfd, req_id, payload, plen);
                break;
            case OP_SCAN_GALLERY_BATCH:
                handle_scan_gallery_batch(cfd, req_id, payload, plen);
                break;
            case OP_OPEN_FD_RO:
                handle_open_fd_ro(cfd, req_id, payload, plen);
                break;
            case OP_DELETE_TREE:
                handle_delete_tree(cfd, req_id, payload, plen);
                break;
            case OP_FIX_OWNERSHIP:
                handle_fix_ownership(cfd, req_id, payload, plen);
                break;
            case OP_SET_IOPRIO:
                handle_set_ioprio(cfd, req_id, payload, plen);
                break;
            case OP_SET_OOM_ADJ:
                handle_set_oom_adj(cfd, req_id, payload, plen);
                break;
            case OP_MOUNT_TMPFS:
                handle_mount_tmpfs(cfd, req_id, payload, plen);
                break;
            case OP_UMOUNT_TMPFS:
                handle_umount_tmpfs(cfd, req_id);
                break;
            case OP_F2FS_COMPRESS:
                handle_f2fs_compress(cfd, req_id, payload, plen);
                break;
            case OP_MLOCK_FILE:
                handle_mlock_file(cfd, req_id, payload, plen);
                break;
            case OP_MUNLOCK_ALL:
                handle_munlock_all(cfd, req_id);
                break;
            case OP_NFQUEUE_START:
                handle_nfqueue_start(cfd, req_id, payload, plen);
                break;
            case OP_NFQUEUE_STOP:
                handle_nfqueue_stop(cfd, req_id);
                break;
            case OP_NFQUEUE_STATUS:
                handle_nfqueue_status(cfd, req_id);
                break;
            case OP_COPY_LEGACY_DATA:
                handle_copy_legacy_data(cfd, req_id);
                break;
            default:
                send_status_only(cfd, opcode, req_id, -ENOSYS);
                break;
        }
        free(payload);
    }
}

/* ---------------- Watchdog, signals & main entrypoint ---------------- */

static void on_signal(int sig) {
    (void)sig;
    atomic_store(&g_stop, 1);
    if (g_listen_fd >= 0) {
        shutdown(g_listen_fd, SHUT_RDWR);
    }
}

static bool is_app_pid_alive(pid_t pid) {
    if (pid <= 0) {
        return false;
    }
    if (kill(pid, 0) != 0 && errno == ESRCH) {
        return false;
    }
    char spath[64];
    snprintf(spath, sizeof(spath), "/proc/%d/status", (int)pid);
    FILE *fp = fopen(spath, "re");
    if (!fp) {
        return false;
    }
    char line[256];
    bool uid_ok = false;
    bool alive_state = true;
    while (fgets(line, sizeof(line), fp)) {
        if (strncmp(line, "Uid:", 4) == 0) {
            unsigned int ruid = 0;
            if (sscanf(line + 4, "%u", &ruid) == 1 && (uid_t)ruid == g_cfg.expected_uid) {
                uid_ok = true;
            }
        } else if (strncmp(line, "State:", 6) == 0) {
            const char *p = line + 6;
            while (*p == ' ' || *p == '\t') p++;
            if (*p == 'Z' || *p == 'X') {
                alive_state = false;
            }
        }
    }
    fclose(fp);
    return uid_ok && alive_state;
}

static void *watchdog_thread(void *arg) {
    (void)arg;
    while (!atomic_load(&g_stop)) {
        if (!is_app_pid_alive(g_cfg.app_pid)) {
            atomic_store(&g_stop, 1);
            if (g_listen_fd >= 0) {
                shutdown(g_listen_fd, SHUT_RDWR);
            }
            break;
        }
        usleep(500000);
    }
    return NULL;
}

static void derive_app_data_dir(void) {
    const char *src = g_cfg.app_files_dir[0] != '\0' ? g_cfg.app_files_dir : g_cfg.app_cache_dir;
    if (src[0] == '\0') {
        return;
    }
    strncpy(g_cfg.app_data_dir, src, PATH_MAX - 1u);
    g_cfg.app_data_dir[PATH_MAX - 1u] = '\0';
    trim_trailing_slashes(g_cfg.app_data_dir);
    char *slash = strrchr(g_cfg.app_data_dir, '/');
    if (slash && slash > g_cfg.app_data_dir) {
        *slash = '\0';
    }
    if (g_cfg.app_cache_dir[0] != '\0') {
        snprintf(g_cfg.tmpfs_target, sizeof(g_cfg.tmpfs_target),
                 "%s/meta_archive_pages", g_cfg.app_cache_dir);
    }
}

int main(int argc, char **argv) {
    memset(&g_cfg, 0, sizeof(g_cfg));
    for (int i = 1; i < argc; i++) {
        if (strcmp(argv[i], "--uid") == 0 && i + 1 < argc) {
            g_cfg.expected_uid = (uid_t)strtoul(argv[++i], NULL, 10);
        } else if (strcmp(argv[i], "--gid") == 0 && i + 1 < argc) {
            g_cfg.expected_gid = (gid_t)strtoul(argv[++i], NULL, 10);
        } else if (strcmp(argv[i], "--pid") == 0 && i + 1 < argc) {
            g_cfg.app_pid = (pid_t)strtol(argv[++i], NULL, 10);
        } else if (strcmp(argv[i], "--sock") == 0 && i + 1 < argc) {
            strncpy(g_cfg.sock_name, argv[++i], sizeof(g_cfg.sock_name) - 1u);
        } else if (strcmp(argv[i], "--cache") == 0 && i + 1 < argc) {
            const char *c = argv[++i];
            if (path_is_clean_abs(c)) {
                strncpy(g_cfg.app_cache_dir, c, PATH_MAX - 1u);
                trim_trailing_slashes(g_cfg.app_cache_dir);
            }
        } else if (strcmp(argv[i], "--files") == 0 && i + 1 < argc) {
            const char *f = argv[++i];
            if (path_is_clean_abs(f)) {
                strncpy(g_cfg.app_files_dir, f, PATH_MAX - 1u);
                trim_trailing_slashes(g_cfg.app_files_dir);
            }
        } else if (strcmp(argv[i], "--allow-root") == 0 && i + 1 < argc) {
            const char *r = argv[++i];
            if (g_cfg.allowed_root_count < MRD_MAX_ALLOWED_ROOTS && path_is_clean_abs(r)) {
                strncpy(g_cfg.allowed_roots[g_cfg.allowed_root_count], r, PATH_MAX - 1u);
                trim_trailing_slashes(g_cfg.allowed_roots[g_cfg.allowed_root_count]);
                g_cfg.allowed_root_count++;
            }
        }
    }

    if (g_cfg.expected_uid == 0 || g_cfg.app_pid <= 0 || g_cfg.sock_name[0] == '\0') {
        return 2;
    }
    if (g_cfg.expected_gid == 0) {
        g_cfg.expected_gid = (gid_t)g_cfg.expected_uid;
    }
    derive_app_data_dir();

    signal(SIGPIPE, SIG_IGN);
    signal(SIGTERM, on_signal);
    signal(SIGINT, on_signal);
    signal(SIGHUP, on_signal);

    int lfd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (lfd < 0) {
        return 3;
    }
    struct sockaddr_un addr;
    memset(&addr, 0, sizeof(addr));
    addr.sun_family = AF_UNIX;
    size_t slen = strlen(g_cfg.sock_name);
    addr.sun_path[0] = '\0';
    memcpy(addr.sun_path + 1, g_cfg.sock_name, slen);
    socklen_t alen = (socklen_t)(offsetof(struct sockaddr_un, sun_path) + 1u + slen);

    if (bind(lfd, (struct sockaddr *)&addr, alen) != 0 || listen(lfd, 8) != 0) {
        close(lfd);
        return 4;
    }
    g_listen_fd = lfd;

    pthread_t wd_thread;
    bool wd_started = (pthread_create(&wd_thread, NULL, watchdog_thread, NULL) == 0);

    while (!atomic_load(&g_stop)) {
        int cfd = accept4(lfd, NULL, NULL, SOCK_CLOEXEC);
        if (cfd < 0) {
            if (errno == EINTR) {
                continue;
            }
            if (atomic_load(&g_stop)) {
                break;
            }
            usleep(50000);
            continue;
        }
        serve_client(cfd);
        close(cfd);
    }

    if (g_listen_fd >= 0) {
        close(g_listen_fd);
        g_listen_fd = -1;
    }
    if (wd_started) {
        pthread_join(wd_thread, NULL);
    }

    /* Guaranteed atomic cleanup on exit/shutdown/watchdog trigger */
    stop_nfqueue_internal();
    cleanup_tmpfs_internal();
    cleanup_mlock_internal();
    return 0;
}
