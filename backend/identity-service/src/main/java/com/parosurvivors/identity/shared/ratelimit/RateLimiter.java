package com.parosurvivors.identity.shared.ratelimit;

public interface RateLimiter {
    RateLimitDecision tryConsume(String policy, String scope, String identifier);
}
