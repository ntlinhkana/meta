#include <stdatomic.h>
#include <stdint.h>

int32_t meta_darwin_atomic_cas_i32(_Atomic int32_t *target, int32_t new_val, int32_t comparand) {
    int32_t expected = comparand;
    atomic_compare_exchange_strong_explicit(
        target,
        &expected,
        new_val,
        memory_order_acq_rel,
        memory_order_acquire
    );
    return expected;
}

int32_t meta_darwin_atomic_xchg_i32(_Atomic int32_t *target, int32_t new_val) {
    return atomic_exchange_explicit(target, new_val, memory_order_acq_rel);
}

void meta_darwin_fence_acq(void) {
    atomic_thread_fence(memory_order_acquire);
}

void meta_darwin_fence_rel(void) {
    atomic_thread_fence(memory_order_release);
}

void meta_darwin_fence_seq(void) {
    atomic_thread_fence(memory_order_seq_cst);
}
