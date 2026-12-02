package com.b2b.orders.processor.infrastructure.http;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class RetryingExecutorTest {

    private static RetryingExecutor withRandom(double r) {
        return new RetryingExecutor(HttpTestSupport.RETRY, new HttpTestSupport.RecordingMetrics(), d -> { }, () -> r);
    }

    @Test
    void backoffIsExponentialAndCapped() {
        RetryingExecutor noJitter = withRandom(0.5);

        assertThat(noJitter.delayFor(1, null)).isEqualTo(Duration.ofMillis(200));
        assertThat(noJitter.delayFor(2, null)).isEqualTo(Duration.ofMillis(400));
        assertThat(noJitter.delayFor(10, null)).isEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void jitterSpreadsRetriesWithinTwentyPercent() {
        assertThat(withRandom(0.0).delayFor(1, null)).isEqualTo(Duration.ofMillis(160));
        assertThat(withRandom(1.0).delayFor(1, null)).isEqualTo(Duration.ofMillis(240));
    }

    @Test
    void anAcceptedRetryAfterIsNeverShortened() {
        assertThat(withRandom(0.5).delayFor(1, Duration.ofSeconds(1))).isEqualTo(Duration.ofSeconds(1));
    }
}
