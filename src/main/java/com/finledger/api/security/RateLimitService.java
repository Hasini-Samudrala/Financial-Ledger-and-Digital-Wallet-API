package com.finledger.api.security;

import com.finledger.api.config.AppProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lightweight, thread-safe, in-memory fixed-window rate limiter.
 *
 * <p><b>Limitations:</b> Counters are stored in process memory, reset when the
 * application restarts, and are not shared across instances. This is suitable
 * for a single-instance deployment or demonstration environment, not a
 * horizontally scaled multi-instance production deployment.
 */
@Service
public class RateLimitService {

    public record RateLimitDecision(boolean allowed, long retryAfterSeconds) {
    }

    private static final int MAX_BUCKETS_BEFORE_CLEANUP = 10_000;

    private final AppProperties appProperties;
    private final Clock clock;
    private final ConcurrentHashMap<String, WindowCounter> buckets = new ConcurrentHashMap<>();

    @Autowired
    public RateLimitService(AppProperties appProperties) {
        this(appProperties, Clock.systemUTC());
    }

    RateLimitService(AppProperties appProperties, Clock clock) {
        this.appProperties = appProperties;
        this.clock = clock;
    }

    public RateLimitDecision tryConsume(String bucketKey, int maxRequests) {
        AppProperties.RateLimitProperties cfg = appProperties.getRateLimit();
        if (!cfg.isEnabled() || maxRequests <= 0) {
            return new RateLimitDecision(true, 0L);
        }

        long windowMillis = Math.max(1L, cfg.getWindowSeconds()) * 1000L;
        long now = clock.millis();

        if (buckets.size() > MAX_BUCKETS_BEFORE_CLEANUP) {
            evictExpired(now, windowMillis);
        }

        WindowCounter counter = buckets.computeIfAbsent(bucketKey, k -> new WindowCounter(now));
        synchronized (counter) {
            if (now - counter.windowStartMillis >= windowMillis) {
                counter.windowStartMillis = now;
                counter.count = 0;
            }
            if (counter.count >= maxRequests) {
                long remainingMillis = windowMillis - (now - counter.windowStartMillis);
                long retryAfterSeconds = Math.max(1L, (remainingMillis + 999L) / 1000L);
                return new RateLimitDecision(false, retryAfterSeconds);
            }
            counter.count++;
            return new RateLimitDecision(true, 0L);
        }
    }

    /**
     * Checks whether an IP is currently blocked due to repeated authentication failures
     * without incrementing the failure counter.
     */
    public RateLimitDecision checkAuthFailureBlocked(String clientIp) {
        AppProperties.RateLimitProperties cfg = appProperties.getRateLimit();
        int limit = cfg.getAuthFailurePerWindow();
        if (!cfg.isEnabled() || limit <= 0) {
            return new RateLimitDecision(true, 0L);
        }
        WindowCounter counter = buckets.get("auth-fail:" + clientIp);
        if (counter == null) {
            return new RateLimitDecision(true, 0L);
        }
        long windowMillis = Math.max(1L, cfg.getWindowSeconds()) * 1000L;
        long now = clock.millis();
        synchronized (counter) {
            if (now - counter.windowStartMillis >= windowMillis) {
                return new RateLimitDecision(true, 0L);
            }
            if (counter.count >= limit) {
                long remainingMillis = windowMillis - (now - counter.windowStartMillis);
                long retryAfterSeconds = Math.max(1L, (remainingMillis + 999L) / 1000L);
                return new RateLimitDecision(false, retryAfterSeconds);
            }
            return new RateLimitDecision(true, 0L);
        }
    }

    public RateLimitDecision recordAuthFailure(String clientIp) {
        return tryConsume("auth-fail:" + clientIp, appProperties.getRateLimit().getAuthFailurePerWindow());
    }

    private void evictExpired(long now, long windowMillis) {
        buckets.entrySet().removeIf(entry -> {
            WindowCounter c = entry.getValue();
            synchronized (c) {
                return now - c.windowStartMillis >= windowMillis;
            }
        });
    }

    private static final class WindowCounter {
        long windowStartMillis;
        int count;

        WindowCounter(long windowStartMillis) {
            this.windowStartMillis = windowStartMillis;
        }
    }
}
