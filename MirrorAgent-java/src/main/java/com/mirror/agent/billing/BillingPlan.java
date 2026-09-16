package com.mirror.agent.billing;

public record BillingPlan(String code, String name, int credits, int amountFen) {
}