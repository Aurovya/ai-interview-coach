package com.mirror.agent.billing;

import com.mirror.agent.usage.QuotaDecision;
import com.mirror.agent.usage.UsageQuotaService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.UUID;

/** 先消耗每日免费额度，额度用完后原子扣减付费面试次数。 */
@Service
@RequiredArgsConstructor
public class InterviewAccessService {

    private final UsageQuotaService usageQuotaService;
    private final BillingStore billingStore;

    public InterviewAccess tryAcquire(String userId) {
        QuotaDecision free = usageQuotaService.tryAcquireInterview(userId);
        if (free.allowed()) {
            return new InterviewAccess(true, "FREE", "free-" + UUID.randomUUID(), null, free.remaining(), 0);
        }

        String referenceId = "interview-" + UUID.randomUUID();
        CreditResult credit = billingStore.consumeCredit(userId, referenceId);
        if (credit.success()) {
            return new InterviewAccess(true, "CREDIT", referenceId, null, 0, credit.balance());
        }
        return InterviewAccess.denied("今日免费面试次数已用完，且账户没有可用面试次数，请购买套餐后重试");
    }

    public void release(String userId, InterviewAccess access) {
        if (access == null || !access.allowed()) {
            return;
        }
        if ("FREE".equals(access.source())) {
            usageQuotaService.releaseInterview(userId);
        } else if ("CREDIT".equals(access.source())) {
            billingStore.refundCredit(userId, access.referenceId());
        }
    }
}
