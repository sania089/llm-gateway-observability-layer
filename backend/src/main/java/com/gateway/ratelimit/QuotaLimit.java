package com.gateway.ratelimit;

/** The limits that count usage over a calendar day or month. */
enum QuotaLimit {

    DAILY_BUDGET(Unit.COST_MICROS, "budget_exceeded", "The daily budget of this API key is used up"),
    MONTHLY_BUDGET(Unit.COST_MICROS, "budget_exceeded", "The monthly budget of this API key is used up"),
    DAILY_TOKEN_BUDGET(Unit.TOKENS, "budget_exceeded", "The daily token budget of this API key is used up"),
    MONTHLY_TOKEN_BUDGET(Unit.TOKENS, "budget_exceeded", "The monthly token budget of this API key is used up"),
    PROVIDER_REQUEST_SHARE(Unit.REQUESTS, "provider_share_exceeded",
            "This API key has used its share of the provider's daily request quota"),
    PROVIDER_TOKEN_SHARE(Unit.TOKENS, "provider_share_exceeded",
            "This API key has used its share of the provider's daily token quota");

    enum Unit {
        REQUESTS, TOKENS, COST_MICROS
    }

    private final Unit unit;
    private final String errorCode;
    private final String message;

    QuotaLimit(Unit unit, String errorCode, String message) {
        this.unit = unit;
        this.errorCode = errorCode;
        this.message = message;
    }

    Unit unit() {
        return unit;
    }

    String errorCode() {
        return errorCode;
    }

    String message() {
        return message;
    }

    String label() {
        return name().toLowerCase();
    }
}
