package com.mirror.agent.usage;

import java.util.function.Supplier;

/** 在一次业务调用内传递用量归属用户，供跨线程的模型 Observation 使用。 */
public final class UsageContext {

    private static final ThreadLocal<String> CURRENT_USER = new ThreadLocal<>();

    private UsageContext() {
    }

    public static String currentUserId() {
        return CURRENT_USER.get();
    }

    public static void setUserId(String userId) {
        if (userId == null || userId.isBlank()) {
            CURRENT_USER.remove();
        } else {
            CURRENT_USER.set(userId);
        }
    }

    public static void clear() {
        CURRENT_USER.remove();
    }

    public static void runAs(String userId, Runnable action) {
        String previous = CURRENT_USER.get();
        setUserId(userId);
        try {
            action.run();
        } finally {
            restore(previous);
        }
    }

    public static <T> T callAs(String userId, Supplier<T> action) {
        String previous = CURRENT_USER.get();
        setUserId(userId);
        try {
            return action.get();
        } finally {
            restore(previous);
        }
    }

    private static void restore(String previous) {
        if (previous == null) {
            CURRENT_USER.remove();
        } else {
            CURRENT_USER.set(previous);
        }
    }
}