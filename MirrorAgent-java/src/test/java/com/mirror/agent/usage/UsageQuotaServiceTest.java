package com.mirror.agent.usage;

import com.mirror.agent.config.AppConfig;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UsageQuotaServiceTest {

    @SuppressWarnings("unchecked")
    @Test
    void rejectsAfterDailyLimit() {
        AppConfig config = new AppConfig();
        config.getQuota().setDailyInterviews(2);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.increment(anyString())).thenReturn(1L, 3L);
        UsageQuotaService service = new UsageQuotaService(redis, config);

        QuotaDecision first = service.tryAcquireInterview("alice");
        QuotaDecision third = service.tryAcquireInterview("alice");

        assertThat(first.allowed()).isTrue();
        assertThat(first.remaining()).isEqualTo(1);
        assertThat(third.allowed()).isFalse();
        verify(redis).expire(anyString(), any(Duration.class));
        verify(values).decrement(anyString());
    }
}