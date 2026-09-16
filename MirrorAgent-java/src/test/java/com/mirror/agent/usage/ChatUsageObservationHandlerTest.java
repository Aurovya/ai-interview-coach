package com.mirror.agent.usage;

import com.mirror.agent.config.AppConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.observation.ChatModelObservationContext;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class ChatUsageObservationHandlerTest {

    @AfterEach
    void clear() {
        UsageContext.clear();
    }

    @Test
    void recordsActualTokensDurationAndConfiguredCost() {
        AppConfig config = new AppConfig();
        config.getUsage().setInputPricePerMillion(2.0);
        config.getUsage().setOutputPricePerMillion(8.0);
        UsageStore store = mock(UsageStore.class);
        ChatUsageObservationHandler handler = new ChatUsageObservationHandler(store, config);

        ChatResponse response = ChatResponse.builder()
                .metadata(ChatResponseMetadata.builder()
                        .model("qwen-plus")
                        .usage(new DefaultUsage(1000, 500, 1500))
                        .build())
                .generations(List.of())
                .build();
        ChatModelObservationContext context = ChatModelObservationContext.builder()
                .prompt(new Prompt("hello"))
                .provider("dashscope")
                .build();
        context.setResponse(response);

        handler.onStart(context);
        UsageContext.runAs("alice", () -> handler.onStop(context));

        org.mockito.ArgumentCaptor<UsageRecord> captor = org.mockito.ArgumentCaptor.forClass(UsageRecord.class);
        verify(store).save(captor.capture());
        UsageRecord record = captor.getValue();
        org.assertj.core.api.Assertions.assertThat(record.userId()).isEqualTo("alice");
        org.assertj.core.api.Assertions.assertThat(record.model()).isEqualTo("qwen-plus");
        org.assertj.core.api.Assertions.assertThat(record.promptTokens()).isEqualTo(1000);
        org.assertj.core.api.Assertions.assertThat(record.completionTokens()).isEqualTo(500);
        org.assertj.core.api.Assertions.assertThat(record.totalTokens()).isEqualTo(1500);
        org.assertj.core.api.Assertions.assertThat(record.estimatedCost()).isEqualTo(0.006);
    }
}
