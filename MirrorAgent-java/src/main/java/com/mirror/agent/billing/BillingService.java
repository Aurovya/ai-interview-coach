package com.mirror.agent.billing;

import com.mirror.agent.config.AppConfig;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class BillingService {

    private static final DateTimeFormatter ORDER_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final AppConfig appConfig;
    private final BillingStore billingStore;

    public List<BillingPlan> plans() {
        return appConfig.getBilling().getPlans().stream()
                .map(plan -> new BillingPlan(plan.getCode(), plan.getName(), plan.getCredits(), plan.getAmountFen()))
                .toList();
    }

    public WalletSummary wallet(String userId) {
        return billingStore.wallet(userId);
    }

    public BillingOrder createOrder(String userId, String planCode) {
        AppConfig.PlanProperties plan = appConfig.getBilling().getPlans().stream()
                .filter(item -> item.getCode().equals(planCode))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("套餐不存在"));

        LocalDateTime now = LocalDateTime.now();
        String orderNo = "MA" + ORDER_TIME.format(now) + UUID.randomUUID().toString().replace("-", "")
                .substring(0, 8).toUpperCase(Locale.ROOT);
        String instructions = "订单 " + orderNo + " 已创建。当前为人工核销模式，请按平台展示的收款方式付款后联系管理员确认。";
        return billingStore.createOrder(new BillingOrder(
                orderNo,
                userId,
                plan.getCode(),
                plan.getName(),
                plan.getAmountFen(),
                plan.getCredits(),
                "PENDING",
                "manual",
                null,
                instructions,
                now,
                null,
                now.plusMinutes(Math.max(5, appConfig.getBilling().getOrderExpirationMinutes()))
        ));
    }

    public BillingOrder findOrder(String userId, String orderNo) {
        BillingOrder order = billingStore.findOrder(orderNo);
        if (order == null || !order.userId().equals(userId)) {
            return null;
        }
        return order;
    }

    public BillingOrder mockPay(String userId, String orderNo) {
        if (!appConfig.getBilling().isMockPaymentEnabled()) {
            throw new IllegalArgumentException("模拟支付未开启");
        }
        BillingOrder order = findOrder(userId, orderNo);
        if (order == null) {
            throw new IllegalArgumentException("订单不存在");
        }
        return billingStore.markPaid(orderNo, "MOCK-" + orderNo);
    }

    public BillingOrder confirmAdmin(String orderNo, String adminToken) {
        String configuredToken = appConfig.getBilling().getAdminToken();
        if (configuredToken == null || configuredToken.isBlank() || !configuredToken.equals(adminToken)) {
            throw new SecurityException("管理令牌无效");
        }
        BillingOrder order = billingStore.markPaid(orderNo, "MANUAL-" + System.currentTimeMillis());
        if (order == null) {
            throw new IllegalArgumentException("订单不存在");
        }
        return order;
    }
}