package com.mirror.agent.controller;

import com.mirror.agent.auth.JwtService;
import com.mirror.agent.usage.UsageStore;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 当前用户的模型调用量与预估费用汇总。 */
@RestController
@RequestMapping("/api/usage")
@RequiredArgsConstructor
public class UsageController {

    private final JwtService jwtService;
    private final UsageStore usageStore;

    @GetMapping("/summary")
    public ResponseEntity<?> summary(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam(defaultValue = "30") int days) {
        String user = resolveUser(auth);
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "未登录或登录已过期"));
        }
        int boundedDays = Math.max(1, Math.min(days, 90));
        return ResponseEntity.ok(usageStore.summary(user, boundedDays));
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
}