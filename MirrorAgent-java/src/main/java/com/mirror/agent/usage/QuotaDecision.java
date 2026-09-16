package com.mirror.agent.usage;

public record QuotaDecision(boolean allowed, int limit, int used, int remaining) {

    public static QuotaDecision unlimited() {
        return new QuotaDecision(true, 0, 0, 0);
    }
}