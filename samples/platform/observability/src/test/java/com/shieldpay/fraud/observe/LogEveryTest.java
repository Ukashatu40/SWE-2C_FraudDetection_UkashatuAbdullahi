package com.shieldpay.fraud.observe;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class LogEveryTest {

    @Test
    void oneLinePerKeyAndPeriodWithTheCount() {
        AtomicLong now = new AtomicLong(1_000_000_000L);
        LogEvery every = new LogEvery(Duration.ofSeconds(10), now::get);
        assertThat(every.due("graph/DEADLINE_EXCEEDED")).hasValue(1);
        for (int i = 0; i < 2999; i++) {
            assertThat(every.due("graph/DEADLINE_EXCEEDED")).isEmpty();
        }
        assertThat(every.due("rules/UNAVAILABLE")).hasValue(1); // its own key
        now.addAndGet(Duration.ofSeconds(10).toNanos());
        assertThat(every.due("graph/DEADLINE_EXCEEDED")).isEqualTo(OptionalLong.of(3000));
        assertThat(every.due("graph/DEADLINE_EXCEEDED")).isEmpty();
    }
}
