package com.vidacruz.asistente.adaptador.redis;

import com.vidacruz.asistente.aplicacion.EstadoUrgencias;
import com.vidacruz.comun.EventoTriage.Nivel;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
class RedisUrgencias implements EstadoUrgencias.Proyeccion {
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

    RedisUrgencias(ReactiveStringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public Mono<Boolean> actualizar(UUID pacienteId, long version, Optional<Nivel> nivelActivo) {
        return redis.execute(REPRODUCIR, List.of("{urgencias}:paciente:" + pacienteId, CONTEOS),
                        List.of(Long.toString(version), nivelActivo.map(Nivel::name).orElse("")))
                .single().map(aplicado -> aplicado == 1);
    }

    @Override
    public Mono<Map<Nivel, Long>> conteos() {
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
