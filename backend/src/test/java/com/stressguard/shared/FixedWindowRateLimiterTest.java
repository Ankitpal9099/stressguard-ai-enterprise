package com.stressguard.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.shared.web.FixedWindowRateLimiter;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class FixedWindowRateLimiterTest {

    @Test
    void allowsTheLimitThenRefusesUntilTheWindowEnds() {
        AtomicLong now = new AtomicLong(1_000_000);
        FixedWindowRateLimiter limiter = new FixedWindowRateLimiter(3, 60_000, now::get);

        assertThat(limiter.hit("ip-1").allowed()).isTrue();
        assertThat(limiter.hit("ip-1").allowed()).isTrue();
        assertThat(limiter.hit("ip-1").allowed()).isTrue();
        FixedWindowRateLimiter.Decision refused = limiter.hit("ip-1");
        assertThat(refused.allowed()).isFalse();
        assertThat(refused.retryAfterSeconds()).isBetween(1L, 60L);

        now.addAndGet(60_000); // a new window
        assertThat(limiter.hit("ip-1").allowed()).isTrue();
    }

    @Test
    void keysDoNotInfluenceEachOther() {
        FixedWindowRateLimiter limiter = new FixedWindowRateLimiter(1, 60_000, () -> 5L);

        assertThat(limiter.hit("a").allowed()).isTrue();
        assertThat(limiter.hit("a").allowed()).isFalse();
        assertThat(limiter.hit("b").allowed()).isTrue();
    }

    @Test
    void retryAfterShrinksAsTheWindowPasses() {
        AtomicLong now = new AtomicLong(0);
        FixedWindowRateLimiter limiter = new FixedWindowRateLimiter(1, 60_000, now::get);
        limiter.hit("k");
        long early = limiter.hit("k").retryAfterSeconds();
        now.set(45_000);
        long late = limiter.hit("k").retryAfterSeconds();

        assertThat(late).isLessThan(early);
        assertThat(late).isEqualTo(15);
    }
}
