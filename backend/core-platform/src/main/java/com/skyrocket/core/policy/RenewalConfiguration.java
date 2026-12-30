package com.skyrocket.core.policy;

import java.time.LocalDate;
import java.time.ZoneOffset;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.CronTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.scheduling.support.CronTrigger;

/**
 * Tâche quotidienne des renouvellements ({@code skyrocket.renewals.sweep.enabled=true}), à l'heure
 * {@code skyrocket.renewals.sweep.cron} en UTC, sur la date UTC du jour.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "skyrocket.renewals.sweep.enabled", havingValue = "true")
class RenewalConfiguration implements SchedulingConfigurer {

    private final RenewalSweep sweep;
    private final RenewalProperties properties;

    RenewalConfiguration(RenewalSweep sweep, RenewalProperties properties) {
        this.sweep = sweep;
        this.properties = properties;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addCronTask(new CronTask(() -> sweep.sweep(LocalDate.now(ZoneOffset.UTC)),
                new CronTrigger(properties.sweep().cron(), ZoneOffset.UTC)));
    }
}
