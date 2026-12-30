package com.vidacruz.triage.adaptador.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.vidacruz.comun.EventoTriage;
import com.vidacruz.triage.aplicacion.PublicarEventos;
import org.apache.kafka.clients.admin.NewTopic;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

@Component
class KafkaEventos implements PublicarEventos.Emisor {
    private static final Logger LOG = LoggerFactory.getLogger(KafkaEventos.class);
    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper json;

    KafkaEventos(KafkaTemplate<String, String> kafka, ObjectMapper json) {
        this.kafka = kafka;
        this.json = json;
    }

    @Bean
    NewTopic eventosTriage() {
        return new NewTopic(EventoTriage.TOPIC, 3, (short) 1);
    }

    @Override
    public Mono<Void> enviar(EventoTriage evento) {
        return Mono.fromCallable(() -> json.writeValueAsString(evento))
                .flatMap(datos -> Mono.fromFuture(kafka.send(EventoTriage.TOPIC, evento.pacienteId().toString(), datos)))
                .subscribeOn(Schedulers.boundedElastic())
                .doOnSuccess(resultado -> LOG.atInfo().addKeyValue("evento", evento.tipo())
                        .addKeyValue("correlacion", evento.correlacion()).log("Evento confirmado por Kafka"))
                .then();
    }
}
