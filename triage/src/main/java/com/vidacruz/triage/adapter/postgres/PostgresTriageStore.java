package com.vidacruz.triage.adapter.postgres;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.vidacruz.shared.TriageEvent;
import com.vidacruz.shared.TriageEvent.Status;
import com.vidacruz.shared.TriageEvent.Level;
import com.vidacruz.triage.application.PublishEvents;
import com.vidacruz.triage.application.TriageStore;
import com.vidacruz.triage.domain.Patient;
import com.vidacruz.triage.domain.PatientRegistration;
import io.r2dbc.spi.Row;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Implements the triage ports using R2DBC. Row locks protect changes and outbox ordering. */
@Repository
class PostgresTriageStore implements TriageStore, PublishEvents.Outbox {
    private final DatabaseClient db;
    private final TransactionalOperator tx;
    private final ObjectMapper json;

    PostgresTriageStore(DatabaseClient db, TransactionalOperator tx, ObjectMapper json) {
        this.db = db;
        this.tx = tx;
        this.json = json;
    }

    @Override
    public <T> Mono<T> inTransaction(Mono<T> operation) {
        return tx.transactional(operation);
    }

    @Override
    public Mono<Void> insert(Patient patient) {
        OffsetDateTime registration = utc(patient.registeredAt());
        return db.sql("""
                INSERT INTO paciente (id, datos, nivel, sla_minutos, estado, fecha_registro, desde_estado, vence, version)
                VALUES (:id, CAST(:datos AS jsonb), :nivel, :sla, :estado, :registro, :desdeEstado, :vence, :version)
                """).bind("id", patient.id()).bind("datos", serialize(patient.data()))
                .bind("nivel", patient.level().name()).bind("sla", patient.slaMinutes())
                .bind("estado", patient.status().name()).bind("registro", registration)
                .bind("desdeEstado", utc(patient.statusSince())).bind("vence", registration.plusMinutes(patient.slaMinutes()))
                .bind("version", patient.version()).fetch().rowsUpdated().then();
    }

    @Override
    public Mono<Void> updateStatus(UUID id, Status status, Instant statusSince, long version) {
        return db.sql("""
                UPDATE paciente SET estado = :estado, desde_estado = :ahora, version = :version WHERE id = :id
                """).bind("estado", status.name()).bind("ahora", utc(statusSince))
                .bind("version", version).bind("id", id).fetch().rowsUpdated().then();
    }

    @Override
    public Mono<Integer> escalateOverdue(Instant instant, String correlationId) {
        OffsetDateTime now = utc(instant);
        return tx.transactional(db.sql("SELECT pg_try_advisory_xact_lock(11235813) AS adquirido")
                        .map((row, meta) -> Boolean.TRUE.equals(row.get("adquirido", Boolean.class))).one()
                        .filter(Boolean::booleanValue).flatMap(acquired -> db.sql("""
                                WITH candidatos AS (
                                    SELECT id FROM paciente
                                    WHERE estado = 'REGISTRADO' AND NOT escalado AND vence < :ahora
                                    ORDER BY vence, id LIMIT 100 FOR UPDATE SKIP LOCKED
                                )
                                UPDATE paciente p SET escalado = true, version = p.version + 1
                                FROM candidatos c WHERE p.id = c.id RETURNING p.id, p.version, p.nivel
                                """).bind("ahora", now)
                                .map((row, meta) -> new OverduePatient(row.get("id", UUID.class),
                                        row.get("version", Long.class), Level.valueOf(row.get("nivel", String.class))))
                                .all().collectList().flatMap(pacientes -> Flux.fromIterable(pacientes)
                                        .concatMap(patient -> appendAudit(new AuditEntry(patient.id(), patient.version(), instant,
                                                "paciente_escalado", patient.level(), Status.REGISTRADO, Status.REGISTRADO,
                                                true, correlationId)))
                                        .then(Mono.just(pacientes.size())))).defaultIfEmpty(0));
    }

    /** Keeps the outbox row locked until the broker confirms publication, preserving per-patient order. */
    @Override
    public Mono<Void> publishNext(Function<TriageEvent, Mono<Void>> send) {
        return tx.transactional(db.sql("""
                SELECT a.* FROM auditoria a WHERE NOT a.publicado AND NOT EXISTS (
                    SELECT 1 FROM auditoria previa WHERE previa.paciente_id = a.paciente_id
                      AND previa.version < a.version AND NOT previa.publicado
                ) ORDER BY a.orden LIMIT 1 FOR UPDATE OF a SKIP LOCKED
                """).map((row, meta) -> event(row)).one().flatMap(event -> send.apply(event)
                .then(db.sql("UPDATE auditoria SET publicado = true WHERE evento_id = :id")
                        .bind("id", event.eventId()).fetch().rowsUpdated()).then()));
    }

    @Override
    public Flux<EscalationAlert> alerts(long cursor) {
        return db.sql("""
                SELECT orden, evento_id, paciente_id, nivel, ocurrido FROM auditoria
                WHERE tipo = 'paciente_escalado' AND orden > :cursor ORDER BY orden LIMIT 100
                """).bind("cursor", cursor).map((row, meta) -> new EscalationAlert(row.get("orden", Long.class),
                row.get("evento_id", UUID.class), row.get("paciente_id", UUID.class),
                Level.valueOf(row.get("nivel", String.class)), row.get("ocurrido", OffsetDateTime.class).toInstant())).all();
    }

    @Override
    public Mono<Void> appendAudit(AuditEntry entry) {
        var statement = db.sql("""
                INSERT INTO auditoria (evento_id, paciente_id, version, ocurrido, tipo, nivel, estado_anterior,
                                       estado_nuevo, escalado, correlacion)
                VALUES (:evento, :id, :version, :ahora, :tipo, :nivel, :anterior, :nuevo, :escalado, :correlacion)
                """).bind("evento", UUID.randomUUID()).bind("id", entry.patientId()).bind("version", entry.version()).bind("ahora", utc(entry.timestamp()))
                .bind("tipo", entry.type()).bind("nivel", entry.level().name()).bind("nuevo", entry.newStatus().name())
                .bind("escalado", entry.escalated()).bind("correlacion", entry.correlationId());
        return (entry.previousStatus() == null ? statement.bindNull("anterior", String.class) : statement.bind("anterior", entry.previousStatus().name()))
                .fetch().rowsUpdated().then();
    }

    @Override
    public Mono<Patient> find(UUID id, boolean lock) {
        String query = "SELECT id, datos::text AS datos, nivel, sla_minutos, estado, escalado, fecha_registro, "
                + "desde_estado, version FROM paciente WHERE id = :id";
        return db.sql(lock ? query + " FOR UPDATE" : query).bind("id", id).map((row, meta) -> new Patient(
                        row.get("id", UUID.class), readRegistration(row.get("datos", String.class)),
                        Level.valueOf(row.get("nivel", String.class)), row.get("sla_minutos", Integer.class),
                        Status.valueOf(row.get("estado", String.class)), row.get("escalado", Boolean.class),
                        row.get("fecha_registro", OffsetDateTime.class).toInstant(),
                        row.get("desde_estado", OffsetDateTime.class).toInstant(), row.get("version", Long.class)))
                .one();
    }

    @Override
    public Flux<HourlyReport> report(OffsetDateTime from, OffsetDateTime to) {
        return db.sql("""
                WITH cohorte AS (
                    SELECT id, nivel, fecha_registro FROM paciente
                    WHERE fecha_registro >= :desde AND fecha_registro < :hasta
                ), consultas AS (
                    SELECT a.paciente_id, a.ocurrido,
                           row_number() OVER (PARTITION BY a.paciente_id ORDER BY a.ocurrido, a.orden) AS numero
                    FROM auditoria a JOIN cohorte c ON a.paciente_id = c.id
                    WHERE a.tipo = 'paciente_en_consulta'
                ), espera AS (
                    SELECT date_trunc('hour', c.fecha_registro, 'UTC') AS hora, c.nivel,
                           EXTRACT(EPOCH FROM (q.ocurrido - c.fecha_registro))::double precision / 60 AS minutos
                    FROM cohorte c LEFT JOIN consultas q ON c.id = q.paciente_id AND q.numero = 1
                )
                SELECT hora, count(*) AS total,
                       count(*) FILTER (WHERE nivel = 'CRITICO') AS critico,
                       count(*) FILTER (WHERE nivel = 'URGENTE') AS urgente,
                       count(*) FILTER (WHERE nivel = 'URGENTE_2') AS urgente_2,
                       count(*) FILTER (WHERE nivel = 'NO_URGENTE') AS no_urgente,
                       count(*) FILTER (WHERE nivel = 'NO_URGENTE_2') AS no_urgente_2,
                       avg(minutos) AS promedio, percentile_cont(0.95) WITHIN GROUP (ORDER BY minutos) AS p95
                FROM espera GROUP BY hora ORDER BY hora
                """).bind("desde", from).bind("hasta", to).map((row, meta) -> {
                    var levels = new EnumMap<Level, Long>(Level.class);
                    for (Level level : Level.values()) {
                        levels.put(level, row.get(level.name().toLowerCase(Locale.ROOT), Long.class));
                    }
                    return new HourlyReport(row.get("hora", OffsetDateTime.class).toInstant(),
                            row.get("total", Long.class), levels, row.get("promedio", Double.class),
                            row.get("p95", Double.class));
                }).all();
    }

    private static TriageEvent event(Row row) {
        return new TriageEvent(1, row.get("evento_id", UUID.class), row.get("paciente_id", UUID.class),
                row.get("version", Long.class), row.get("ocurrido", OffsetDateTime.class).toInstant(),
                row.get("tipo", String.class), Level.valueOf(row.get("nivel", String.class)),
                Status.valueOf(row.get("estado_nuevo", String.class)), row.get("escalado", Boolean.class),
                row.get("correlacion", String.class));
    }

    private String serialize(PatientRegistration data) {
        try {
            return json.writeValueAsString(data);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("No se pudo serializar el registro", error);
        }
    }

    private PatientRegistration readRegistration(String value) {
        try {
            return json.readValue(value, PatientRegistration.class);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("Registro persistido inválido", error);
        }
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    private record OverduePatient(UUID id, long version, Level level) {}
}
