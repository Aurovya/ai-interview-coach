package com.mirror.agent.controller;

import com.mirror.agent.auth.JwtService;
import com.mirror.agent.billing.BillingOrder;
import com.mirror.agent.billing.BillingService;
import com.mirror.agent.billing.BillingStore;
import com.mirror.agent.config.AppConfig;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/billing")
@RequiredArgsConstructor
public class BillingController {

    private final JwtService jwtService;
    private final BillingService billingService;
    private final BillingStore billingStore;
    private final AppConfig appConfig;

    @GetMapping("/plans")
    public ResponseEntity<?> plans(@RequestHeader(value = "Authorization", required = false) String auth) {
        String user = resolveUser(auth);
        if (user == null) {
            return unauthorized();
        }
        return ResponseEntity.ok(Map.of(
                "plans", billingService.plans(),
                "wallet", billingStore.wallet(user),
                "mockPaymentEnabled", appConfig.getBilling().isMockPaymentEnabled()
        ));
    }

    @GetMapping("/wallet")
    public ResponseEntity<?> wallet(@RequestHeader(value = "Authorization", required = false) String auth) {
        String user = resolveUser(auth);
        if (user == null) {
            return unauthorized();
        }
        return ResponseEntity.ok(billingService.wallet(user));
    }

    @PostMapping("/orders")
    public ResponseEntity<?> createOrder(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestBody Map<String, Object> body) {
        String user = resolveUser(auth);
        if (user == null) {
            return unauthorized();
        }
        String planCode = body.get("planCode") == null ? "" : String.valueOf(body.get("planCode")).trim();
        try {
            return ResponseEntity.ok(billingService.createOrder(user, planCode));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/orders/{orderNo}")
    public ResponseEntity<?> order(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @PathVariable String orderNo) {
        String user = resolveUser(auth);
        if (user == null) {
            return unauthorized();
        }
        BillingOrder order = billingService.findOrder(user, orderNo);
        if (order == null) {
            return ResponseEntity.status(404).body(Map.of("error", "订单不存在"));
        }
        return ResponseEntity.ok(order);
    }

    @PostMapping("/orders/{orderNo}/mock-pay")
    public ResponseEntity<?> mockPay(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @PathVariable String orderNo) {
        String user = resolveUser(auth);
        if (user == null) {
            return unauthorized();
        }
        try {
            return ResponseEntity.ok(billingService.mockPay(user, orderNo));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    private String resolveUser(String auth) {
        if (auth == null || !auth.startsWith("Bearer ")) {
            return null;
        }
        try {
            return jwtService.validateToken(auth.substring(7));
        } catch (Exception e) {
            return null;
        }
    }

    private static ResponseEntity<?> unauthorized() {
        return ResponseEntity.status(401).body(Map.of("error", "未登录或登录已过期"));
    }
}