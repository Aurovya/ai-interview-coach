package com.mirror.agent.billing;

public record WalletSummary(int interviewCredits, int totalPurchased, int totalConsumed) {

    public static WalletSummary empty() {
        return new WalletSummary(0, 0, 0);
    }
}