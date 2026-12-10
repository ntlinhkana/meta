package com.maxwai.nclientv3.api;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.maxwai.nclientv3.api.components.Gallery;
import com.maxwai.nclientv3.api.components.GenericGallery;
import com.maxwai.nclientv3.utility.ImageDownloadUtility;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * Thread-safe, bounded process-scoped prefetch buffer for Random galleries.
 * Replaces unbounded recursive retries with a circuit breaker and exponential backoff.
 */
public final class RandomGalleryPool {
    public static final int TARGET_BUFFER_SIZE = 3;
    public static final int MAX_RETRIES = 2;
    public static final long INITIAL_BACKOFF_MS = 400L;
    public static final long MAX_BACKOFF_MS = 2400L;

    public interface Callback {
        void onGalleryReady(@NonNull Gallery gallery);

        void onFailure();
    }

    private static volatile RandomGalleryPool instance;

    private final Object lock = new Object();
    private final Deque<Gallery> buffer = new ArrayDeque<>(TARGET_BUFFER_SIZE);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private boolean inFlight = false;
    private boolean circuitOpen = false;
    private int consecutiveFailures = 0;
    @Nullable
    private Callback pendingCallback = null;
    @Nullable
    private Runnable scheduledRetry = null;

    private RandomGalleryPool() {
    }

    @NonNull
    public static RandomGalleryPool getInstance() {
        RandomGalleryPool current = instance;
        if (current == null) {
            synchronized (RandomGalleryPool.class) {
                current = instance;
                if (current == null) {
                    current = new RandomGalleryPool();
                    instance = current;
                }
            }
        }
        return current;
    }

    public static boolean shouldRetry(int consecutiveFailures) {
        return consecutiveFailures < MAX_RETRIES;
    }

    public static long backoffDelayMs(int failureIndex) {
        int clamped = Math.max(0, Math.min(10, failureIndex));
        return Math.min(MAX_BACKOFF_MS, INITIAL_BACKOFF_MS << clamped);
    }

    public static boolean shouldRefill(int bufferedCount, int inFlightCount, boolean circuitOpen) {
        return !circuitOpen && (bufferedCount + inFlightCount) < TARGET_BUFFER_SIZE;
    }

    @Nullable
    public Gallery pollImmediate(@NonNull Context context) {
        Gallery ready;
        synchronized (lock) {
            ready = buffer.pollFirst();
            if (ready != null) {
                circuitOpen = false;
                consecutiveFailures = 0;
            }
        }
        if (ready != null) {
            ensureBuffered(context);
        }
        return ready;
    }

    public void requestNext(@NonNull Context context, @NonNull Callback callback) {
        Gallery ready;
        boolean triggerFetch = false;
        synchronized (lock) {
            circuitOpen = false;
            consecutiveFailures = 0;
            cancelScheduledRetryLocked();
            ready = buffer.pollFirst();
            if (ready == null) {
                pendingCallback = callback;
                if (!inFlight) {
                    inFlight = true;
                    triggerFetch = true;
                }
            }
        }
        if (ready != null) {
            ensureBuffered(context);
            mainHandler.post(() -> callback.onGalleryReady(ready));
            return;
        }
        if (triggerFetch) {
            startFetch(context.getApplicationContext());
        }
    }

    public void ensureBuffered(@NonNull Context context) {
        boolean triggerFetch = false;
        synchronized (lock) {
            if (shouldRefill(buffer.size(), inFlight ? 1 : 0, circuitOpen)) {
                inFlight = true;
                triggerFetch = true;
            }
        }
        if (triggerFetch) {
            startFetch(context.getApplicationContext());
        }
    }

    public void cancelPending(@NonNull Callback callback) {
        synchronized (lock) {
            if (pendingCallback == callback) {
                pendingCallback = null;
            }
        }
    }

    private void startFetch(@NonNull Context appContext) {
        InspectorV3.randomInspector(appContext, new InspectorV3.DefaultInspectorResponse() {
            @Override
            public void onSuccess(List<GenericGallery> galleries) {
                Gallery valid = extractValidGallery(galleries);
                if (valid == null) {
                    handleFetchFailure(appContext);
                    return;
                }
                ImageDownloadUtility.preloadImage(appContext, valid.getCover());
                Callback deliverTo = null;
                boolean fetchAnother = false;
                synchronized (lock) {
                    inFlight = false;
                    consecutiveFailures = 0;
                    circuitOpen = false;
                    if (pendingCallback != null) {
                        deliverTo = pendingCallback;
                        pendingCallback = null;
                    } else if (buffer.size() < TARGET_BUFFER_SIZE) {
                        buffer.addLast(valid);
                    }
                    if (shouldRefill(buffer.size(), 0, false)) {
                        inFlight = true;
                        fetchAnother = true;
                    }
                }
                if (deliverTo != null) {
                    final Callback target = deliverTo;
                    mainHandler.post(() -> target.onGalleryReady(valid));
                }
                if (fetchAnother) {
                    startFetch(appContext);
                }
            }

            @Override
            public void onFailure(Exception e) {
                handleFetchFailure(appContext);
            }
        }, false).start();
    }

    private void handleFetchFailure(@NonNull Context appContext) {
        Callback failTarget = null;
        long retryDelay = -1L;
        synchronized (lock) {
            inFlight = false;
            if (shouldRetry(consecutiveFailures)) {
                retryDelay = backoffDelayMs(consecutiveFailures);
                consecutiveFailures++;
                inFlight = true;
                cancelScheduledRetryLocked();
                scheduledRetry = () -> startFetch(appContext);
                mainHandler.postDelayed(scheduledRetry, retryDelay);
            } else {
                circuitOpen = true;
                failTarget = pendingCallback;
                pendingCallback = null;
            }
        }
        if (failTarget != null) {
            final Callback target = failTarget;
            mainHandler.post(target::onFailure);
        }
    }

    private void cancelScheduledRetryLocked() {
        if (scheduledRetry != null) {
            mainHandler.removeCallbacks(scheduledRetry);
            scheduledRetry = null;
        }
    }

    @Nullable
    private static Gallery extractValidGallery(@Nullable List<GenericGallery> galleries) {
        if (galleries == null || galleries.isEmpty()) return null;
        GenericGallery first = galleries.get(0);
        if (first instanceof Gallery && first.isValid()) {
            return (Gallery) first;
        }
        return null;
    }
}
