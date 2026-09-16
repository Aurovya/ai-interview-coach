package com.mirror.agent.usage;

import com.mirror.agent.config.AppConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.LocalDateTime;

/** 模型调用的 Token、耗时和费用明细；写入失败不会影响业务调用。 */
@Slf4j
@Repository
@RequiredArgsConstructor
public class UsageStore {

    private final JdbcTemplate jdbcTemplate;
    private final AppConfig appConfig;

    public void save(UsageRecord record) {
        if (!appConfig.getUsage().isEnabled()) {
            return;
        }
        try {
            jdbcTemplate.update("""
                            INSERT INTO llm_usage_records
                            (user_id, model, status, prompt_tokens, completion_tokens, total_tokens,
                             estimated_cost, duration_ms, created_at)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                            """,
                    record.userId(),
                    record.model(),
                    record.status(),
                    record.promptTokens(),
                    record.completionTokens(),
                    record.totalTokens(),
                    record.estimatedCost(),
                    record.durationMs(),
                    Timestamp.valueOf(record.createdAt())
            );
        } catch (Exception e) {
            log.warn("[Usage] 保存模型用量失败，不影响主流程: {}", e.getMessage());
        }
    }

    public UsageSummary summary(String userId, int days) {
        LocalDateTime cutoff = LocalDateTime.now().minusDays(days);
        return jdbcTemplate.queryForObject("""
                        SELECT COUNT(*) AS call_count,
                               COALESCE(SUM(prompt_tokens), 0) AS prompt_tokens,
                               COALESCE(SUM(completion_tokens), 0) AS completion_tokens,
                               COALESCE(SUM(total_tokens), 0) AS total_tokens,
                               COALESCE(SUM(estimated_cost), 0) AS estimated_cost,
                               COALESCE(AVG(duration_ms), 0) AS average_duration_ms
                        FROM llm_usage_records
                        WHERE user_id = ? AND created_at >= ?
                        """,
                (rs, rowNum) -> new UsageSummary(
                        rs.getLong("call_count"),
                        rs.getLong("prompt_tokens"),
                        rs.getLong("completion_tokens"),
                        rs.getLong("total_tokens"),
                        rs.getDouble("estimated_cost"),
                        rs.getDouble("average_duration_ms")
                ),
                userId,
                Timestamp.valueOf(cutoff)
        );
    }
}
