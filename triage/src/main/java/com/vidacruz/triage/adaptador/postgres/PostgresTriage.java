package com.vidacruz.triage.adaptador.postgres;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.vidacruz.comun.EventoTriage;
import com.vidacruz.comun.EventoTriage.Estado;
import com.vidacruz.comun.EventoTriage.Nivel;
import com.vidacruz.triage.aplicacion.PublicarEventos;
import com.vidacruz.triage.aplicacion.TriageStore;
import com.vidacruz.triage.dominio.Paciente;
import com.vidacruz.triage.dominio.RegistroPaciente;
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

@Repository
class PostgresTriage implements TriageStore, PublicarEventos.Pendientes {
    private final DatabaseClient db;
    private final TransactionalOperator tx;
    private final ObjectMapper json;

    PostgresTriage(DatabaseClient db, TransactionalOperator tx, ObjectMapper json) {
        this.db = db;
        this.tx = tx;
        this.json = json;
    }

    @Override
    public <T> Mono<T> enTransaccion(Mono<T> operacion) {
        return tx.transactional(operacion);
    }

    @Override
    public Mono<Void> insertar(Paciente paciente) {
        OffsetDateTime registro = utc(paciente.fechaRegistro());
        return db.sql("""
                INSERT INTO paciente (id, datos, nivel, sla_minutos, estado, fecha_registro, desde_estado, vence, version)
                VALUES (:id, CAST(:datos AS jsonb), :nivel, :sla, :estado, :registro, :desdeEstado, :vence, :version)
                """).bind("id", paciente.id()).bind("datos", serializar(paciente.datos()))
                .bind("nivel", paciente.nivel().name()).bind("sla", paciente.slaMinutos())
                .bind("estado", paciente.estado().name()).bind("registro", registro)
                .bind("desdeEstado", utc(paciente.desdeEstado())).bind("vence", registro.plusMinutes(paciente.slaMinutos()))
                .bind("version", paciente.version()).fetch().rowsUpdated().then();
    }

    @Override
    public Mono<Void> actualizarEstado(UUID id, Estado estado, Instant desdeEstado, long version) {
        return db.sql("""
                UPDATE paciente SET estado = :estado, desde_estado = :ahora, version = :version WHERE id = :id
                """).bind("estado", estado.name()).bind("ahora", utc(desdeEstado))
                .bind("version", version).bind("id", id).fetch().rowsUpdated().then();
    }

    @Override
    public Mono<Integer> escalarVencidos(Instant instante, String correlacion) {
        OffsetDateTime ahora = utc(instante);
        return tx.transactional(db.sql("SELECT pg_try_advisory_xact_lock(11235813) AS adquirido")
                        .map((row, meta) -> Boolean.TRUE.equals(row.get("adquirido", Boolean.class))).one()
                        .filter(Boolean::booleanValue).flatMap(adquirido -> db.sql("""
                                WITH candidatos AS (
                                    SELECT id FROM paciente
                                    WHERE estado = 'REGISTRADO' AND NOT escalado AND vence < :ahora
                                    ORDER BY vence, id LIMIT 100 FOR UPDATE SKIP LOCKED
                                )
                                UPDATE paciente p SET escalado = true, version = p.version + 1
                                FROM candidatos c WHERE p.id = c.id RETURNING p.id, p.version, p.nivel
                                """).bind("ahora", ahora)
                                .map((row, meta) -> new Vencido(row.get("id", UUID.class),
                                        row.get("version", Long.class), Nivel.valueOf(row.get("nivel", String.class))))
                                .all().collectList().flatMap(pacientes -> Flux.fromIterable(pacientes)
                                        .concatMap(paciente -> auditar(new Auditoria(paciente.id(), paciente.version(), instante,
                                                "paciente_escalado", paciente.nivel(), Estado.REGISTRADO, Estado.REGISTRADO,
                                                true, correlacion)))
                                        .then(Mono.just(pacientes.size())))).defaultIfEmpty(0));
    }

    @Override
    public Mono<Void> publicarSiguiente(Function<EventoTriage, Mono<Void>> enviar) {
        return tx.transactional(db.sql("""
                SELECT a.* FROM auditoria a WHERE NOT a.publicado AND NOT EXISTS (
                    SELECT 1 FROM auditoria previa WHERE previa.paciente_id = a.paciente_id
                      AND previa.version < a.version AND NOT previa.publicado
                ) ORDER BY a.orden LIMIT 1 FOR UPDATE OF a SKIP LOCKED
                """).map((row, meta) -> evento(row)).one().flatMap(evento -> enviar.apply(evento)
                .then(db.sql("UPDATE auditoria SET publicado = true WHERE evento_id = :id")
                        .bind("id", evento.eventoId()).fetch().rowsUpdated()).then()));
    }

    @Override
    public Flux<Alerta> alertas(long cursor) {
        return db.sql("""
                SELECT orden, evento_id, paciente_id, nivel, ocurrido FROM auditoria
                WHERE tipo = 'paciente_escalado' AND orden > :cursor ORDER BY orden LIMIT 100
                """).bind("cursor", cursor).map((row, meta) -> new Alerta(row.get("orden", Long.class),
                row.get("evento_id", UUID.class), row.get("paciente_id", UUID.class),
                Nivel.valueOf(row.get("nivel", String.class)), row.get("ocurrido", OffsetDateTime.class).toInstant())).all();
    }

    @Override
    public Mono<Void> auditar(Auditoria entrada) {
        var comando = db.sql("""
                INSERT INTO auditoria (evento_id, paciente_id, version, ocurrido, tipo, nivel, estado_anterior,
                                       estado_nuevo, escalado, correlacion)
                VALUES (:evento, :id, :version, :ahora, :tipo, :nivel, :anterior, :nuevo, :escalado, :correlacion)
                """).bind("evento", UUID.randomUUID()).bind("id", entrada.pacienteId()).bind("version", entrada.version()).bind("ahora", utc(entrada.timestamp()))
                .bind("tipo", entrada.tipo()).bind("nivel", entrada.nivel().name()).bind("nuevo", entrada.estadoNuevo().name())
                .bind("escalado", entrada.escalado()).bind("correlacion", entrada.correlacion());
        return (entrada.estadoAnterior() == null ? comando.bindNull("anterior", String.class) : comando.bind("anterior", entrada.estadoAnterior().name()))
                .fetch().rowsUpdated().then();
    }

    @Override
    public Mono<Paciente> obtener(UUID id, boolean bloquear) {
        String consulta = "SELECT id, datos::text AS datos, nivel, sla_minutos, estado, escalado, fecha_registro, "
                + "desde_estado, version FROM paciente WHERE id = :id";
        return db.sql(bloquear ? consulta + " FOR UPDATE" : consulta).bind("id", id).map((row, meta) -> new Paciente(
                        row.get("id", UUID.class), leerDatos(row.get("datos", String.class)),
                        Nivel.valueOf(row.get("nivel", String.class)), row.get("sla_minutos", Integer.class),
                        Estado.valueOf(row.get("estado", String.class)), row.get("escalado", Boolean.class),
                        row.get("fecha_registro", OffsetDateTime.class).toInstant(),
                        row.get("desde_estado", OffsetDateTime.class).toInstant(), row.get("version", Long.class)))
                .one();
    }

    @Override
    public Flux<OperacionHora> reporte(OffsetDateTime desde, OffsetDateTime hasta) {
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
                """).bind("desde", desde).bind("hasta", hasta).map((row, meta) -> {
                    var niveles = new EnumMap<Nivel, Long>(Nivel.class);
                    for (Nivel nivel : Nivel.values()) {
                        niveles.put(nivel, row.get(nivel.name().toLowerCase(Locale.ROOT), Long.class));
                    }
                    return new OperacionHora(row.get("hora", OffsetDateTime.class).toInstant(),
                            row.get("total", Long.class), niveles, row.get("promedio", Double.class),
                            row.get("p95", Double.class));
                }).all();
    }

    private static EventoTriage evento(Row row) {
        return new EventoTriage(1, row.get("evento_id", UUID.class), row.get("paciente_id", UUID.class),
                row.get("version", Long.class), row.get("ocurrido", OffsetDateTime.class).toInstant(),
                row.get("tipo", String.class), Nivel.valueOf(row.get("nivel", String.class)),
                Estado.valueOf(row.get("estado_nuevo", String.class)), row.get("escalado", Boolean.class),
                row.get("correlacion", String.class));
    }

    private String serializar(RegistroPaciente datos) {
        try {
            return json.writeValueAsString(datos);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("No se pudo serializar el registro", error);
        }
    }

    private RegistroPaciente leerDatos(String valor) {
        try {
            return json.readValue(valor, RegistroPaciente.class);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("Registro persistido inválido", error);
        }
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    private record Vencido(UUID id, long version, Nivel nivel) {}
}
