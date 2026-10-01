package com.mayank.finflow.ratelimit;

import com.mayank.finflow.metrics.FinFlowMetrics;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

@Service
public class RedisTransferRateLimiter {
    private static final String KEY_PREFIX = "finflow:rate:transfer:";
    private static final DefaultRedisScript<Long> INCREMENT_WINDOW = new DefaultRedisScript<>("""
            local time = redis.call('TIME')
            local windowSeconds = tonumber(ARGV[2])
            local windowNumber = math.floor(tonumber(time[1]) / windowSeconds)
            local key = KEYS[1] .. ':' .. windowNumber
            local count = redis.call('INCR', key)
            if count == 1 then
                redis.call('EXPIRE', key, windowSeconds + 1)
            end
            if count > tonumber(ARGV[1]) then
                return 0
            end
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;
    private final int maxRequests;
    private final long windowSeconds;
    private final FinFlowMetrics metrics;

    public RedisTransferRateLimiter(StringRedisTemplate redis,
                                    @Value("${finflow.rate-limit.transfer.max-requests:30}") int maxRequests,
                                    @Value("${finflow.rate-limit.transfer.window:1m}") Duration window,
                                    FinFlowMetrics metrics) {
        if (maxRequests < 1 || window.toSeconds() < 1) {
            throw new IllegalArgumentException("Transfer rate limit and window must be positive");
        }
        this.redis = redis;
        this.maxRequests = maxRequests;
        this.windowSeconds = window.toSeconds();
        this.metrics = metrics;
    }

    public boolean isAllowed(UUID userId) {
        Long allowed = redis.execute(INCREMENT_WINDOW,
                List.of(KEY_PREFIX + userId),
                Integer.toString(maxRequests),
                Long.toString(windowSeconds));
        boolean isAllowed = Long.valueOf(1).equals(allowed);
        if (!isAllowed) {
            metrics.transferRateLimitRejected();
        }
        return isAllowed;
    }
}