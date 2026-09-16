package com.mirror.agent.billing;

import java.time.LocalDateTime;

public record BillingOrder(
        String orderNo,
        String userId,
        String planCode,
        String planName,
        int amountFen,
        int credits,
        String status,
        String provider,
        String providerTradeNo,
        String paymentInstructions,
        LocalDateTime createdAt,
        LocalDateTime paidAt,
        LocalDateTime expiresAt
) {
}