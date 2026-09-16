package com.mirror.agent.controller;

import com.mirror.agent.billing.BillingService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 人工支付渠道的管理核销入口；必须配置 BILLING_ADMIN_TOKEN。 */
@RestController
@RequestMapping("/api/admin/billing")
@RequiredArgsConstructor
public class AdminBillingController {

    private final BillingService billingService;

    @PostMapping("/orders/{orderNo}/confirm")
    public ResponseEntity<?> confirm(
            @PathVariable String orderNo,
            @RequestHeader(value = "X-Admin-Token", required = false) String adminToken) {
        try {
            return ResponseEntity.ok(billingService.confirmAdmin(orderNo, adminToken));
        } catch (SecurityException e) {
            return ResponseEntity.status(403).body(Map.of("error", e.getMessage()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }
}