#include <fcntl.h>
#include <stdint.h>

int32_t meta_darwin_atomic_cas_i32(int32_t *target, int32_t new_val, int32_t comparand) {
    int32_t expected = comparand;
    __atomic_compare_exchange_n(
        target,
        &expected,
        new_val,
        0,
        __ATOMIC_ACQ_REL,
        __ATOMIC_ACQUIRE
    );
    return expected;
}

int32_t meta_darwin_atomic_xchg_i32(int32_t *target, int32_t new_val) {
    return __atomic_exchange_n(target, new_val, __ATOMIC_ACQ_REL);
}

int32_t meta_darwin_atomic_load_acq_i32(const int32_t *target) {
    return __atomic_load_n(target, __ATOMIC_ACQUIRE);
}

void meta_darwin_atomic_store_rel_i32(int32_t *target, int32_t val) {
    __atomic_store_n(target, val, __ATOMIC_RELEASE);
}

void meta_darwin_fence_acq(void) {
    __atomic_thread_fence(__ATOMIC_ACQUIRE);
}

void meta_darwin_fence_rel(void) {
    __atomic_thread_fence(__ATOMIC_RELEASE);
}

void meta_darwin_fence_seq(void) {
    __atomic_thread_fence(__ATOMIC_SEQ_CST);
}

int32_t meta_darwin_open_ro(const char *path) {
    return open(path, O_RDONLY);
}

int32_t meta_darwin_openat_ro(int32_t dirfd, const char *path) {
    return openat(dirfd, path, O_RDONLY);
}
