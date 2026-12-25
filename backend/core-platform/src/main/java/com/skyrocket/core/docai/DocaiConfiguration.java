package com.skyrocket.core.docai;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/**
 * Lecteur des pièces ({@code skyrocket.docai.provider}) : {@code specimen} pour le développement et les tests ;
 * sans lecteur ({@code none}), chaque lecture échoue et les pièces finissent à vérifier. Le worker ne tourne qu'avec
 * {@code skyrocket.docai.worker.enabled=true}.
 */
@Configuration(proxyBeanMethods = false)
class DocaiConfiguration {

    @Bean
    @ConditionalOnProperty(name = "skyrocket.docai.provider", havingValue = "specimen")
    SpecimenDocumentUnderstanding specimenDocumentUnderstanding() {
        return new SpecimenDocumentUnderstanding();
    }

    @Bean
    @ConditionalOnMissingBean(DocumentUnderstandingPort.class)
    UnavailableDocumentUnderstanding unavailableDocumentUnderstanding() {
        return new UnavailableDocumentUnderstanding();
    }

    /** Lecture et décision des pièces toutes les {@code skyrocket.docai.worker.interval}. */
    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ConditionalOnProperty(name = "skyrocket.docai.worker.enabled", havingValue = "true")
    static class WorkerSchedule implements SchedulingConfigurer {

        private final DocaiWorker worker;
        private final DocaiProperties properties;

        WorkerSchedule(DocaiWorker worker, DocaiProperties properties) {
            this.worker = worker;
            this.properties = properties;
        }

        @Override
        public void configureTasks(ScheduledTaskRegistrar registrar) {
            registrar.addFixedDelayTask(worker::runOnce, properties.worker().interval());
        }
    }
}
