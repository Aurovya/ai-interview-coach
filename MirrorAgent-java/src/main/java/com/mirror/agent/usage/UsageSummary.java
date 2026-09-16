package com.mirror.agent.usage;

public record UsageSummary(
        long callCount,
        long promptTokens,
        long completionTokens,
        long totalTokens,
        double estimatedCost,
        double averageDurationMs
) {
}