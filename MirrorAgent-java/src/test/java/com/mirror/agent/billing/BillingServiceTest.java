package com.mirror.agent.billing;

import com.mirror.agent.config.AppConfig;
import com.mirror.agent.usage.QuotaDecision;
import com.mirror.agent.usage.UsageQuotaService;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BillingServiceTest {

    @Test
    void createsConfiguredPlanAndIdempotentAdminConfirmation() {
        AppConfig config = new AppConfig();
        config.getBilling().setAdminToken("admin-secret");
        BillingStore store = mock(BillingStore.class);
        when(store.createOrder(any())).thenAnswer(invocation -> invocation.getArgument(0));
        BillingOrder paid = new BillingOrder("MA1", "alice", "single", "单场面试", 990, 1,
                "PAID", "manual", "MANUAL-1", null, null, null, null);
        when(store.markPaid(anyString(), anyString())).thenReturn(paid);
        BillingService service = new BillingService(config, store);

        BillingOrder created = service.createOrder("alice", "single");

        assertThat(created.planCode()).isEqualTo("single");
        assertThat(created.amountFen()).isEqualTo(990);
        assertThat(created.credits()).isEqualTo(1);
        assertThat(created.status()).isEqualTo("PENDING");
        assertThat(service.confirmAdmin("MA1", "admin-secret").status()).isEqualTo("PAID");
    }

    @Test
    void fallsBackToPaidCreditAfterFreeQuota() {
        UsageQuotaService quota = mock(UsageQuotaService.class);
        BillingStore store = mock(BillingStore.class);
        when(quota.tryAcquireInterview("alice")).thenReturn(new QuotaDecision(false, 5, 5, 0));
        when(store.consumeCredit(anyString(), anyString())).thenReturn(new CreditResult(true, 2));
        InterviewAccessService service = new InterviewAccessService(quota, store);

        InterviewAccess access = service.tryAcquire("alice");

        assertThat(access.allowed()).isTrue();
        assertThat(access.source()).isEqualTo("CREDIT");
        assertThat(access.walletCredits()).isEqualTo(2);
    }

    @Test
    void refundsCreditWhenInterviewWasNotQueued() {
        UsageQuotaService quota = mock(UsageQuotaService.class);
        BillingStore store = mock(BillingStore.class);
        InterviewAccessService service = new InterviewAccessService(quota, store);
        InterviewAccess access = new InterviewAccess(true, "CREDIT", "interview-1", null, 0, 2);

        service.release("alice", access);

        verify(store).refundCredit("alice", "interview-1");
    }
}