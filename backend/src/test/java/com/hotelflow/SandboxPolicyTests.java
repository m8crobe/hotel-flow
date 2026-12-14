package com.hotelflow;

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;

import java.time.Duration;

class SandboxPolicyTests {
    @Test
    void defaultWindowIs336HoursAfterTheLatestActivity() {
        var policy =
                Binder.get(new MockEnvironment())
                        .bindOrCreate("hotel.sandbox", SandboxPolicy.class);
        assertThat(policy.ttlSeconds()).isEqualTo(336L * 3600);
        assertThat(policy.maxActive()).isEqualTo(100);
        assertThat(policy.limitBeforeAdmission()).isEqualTo(99);
    }

    @Test
    void oneSlotAndMisconfiguration() {
        assertThat(new SandboxPolicy(Duration.ofDays(14), 1).limitBeforeAdmission()).isZero();
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new SandboxPolicy(Duration.ofDays(14), 0));
        assertThatIllegalArgumentException().isThrownBy(() -> new SandboxPolicy(Duration.ZERO, 10));
    }
}
