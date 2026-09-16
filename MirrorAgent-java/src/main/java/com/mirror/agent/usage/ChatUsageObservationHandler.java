package com.mirror.agent.usage;

import com.mirror.agent.config.AppConfig;
import io.micrometer.observation.ObservationHandler;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.observation.ChatModelObservationContext;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/** 通过 Spring AI Observation 统一采集每次 ChatModel 调用的真实 Token 和耗时。 */
@Component
@RequiredArgsConstructor
public class ChatUsageObservationHandler implements ObservationHandler<ChatModelObservationContext> {

    private static final String START_NANOS = "mirror.usage.start-nanos";
    private static final String RECORDED = "mirror.usage.recorded";

    private final UsageStore usageStore;
    private final AppConfig appConfig;

    @Override
    public void onStart(ChatModelObservationContext context) {
        context.put(START_NANOS, System.nanoTime());
    }

    @Override
    public void onError(ChatModelObservationContext context) {
        save(context, "error");
    }

    @Override
    public void onStop(ChatModelObservationContext context) {
        save(context, context.getError() == null ? "success" : "error");
    }

    @Override
    public boolean supportsContext(io.micrometer.observation.Observation.Context context) {
        return context instanceof ChatModelObservationContext;
    }

    private void save(ChatModelObservationContext context, String status) {
        if (!appConfig.getUsage().isEnabled() || Boolean.TRUE.equals(context.get(RECORDED))) {
            return;
        }
        context.put(RECORDED, true);

        ChatResponse response = context.getResponse();
        Usage usage = response != null && response.getMetadata() != null
                ? response.getMetadata().getUsage() : null;
        int promptTokens = tokenCount(usage == null ? null : usage.getPromptTokens());
        int completionTokens = tokenCount(usage == null ? null : usage.getCompletionTokens());
        int totalTokens = tokenCount(usage == null ? null : usage.getTotalTokens());
        if (totalTokens == 0) {
            totalTokens = promptTokens + completionTokens;
        }

        String model = response != null && response.getMetadata() != null
                && response.getMetadata().getModel() != null
                ? response.getMetadata().getModel() : "unknown";
        String userId = UsageContext.currentUserId();
        long durationMs = durationMs(context);
        double estimatedCost = promptTokens / 1_000_000.0 * appConfig.getUsage().getInputPricePerMillion()
                + completionTokens / 1_000_000.0 * appConfig.getUsage().getOutputPricePerMillion();

        usageStore.save(new UsageRecord(
                userId == null ? "system" : userId,
                model,
                status,
                promptTokens,
                completionTokens,
                totalTokens,
                estimatedCost,
                durationMs,
                LocalDateTime.now()
        ));
    }

    private static int tokenCount(Integer value) {
        return value == null ? 0 : Math.max(0, value);
    }

    private static long durationMs(ChatModelObservationContext context) {
        Long startNanos = context.get(START_NANOS);
        if (startNanos == null) {
            return 0L;
        }
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }
}