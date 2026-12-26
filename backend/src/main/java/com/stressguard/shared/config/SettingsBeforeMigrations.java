package com.stressguard.shared.config;

import org.springframework.boot.flyway.autoconfigure.FlywayConfigurationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Makes the application check its own settings BEFORE it changes the database.
 *
 * <p>Without this, Spring started the migrations first and only afterwards created the beans that read the
 * settings. A missing or too short signing secret was therefore found only after the database had already been
 * migrated: the start failed, but not cleanly. Taking {@link StressGuardProperties} as a parameter here forces
 * Spring to bind and validate every setting before it builds the migration runner (the customizer is part of
 * building it). A bad setting now stops the start while the database is still untouched.
 */
@Configuration(proxyBeanMethods = false)
class SettingsBeforeMigrations {

    @Bean
    FlywayConfigurationCustomizer validatedSettingsComeFirst(StressGuardProperties validated) {
        // Nothing to change in the migration configuration. Having the parameter is the whole point.
        return configuration -> {
        };
    }
}
