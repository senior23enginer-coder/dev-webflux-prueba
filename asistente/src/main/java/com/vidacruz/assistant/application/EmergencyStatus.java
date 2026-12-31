package com.vidacruz.assistant.application;

import com.vidacruz.shared.TriageEvent;
import com.vidacruz.shared.TriageEvent.Status;
import com.vidacruz.shared.TriageEvent.Level;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import reactor.core.publisher.Mono;

/** Projects active patient counts from versioned triage events, independently of the triage HTTP API. */
public record EmergencyStatus(Projection projection) {
    public Mono<Boolean> apply(TriageEvent event) {
        if (event.schema() != 1 || event.version() < 1 || event.patientId() == null
                || event.status() == null || event.level() == null) {
            return Mono.error(new IllegalArgumentException("Evento de triaje inválido"));
        }
        Optional<Level> activo = event.status() == Status.ALTA ? Optional.empty() : Optional.of(event.level());
        return projection.update(event.patientId(), event.version(), activo);
    }

    public Mono<Map<Level, Long>> counts() {
        return projection.counts();
    }

    public interface Projection {
        /** Applies a newer patient version exactly once and returns whether the projection changed. */
        Mono<Boolean> update(UUID patientId, long version, Optional<Level> activeLevel);

        Mono<Map<Level, Long>> counts();
    }
}
