package com.mirror.agent.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.util.List;

@Data
@Configuration
@ConfigurationProperties(prefix = "app")
public class AppConfig {

    private MilvusProperties milvus = new MilvusProperties();
    private JwtProperties jwt = new JwtProperties();
    private GitHubProperties github = new GitHubProperties();
    private AuthProperties auth = new AuthProperties();
    private SecurityProperties security = new SecurityProperties();
    private UsageProperties usage = new UsageProperties();
    private QuotaProperties quota = new QuotaProperties();
    private BillingProperties billing = new BillingProperties();


    @Data
    public static class MilvusProperties {
        private String host = "localhost";
        private int port = 19530;
    }

    @Data
    public static class JwtProperties {
        private String secret = "";
        private long expiration = 86400000; // 24 hours
    }

    @Data
    public static class GitHubProperties {
        private String token = "";
    }

    @Data
    public static class AuthProperties {
        private boolean enabled = true;
    }

    @Data
    public static class SecurityProperties {
        private List<String> corsAllowedOrigins = List.of("http://localhost:5173");
        private List<String> websocketAllowedOrigins = List.of("http://localhost:5173");
        private int maxConcurrentTasks = 16;
        private int taskQueueCapacity = 100;
        private long maxUploadBytes = 10 * 1024 * 1024L;
        private int maxWebSocketTextBytes = 16 * 1024 * 1024;
        private long webSocketIdleTimeoutMs = 600_000L;
        private long webSocketAuthTimeoutMs = 10_000L;
    }

    @Data
    public static class UsageProperties {
        private boolean enabled = true;
        private double inputPricePerMillion = 0.0;
        private double outputPricePerMillion = 0.0;
    }

    @Data
    public static class QuotaProperties {
        /** 0 表示不限制，默认每个账号每天最多开始 5 场面试。 */
        private int dailyInterviews = 5;
    }

    @Data
    public static class BillingProperties {
        private boolean mockPaymentEnabled = false;
        private String adminToken = "";
        private int orderExpirationMinutes = 30;
        private List<PlanProperties> plans = new java.util.ArrayList<>(List.of(
                new PlanProperties("single", "单场面试", 1, 990),
                new PlanProperties("pack5", "5 场面试包", 5, 3900),
                new PlanProperties("pack20", "20 场面试包", 20, 12900)
        ));
    }

    @Data
    @lombok.NoArgsConstructor
    @lombok.AllArgsConstructor
    public static class PlanProperties {
        private String code;
        private String name;
        private int credits;
        private int amountFen;
    }
}
