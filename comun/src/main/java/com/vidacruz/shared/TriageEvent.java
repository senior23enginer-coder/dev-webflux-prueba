package com.vidacruz.shared;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.UUID;

/** Versioned Kafka payload for a patient change. The JSON names and enum values form the public event contract. */
public record TriageEvent(
        @JsonProperty("esquema") int schema,
        @JsonProperty("eventoId") UUID eventId,
        @JsonProperty("pacienteId") UUID patientId,
        long version,
        Instant timestamp,
        @JsonProperty("tipo") String type,
        @JsonProperty("nivel") Level level,
        @JsonProperty("estado") Status status,
        @JsonProperty("escalado") boolean escalated,
        @JsonProperty("correlacion") String correlationId
) {
    public static final String TOPIC = "triaje.eventos";

    public enum Level { CRITICO, URGENTE, URGENTE_2, NO_URGENTE, NO_URGENTE_2 }

    public enum Status { REGISTRADO, EN_CONSULTA, ALTA }
}
