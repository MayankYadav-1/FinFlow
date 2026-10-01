package com.mayank.finflow.outbox;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

@Service
public class RedisEventDeduplicator {
    private static final String KEY_PREFIX = "finflow:event:processed:";
    private static final String PROCESSED_VALUE = "processed";
    private static final DefaultRedisScript<Long> MARK_PROCESSED = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                redis.call('SET', KEYS[1], ARGV[2], 'PX', ARGV[3])
                return 1
            end
            return 0
            """, Long.class);
    private static final DefaultRedisScript<Long> RELEASE_CLAIM = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                return redis.call('DEL', KEYS[1])
            end
            return 0
            """, Long.class);

    private final StringRedisTemplate redis;
    private final Duration processedTtl;
    private final Duration claimTtl;

    public RedisEventDeduplicator(StringRedisTemplate redis,
                                  @Value("${finflow.redis.event-deduplication-ttl:7d}") Duration processedTtl,
                                  @Value("${finflow.redis.event-claim-ttl:5m}") Duration claimTtl) {
        this.redis = redis;
        this.processedTtl = processedTtl;
        this.claimTtl = claimTtl;
    }

    public boolean processOnce(UUID eventId, Runnable processor) {
        String key = KEY_PREFIX + eventId;
        String claim = "processing:" + UUID.randomUUID();
        Boolean claimed = redis.opsForValue().setIfAbsent(key, claim, claimTtl);
        if (!Boolean.TRUE.equals(claimed)) {
            return false;
        }

        try {
            processor.run();
            redis.execute(MARK_PROCESSED, List.of(key), claim, PROCESSED_VALUE,
                    Long.toString(processedTtl.toMillis()));
            return true;
        } catch (RuntimeException exception) {
            try {
                redis.execute(RELEASE_CLAIM, List.of(key), claim);
            } catch (RuntimeException releaseFailure) {
                exception.addSuppressed(releaseFailure);
            }
            throw exception;
        }
    }

    public boolean hasProcessed(UUID eventId) {
        return PROCESSED_VALUE.equals(redis.opsForValue().get(KEY_PREFIX + eventId));
    }
}