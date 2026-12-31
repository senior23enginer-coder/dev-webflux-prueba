package com.vidacruz.assistant.adapter.redis;

import com.vidacruz.assistant.application.EmergencyStatus;
import com.vidacruz.shared.TriageEvent.Level;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/** Updates the per-patient version and active counts atomically in Redis. */
@Component
class RedisEmergencyProjection implements EmergencyStatus.Projection {
    private static final String COUNTS = "{urgencias}:conteos";
    private static final RedisScript<Long> APPLY_EVENT = RedisScript.of("""
            local version = redis.call('HGET', KEYS[1], 'version')
            if version and tonumber(version) >= tonumber(ARGV[1]) then return 0 end
            local previous = redis.call('HGET', KEYS[1], 'nivelActivo')
            local nextLevel = ARGV[2]
            if previous and previous ~= '' and previous ~= nextLevel then
                redis.call('HINCRBY', KEYS[2], previous, -1)
            end
            if nextLevel ~= '' and previous ~= nextLevel then
                redis.call('HINCRBY', KEYS[2], nextLevel, 1)
            end
            redis.call('HSET', KEYS[1], 'version', ARGV[1], 'nivelActivo', nextLevel)
            return 1
            """, Long.class);

    private final ReactiveStringRedisTemplate redis;

    RedisEmergencyProjection(ReactiveStringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public Mono<Boolean> update(UUID patientId, long version, Optional<Level> activeLevel) {
        return redis.execute(APPLY_EVENT, List.of("{urgencias}:paciente:" + patientId, COUNTS),
                        List.of(Long.toString(version), activeLevel.map(Level::name).orElse("")))
                .single().map(applied -> applied == 1);
    }

    @Override
    public Mono<Map<Level, Long>> counts() {
        return redis.<String, String>opsForHash().entries(COUNTS).collectMap(Map.Entry::getKey, Map.Entry::getValue)
                .map(guardados -> {
                    Map<Level, Long> counts = new EnumMap<>(Level.class);
                    for (Level level : Level.values()) {
                        counts.put(level, Long.parseLong(guardados.getOrDefault(level.name(), "0")));
                    }
                    return counts;
                });
    }
}
