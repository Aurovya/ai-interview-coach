package com.mirror.agent.billing;

public record InterviewAccess(
        boolean allowed,
        String source,
        String referenceId,
        String message,
        int remainingFree,
        int walletCredits
) {

    public static InterviewAccess denied(String message) {
        return new InterviewAccess(false, "NONE", null, message, 0, 0);
    }
}