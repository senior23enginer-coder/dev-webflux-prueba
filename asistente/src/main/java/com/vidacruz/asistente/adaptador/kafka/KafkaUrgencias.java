package com.vidacruz.asistente.adaptador.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.vidacruz.asistente.aplicacion.EstadoUrgencias;
import com.vidacruz.comun.EventoTriage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.stereotype.Component;
import org.springframework.util.backoff.FixedBackOff;
import reactor.core.publisher.Mono;

@Component
class KafkaUrgencias {
    private static final Logger LOG = LoggerFactory.getLogger(KafkaUrgencias.class);
    private final EstadoUrgencias urgencias;
    private final ObjectMapper json;

    KafkaUrgencias(EstadoUrgencias urgencias, ObjectMapper json) {
        this.urgencias = urgencias;
        this.json = json;
    }

    @Bean
    DefaultErrorHandler reintentosKafka() {
        return new DefaultErrorHandler(new FixedBackOff(2000, FixedBackOff.UNLIMITED_ATTEMPTS));
    }

    @KafkaListener(topics = EventoTriage.TOPIC)
    public Mono<Void> consumir(String contenido) {
        return Mono.fromCallable(() -> json.readValue(contenido, EventoTriage.class))
                .flatMap(evento -> urgencias.aplicar(evento)
                        .doOnNext(aplicado -> LOG.atInfo().addKeyValue("evento", evento.tipo())
                                .addKeyValue("correlacion", evento.correlacion()).addKeyValue("aplicado", aplicado)
                                .log("Evento procesado")))
                .then();
    }
}
