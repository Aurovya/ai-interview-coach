package com.mirror.agent.auth;

import com.mirror.agent.config.AppConfig;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

/**
 * JWT 认证服务（与 Go 版本 auth/auth.go 逻辑一致）
 */
@Slf4j
@Service
public class JwtService {

    private final SecretKey secretKey;
    private final long expiration;
    private final PasswordEncoder passwordEncoder;
    private final UserRepository userRepository;

    public JwtService(AppConfig appConfig, PasswordEncoder passwordEncoder, UserRepository userRepository) {
        String secret = appConfig.getJwt().getSecret();
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("JWT_SECRET 未配置");
        }

        byte[] secretBytes = secret.getBytes(StandardCharsets.UTF_8);
        if (secretBytes.length < 32) {
            if (appConfig.getAuth().isEnabled()) {
                throw new IllegalStateException("JWT_SECRET 至少需要 32 字节，请使用 openssl rand -hex 32 生成");
            }
            String padded = secret + "0".repeat(32 - secretBytes.length);
            secretBytes = padded.getBytes(StandardCharsets.UTF_8);
        }

        this.secretKey = Keys.hmacShaKeyFor(secretBytes);
        this.expiration = appConfig.getJwt().getExpiration();
        this.passwordEncoder = passwordEncoder;
        this.userRepository = userRepository;
    }

    /**
     * 注册新用户
     */
    public String register(String username, String password) {
        if (userRepository.existsByUsername(username)) {
            throw new IllegalArgumentException("用户名已存在");
        }

        UserEntity user = UserEntity.builder()
                .username(username)
                .password(passwordEncoder.encode(password))
                .build();
        userRepository.save(user);

        log.info("[Auth] 用户注册成功: {}", username);
        return generateToken(username);
    }

    /**
     * 登录
     */
    public String login(String username, String password) {
        UserEntity user = userRepository.findByUsername(username)
                .orElseThrow(() -> new IllegalArgumentException("用户名或密码错误"));

        if (!passwordEncoder.matches(password, user.getPassword())) {
            throw new IllegalArgumentException("用户名或密码错误");
        }

        log.info("[Auth] 用户登录成功: {}", username);
        return generateToken(username);
    }

    /**
     * 生成 JWT Token
     */
    public String generateToken(String username) {
        return Jwts.builder()
                .subject(username)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + expiration))
                .signWith(secretKey)
                .compact();
    }

    /**
     * 验证 Token 并返回用户名
     */
    public String validateToken(String token) {
        Claims claims = Jwts.parser()
                .verifyWith(secretKey)
                .build()
                .parseSignedClaims(token)
                .getPayload();
        return claims.getSubject();
    }
}
