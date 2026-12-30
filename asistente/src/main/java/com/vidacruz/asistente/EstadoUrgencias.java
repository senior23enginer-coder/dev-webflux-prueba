package com.vidacruz.asistente;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.vidacruz.comun.EventoTriage;
import com.vidacruz.comun.EventoTriage.Estado;
import com.vidacruz.comun.EventoTriage.Nivel;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.stereotype.Component;
import org.springframework.util.backoff.FixedBackOff;
import reactor.core.publisher.Mono;

@Component
class EstadoUrgencias {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(EstadoUrgencias.class);
    private static final String CONTEOS = "{urgencias}:conteos";
    private static final RedisScript<Long> REPRODUCIR = RedisScript.of("""
            local version = redis.call('HGET', KEYS[1], 'version')
            if version and tonumber(version) >= tonumber(ARGV[1]) then return 0 end
            local previo = redis.call('HGET', KEYS[1], 'nivelActivo')
            local siguiente = ARGV[2]
            if previo and previo ~= '' and previo ~= siguiente then
                redis.call('HINCRBY', KEYS[2], previo, -1)
            end
            if siguiente ~= '' and previo ~= siguiente then
                redis.call('HINCRBY', KEYS[2], siguiente, 1)
            end
            redis.call('HSET', KEYS[1], 'version', ARGV[1], 'nivelActivo', siguiente)
            return 1
            """, Long.class);

    private final ReactiveStringRedisTemplate redis;
    private final ObjectMapper json;

    EstadoUrgencias(ReactiveStringRedisTemplate redis, ObjectMapper json) {
        this.redis = redis;
        this.json = json;
    }

    @Bean
    DefaultErrorHandler reintentosKafka() {
        return new DefaultErrorHandler(new FixedBackOff(2000, FixedBackOff.UNLIMITED_ATTEMPTS));
    }

    @KafkaListener(topics = EventoTriage.TOPIC)
    public Mono<Void> consumir(String contenido) {
        return Mono.fromCallable(() -> json.readValue(contenido, EventoTriage.class))
                .flatMap(evento -> {
                    if (evento.esquema() != 1 || evento.version() < 1 || evento.pacienteId() == null
                            || evento.estado() == null || evento.nivel() == null) {
                        return Mono.error(new IllegalArgumentException("Evento de triaje inválido"));
                    }
                    return redis.execute(REPRODUCIR,
                                    List.of("{urgencias}:paciente:" + evento.pacienteId(), CONTEOS),
                                    List.of(Long.toString(evento.version()),
                                            evento.estado() == Estado.ALTA ? "" : evento.nivel().name()))
                            .doOnNext(aplicado -> LOG.atInfo().addKeyValue("evento", evento.tipo())
                                    .addKeyValue("correlacion", evento.correlacion()).addKeyValue("aplicado", aplicado == 1)
                                    .log("Evento procesado")).single();
                }).then();
    }

    Mono<Map<Nivel, Long>> conteos() {
        return redis.<String, String>opsForHash().entries(CONTEOS).collectMap(Map.Entry::getKey, Map.Entry::getValue)
                .map(guardados -> {
                    Map<Nivel, Long> conteos = new EnumMap<>(Nivel.class);
                    for (Nivel nivel : Nivel.values()) {
                        conteos.put(nivel, Long.parseLong(guardados.getOrDefault(nivel.name(), "0")));
                    }
                    return conteos;
                });
    }
}
