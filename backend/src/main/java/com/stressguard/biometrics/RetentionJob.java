package com.stressguard.biometrics;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Runs the retention rules on a schedule (default: every day at 03:30 server time, see stressguard.retention.cron).
 * Switch it off with stressguard.retention.enabled=false, for example on all but one server; running it on several
 * servers at once is harmless but wasteful.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(prefix = "stressguard.retention", name = "enabled", havingValue = "true", matchIfMissing = true)
class RetentionJob {

    private final RetentionService retention;

    RetentionJob(RetentionService retention) {
        this.retention = retention;
    }

    @Scheduled(cron = "${stressguard.retention.cron:0 30 3 * * *}")
    void run() {
        retention.run();
    }
}
