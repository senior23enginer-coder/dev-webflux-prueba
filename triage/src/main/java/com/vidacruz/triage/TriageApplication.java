package com.vidacruz.triage;

import com.vidacruz.shared.TriageEvent.Level;
import com.vidacruz.triage.application.PublishEvents;
import com.vidacruz.triage.application.TriageService;
import com.vidacruz.triage.application.TriageStore;
import com.vidacruz.triage.domain.TriageClassifier;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.ReactiveTransactionManager;
import org.springframework.transaction.reactive.TransactionalOperator;

/** Wires the triage use cases to their adapters and starts the scheduled workflows. */
@SpringBootApplication(scanBasePackages = {"com.vidacruz.triage", "com.vidacruz.shared"})
@EnableScheduling
public class TriageApplication {
    public static void main(String[] args) {
        SpringApplication.run(TriageApplication.class, args);
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    TransactionalOperator transactions(ReactiveTransactionManager gestor) {
        return TransactionalOperator.create(gestor);
    }

    @Bean
    TriageService triage(TriageStore data, Clock clock, MeterRegistry metrics,
                         @Value("${app.sla.critico}") int critical, @Value("${app.sla.urgente}") int urgent,
                         @Value("${app.sla.urgente-2}") int urgent2, @Value("${app.sla.no-urgente}") int nonUrgent,
                         @Value("${app.sla.no-urgente-2}") int nonUrgent2) {
        return new TriageService(data, new TriageClassifier(), clock, metrics, Map.of(
                Level.CRITICO, critical, Level.URGENTE, urgent, Level.URGENTE_2, urgent2,
                Level.NO_URGENTE, nonUrgent, Level.NO_URGENTE_2, nonUrgent2));
    }

    @Bean
    PublishEvents publishEvents(PublishEvents.Outbox outbox, PublishEvents.Publisher publisher) {
        return new PublishEvents(outbox, publisher);
    }
}
