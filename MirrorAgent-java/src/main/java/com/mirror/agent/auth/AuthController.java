package com.mirror.agent.auth;

import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 注册登录 Controller（与 Go 版本 auth/handler.go 路径和响应格式一致）
 * POST /api/register
 * POST /api/login
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class AuthController {

    private static final int MAX_USERNAME_LENGTH = 50;
    private static final int MAX_PASSWORD_BYTES = 72;
    private static final int MIN_REGISTER_PASSWORD_LENGTH = 8;

    private final JwtService jwtService;

    @PostMapping("/register")
    public ResponseEntity<?> register(@RequestBody AuthRequest request) {
        try {
            String username = normalizeUsername(request.getUsername());
            String password = request.getPassword();
            String validationError = validateCredentials(username, password, true);
            if (validationError != null) {
                return ResponseEntity.badRequest().body(Map.of("error", validationError));
            }
            String token = jwtService.register(username, password);
            return ResponseEntity.ok(Map.of("token", token, "username", username));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody AuthRequest request) {
        try {
            String username = normalizeUsername(request.getUsername());
            String password = request.getPassword();
            String validationError = validateCredentials(username, password, false);
            if (validationError != null) {
                return ResponseEntity.badRequest().body(Map.of("error", validationError));
            }
            String token = jwtService.login(username, password);
            return ResponseEntity.ok(Map.of("token", token, "username", username));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(401).body(Map.of("error", e.getMessage()));
        }
    }

    private static String normalizeUsername(String username) {
        return username == null ? "" : username.trim();
    }

    private static String validateCredentials(String username, String password, boolean isRegister) {
        if (username.isEmpty() || password == null || password.isEmpty()) {
            return "用户名和密码不能为空";
        }
        if (username.length() > MAX_USERNAME_LENGTH) {
            return "用户名不能超过 50 个字符";
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES) {
            return "密码不能超过 72 字节";
        }
        if (isRegister && password.length() < MIN_REGISTER_PASSWORD_LENGTH) {
            return "密码至少需要 8 个字符";
        }
        return null;
    }

    @Data
    public static class AuthRequest {
        private String username;
        private String password;
    }
}
