package com.vidacruz.triage.adapter.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.vidacruz.shared.TriageEvent;
import com.vidacruz.triage.application.PublishEvents;
import org.apache.kafka.clients.admin.NewTopic;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** Publishes patient changes under the patient ID key. Producer calls run off the event loop. */
@Component
class KafkaEventPublisher implements PublishEvents.Publisher {
    private static final Logger LOG = LoggerFactory.getLogger(KafkaEventPublisher.class);
    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper json;

    KafkaEventPublisher(KafkaTemplate<String, String> kafka, ObjectMapper json) {
        this.kafka = kafka;
        this.json = json;
    }

    @Bean
    NewTopic triageEvents() {
        return new NewTopic(TriageEvent.TOPIC, 3, (short) 1);
    }

    @Override
    public Mono<Void> send(TriageEvent event) {
        return Mono.fromCallable(() -> json.writeValueAsString(event))
                .flatMap(data -> Mono.fromFuture(kafka.send(TriageEvent.TOPIC, event.patientId().toString(), data)))
                .subscribeOn(Schedulers.boundedElastic())
                .doOnSuccess(resultado -> LOG.atInfo().addKeyValue("evento", event.type())
                        .addKeyValue("correlacion", event.correlationId()).log("Evento confirmado por Kafka"))
                .then();
    }
}
