package com.vidacruz.assistant.adapter.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.vidacruz.assistant.application.EmergencyStatus;
import com.vidacruz.shared.TriageEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.stereotype.Component;
import org.springframework.util.backoff.FixedBackOff;
import reactor.core.publisher.Mono;

/** Consumes triage events and acknowledges successful processing after the projection update. */
@Component
class KafkaTriageConsumer {
    private static final Logger LOG = LoggerFactory.getLogger(KafkaTriageConsumer.class);
    private final EmergencyStatus emergencyStatus;
    private final ObjectMapper json;

    KafkaTriageConsumer(EmergencyStatus emergencyStatus, ObjectMapper json) {
        this.emergencyStatus = emergencyStatus;
        this.json = json;
    }

    @Bean
    DefaultErrorHandler kafkaRetryHandler() {
        return new DefaultErrorHandler(new FixedBackOff(2000, FixedBackOff.UNLIMITED_ATTEMPTS));
    }

    @KafkaListener(topics = TriageEvent.TOPIC)
    public Mono<Void> consume(String content) {
        return Mono.fromCallable(() -> json.readValue(content, TriageEvent.class))
                .flatMap(event -> emergencyStatus.apply(event)
                        .doOnNext(applied -> LOG.atInfo().addKeyValue("evento", event.type())
                                .addKeyValue("correlacion", event.correlationId()).addKeyValue("aplicado", applied)
                                .log("Evento procesado")))
                .then();
    }
}
