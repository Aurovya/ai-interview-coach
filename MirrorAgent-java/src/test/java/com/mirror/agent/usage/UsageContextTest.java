package com.mirror.agent.usage;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class UsageContextTest {

    @AfterEach
    void clear() {
        UsageContext.clear();
    }

    @Test
    void propagatesAndRestoresUser() {
        UsageContext.runAs("outer", () -> {
            assertThat(UsageContext.currentUserId()).isEqualTo("outer");
            String nested = UsageContext.callAs("inner", UsageContext::currentUserId);
            assertThat(nested).isEqualTo("inner");
            assertThat(UsageContext.currentUserId()).isEqualTo("outer");
        });
        assertThat(UsageContext.currentUserId()).isNull();
    }
}