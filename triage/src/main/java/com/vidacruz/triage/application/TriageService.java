package com.vidacruz.triage.application;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.vidacruz.shared.TriageEvent.Status;
import com.vidacruz.shared.TriageEvent.Level;
import com.vidacruz.triage.application.TriageStore.EscalationAlert;
import com.vidacruz.triage.application.TriageStore.AuditEntry;
import com.vidacruz.triage.application.TriageStore.HourlyReport;
import com.vidacruz.triage.domain.TriageClassifier;
import com.vidacruz.triage.domain.Patient;
import com.vidacruz.triage.domain.PatientRegistration;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Coordinates registration, clinical transitions, escalation, and report queries. */
public final class TriageService {
    private final TriageStore data;
    private final TriageClassifier classifier;
    private final Clock clock;
    private final MeterRegistry metrics;
    private final Map<Level, Integer> sla;

    public TriageService(TriageStore data, TriageClassifier classifier, Clock clock, MeterRegistry metrics,
                         Map<Level, Integer> sla) {
        this.data = data;
        this.classifier = classifier;
        this.clock = clock;
        this.metrics = metrics;
        this.sla = Map.copyOf(sla);
        if (sla.size() != Level.values().length || sla.values().stream().anyMatch(minutes -> minutes <= 0)) {
            throw new IllegalArgumentException("Cada nivel requiere un SLA mayor que cero");
        }
    }

    /** Persists the classification and its first audit entry in one transaction. */
    public Mono<RegistrationResult> register(PatientRegistration registration, String correlationId) {
        if (registration.diastolicPressure() >= registration.systolicPressure()) {
            return Mono.error(new ClinicalError(Reason.INVALID_INPUT,
                    "presionDiastolica debe ser menor que presionSistolica"));
        }
        Level level = classifier.classify(registration);
        int minutes = sla.get(level);
        UUID id = UUID.randomUUID();
        Instant now = clock.instant();
        var patient = new Patient(id, registration, level, minutes, Status.REGISTRADO, false, now, now, 1);
        var auditEntry = new AuditEntry(id, patient.version(), now, "paciente_registrado", level,
                null, patient.status(), false, correlationId);
        return data.inTransaction(data.insert(patient).then(data.appendAudit(auditEntry)))
                .then(Mono.fromSupplier(() -> {
                    metrics.counter("triage.clasificaciones", "nivel", level.name()).increment();
                    return new RegistrationResult(id, level, minutes, patient.status(), now);
                }));
    }

    public Mono<PatientDetails> find(UUID id) {
        return patient(id, false).map(patient -> details(patient, clock.instant()));
    }

    /** Locks the current patient state, validates the transition, and appends its audit entry atomically. */
    public Mono<PatientDetails> changeStatus(UUID id, Status next, String correlationId) {
        return data.inTransaction(patient(id, true).flatMap(patient -> {
            if (!Patient.allows(patient.status(), next)) {
                return Mono.error(new ClinicalError(Reason.INVALID_TRANSITION,
                        "Transición inválida de " + patient.status() + " a " + next));
            }
            Instant now = clock.instant();
            long version = patient.version() + 1;
            String type = next == Status.ALTA ? "paciente_alta" : "paciente_en_consulta";
            return data.updateStatus(id, next, now, version)
                    .then(data.appendAudit(new AuditEntry(id, version, now, type, patient.level(),
                            patient.status(), next, patient.escalated(), correlationId)))
                    .thenReturn(new PatientDetails(id, patient.data(), patient.level(), patient.slaMinutes(), next,
                            patient.escalated(), patient.registeredAt(), 0));
        }));
    }

    public Mono<Void> escalateOverdue() {
        return data.escalateOverdue(clock.instant(), UUID.randomUUID().toString())
                .doOnNext(count -> {
                    if (count > 0) {
                        metrics.counter("triage.escalamientos").increment(count);
                    }
                }).then();
    }

    public Flux<EscalationAlert> alerts(long cursor) {
        return data.alerts(cursor);
    }

    /** Returns hourly aggregates for a half-open registration time range. */
    public Flux<HourlyReport> report(OffsetDateTime from, OffsetDateTime to) {
        if (!to.isAfter(from)) {
            return Flux.error(new ClinicalError(Reason.INVALID_INPUT, "hasta debe ser posterior a desde"));
        }
        return data.report(from, to);
    }

    private Mono<Patient> patient(UUID id, boolean forUpdate) {
        return data.find(id, forUpdate)
                .switchIfEmpty(Mono.error(new ClinicalError(Reason.NOT_FOUND, "Paciente no encontrado")));
    }

    private static PatientDetails details(Patient patient, Instant now) {
        long seconds = Math.max(0, Duration.between(patient.statusSince(), now).getSeconds());
        return new PatientDetails(patient.id(), patient.data(), patient.level(), patient.slaMinutes(), patient.status(),
                patient.escalated(), patient.registeredAt(), seconds);
    }

    public record RegistrationResult(
            UUID id,
            @JsonProperty("nivel") Level level,
            @JsonProperty("slaMinutos") int slaMinutes,
            @JsonProperty("estado") Status status,
            @JsonProperty("fechaRegistro") Instant registeredAt
    ) {}

    public record PatientDetails(
            UUID id,
            @JsonProperty("datos") PatientRegistration data,
            @JsonProperty("nivel") Level level,
            @JsonProperty("slaMinutos") int slaMinutes,
            @JsonProperty("estado") Status status,
            @JsonProperty("escalado") boolean escalated,
            @JsonProperty("fechaRegistro") Instant registeredAt,
            @JsonProperty("segundosEstadoActual") long secondsInCurrentStatus
    ) {}

    public enum Reason { INVALID_INPUT, NOT_FOUND, INVALID_TRANSITION }

    public static final class ClinicalError extends RuntimeException {
        private final Reason reason;

        public ClinicalError(Reason reason, String message) {
            super(message);
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }
    }
}
