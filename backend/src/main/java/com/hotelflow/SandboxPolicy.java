package com.hotelflow;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

@ConfigurationProperties("hotel.sandbox")
public record SandboxPolicy(@DefaultValue("14d") Duration ttl, @DefaultValue("100") int maxActive) {

    public SandboxPolicy {
        if (ttl.isNegative() || ttl.isZero() || ttl.getNano() != 0) {
            throw new IllegalArgumentException("hotel.sandbox.ttl은 양의 정수 초 단위여야 합니다.");
        }
        if (maxActive < 1) {
            throw new IllegalArgumentException("hotel.sandbox.max-active는 1 이상이어야 합니다.");
        }
    }

    public long ttlSeconds() {
        return ttl.toSeconds();
    }

    public int limitBeforeAdmission() {
        return maxActive - 1;
    }
}
