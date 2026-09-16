package com.mirror.agent.usage;

import com.mirror.agent.config.AppConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;

/** 使用 Redis 原子计数限制单用户每日面试场次。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UsageQuotaService {

    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");

    private final StringRedisTemplate redisTemplate;
    private final AppConfig appConfig;

    public QuotaDecision tryAcquireInterview(String userId) {
        int limit = appConfig.getQuota().getDailyInterviews();
        if (limit <= 0) {
            return QuotaDecision.unlimited();
        }

        String key = quotaKey(userId);
        try {
            Long used = redisTemplate.opsForValue().increment(key);
            long current = used == null ? 1L : used;
            if (current == 1L) {
                redisTemplate.expire(key, Duration.ofHours(26));
            }
            if (current > limit) {
                redisTemplate.opsForValue().decrement(key);
                return new QuotaDecision(false, limit, limit, 0);
            }
            return new QuotaDecision(true, limit, (int) current, Math.max(0, limit - (int) current));
        } catch (Exception e) {
            log.warn("[Quota] Redis 计数失败，本次按可用处理: {}", e.getMessage());
            return QuotaDecision.unlimited();
        }
    }

    public void releaseInterview(String userId) {
        if (appConfig.getQuota().getDailyInterviews() <= 0) {
            return;
        }
        try {
            String key = quotaKey(userId);
            Long remaining = redisTemplate.opsForValue().decrement(key);
            if (remaining != null && remaining <= 0) {
                redisTemplate.delete(key);
            }
        } catch (Exception e) {
            log.warn("[Quota] 释放面试额度失败: {}", e.getMessage());
        }
    }

    private String quotaKey(String userId) {
        String owner = userId == null || userId.isBlank() ? "anonymous" : userId;
        return "mirror:quota:interview:" + LocalDate.now(BUSINESS_ZONE) + ":" + owner;
    }
}