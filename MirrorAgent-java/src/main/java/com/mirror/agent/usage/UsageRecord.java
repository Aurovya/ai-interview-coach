package com.mirror.agent.usage;

import java.time.LocalDateTime;

public record UsageRecord(
        String userId,
        String model,
        String status,
        int promptTokens,
        int completionTokens,
        int totalTokens,
        double estimatedCost,
        long durationMs,
        LocalDateTime createdAt
) {
}