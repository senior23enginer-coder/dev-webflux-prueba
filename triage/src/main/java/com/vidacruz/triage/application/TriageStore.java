package com.vidacruz.triage.application;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.vidacruz.shared.TriageEvent.Status;
import com.vidacruz.shared.TriageEvent.Level;
import com.vidacruz.triage.domain.Patient;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Reactive persistence port for patients, audit entries, escalation alerts, and hourly reports. */
public interface TriageStore {
    <T> Mono<T> inTransaction(Mono<T> operation);

    Mono<Void> insert(Patient patient);

    Mono<Patient> find(UUID id, boolean forUpdate);

    Mono<Void> updateStatus(UUID id, Status status, Instant statusSince, long version);

    Mono<Void> appendAudit(AuditEntry entry);

    // Persiste el flag y su auditoría en la misma transacción, solo si el paciente sigue siendo elegible.
    Mono<Integer> escalateOverdue(Instant now, String correlationId);

    Flux<EscalationAlert> alerts(long cursor);

    Flux<HourlyReport> report(OffsetDateTime from, OffsetDateTime to);

    record AuditEntry(UUID patientId, long version, Instant timestamp, String type, Level level,
                     Status previousStatus, Status newStatus, boolean escalated, String correlationId) {}

    record EscalationAlert(
            long cursor,
            @JsonProperty("eventoId") UUID eventId,
            @JsonProperty("pacienteId") UUID patientId,
            @JsonProperty("nivel") Level level,
            Instant timestamp
    ) {}

    record HourlyReport(
            @JsonProperty("hora") Instant hour,
            @JsonProperty("totalRegistrados") long totalRegistered,
            @JsonProperty("porNivel") Map<Level, Long> byLevel,
            @JsonProperty("esperaPromedioMinutos") Double averageWaitMinutes,
            @JsonProperty("esperaP95Minutos") Double p95WaitMinutes
    ) {}
}
