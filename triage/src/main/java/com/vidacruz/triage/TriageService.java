package com.vidacruz.triage;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.vidacruz.comun.EventoTriage;
import com.vidacruz.comun.EventoTriage.Estado;
import com.vidacruz.comun.EventoTriage.Nivel;
import io.micrometer.core.instrument.MeterRegistry;
import io.r2dbc.spi.Row;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.apache.kafka.clients.admin.NewTopic;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.reactive.TransactionalOperator;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

@Service
class TriageService {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(TriageService.class);

    private final DatabaseClient db;
    private final TransactionalOperator tx;
    private final ObjectMapper json;
    private final Clasificador clasificador;
    private final Clock reloj;
    private final MeterRegistry metricas;
    private final KafkaTemplate<String, String> kafka;
    private final java.util.Map<Nivel, Integer> sla;

    TriageService(DatabaseClient db, TransactionalOperator tx, ObjectMapper json, Clasificador clasificador,
                  Clock reloj, MeterRegistry metricas, KafkaTemplate<String, String> kafka,
                  @Value("${app.sla.critico}") int critico, @Value("${app.sla.urgente}") int urgente,
                  @Value("${app.sla.urgente-2}") int urgente2, @Value("${app.sla.no-urgente}") int noUrgente,
                  @Value("${app.sla.no-urgente-2}") int noUrgente2) {
        this.db = db;
        this.tx = tx;
        this.json = json;
        this.clasificador = clasificador;
        this.reloj = reloj;
        this.metricas = metricas;
        this.kafka = kafka;
        this.sla = java.util.Map.of(Nivel.CRITICO, critico, Nivel.URGENTE, urgente, Nivel.URGENTE_2, urgente2,
                Nivel.NO_URGENTE, noUrgente, Nivel.NO_URGENTE_2, noUrgente2);
        if (sla.values().stream().anyMatch(minutos -> minutos <= 0)) {
            throw new IllegalArgumentException("Cada SLA debe ser mayor que cero");
        }
    }

    @Bean
    NewTopic eventosTriage() {
        return new NewTopic(EventoTriage.TOPIC, 3, (short) 1);
    }

    Mono<AltaRegistro> registrar(RegistroPaciente datos, String correlacion) {
        if (datos.presionDiastolica() >= datos.presionSistolica()) {
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "presionDiastolica debe ser menor que presionSistolica"));
        }
        Nivel nivel = clasificador.clasificar(datos);
        int minutos = sla.get(nivel);
        UUID id = UUID.randomUUID();
        OffsetDateTime ahora = utc(reloj.instant());
        var insertar = db.sql("""
                INSERT INTO paciente (id, datos, nivel, sla_minutos, estado, fecha_registro, desde_estado, vence, version)
                VALUES (:id, CAST(:datos AS jsonb), :nivel, :sla, 'REGISTRADO', :ahora, :ahora, :vence, 1)
                """).bind("id", id).bind("datos", serializar(datos)).bind("nivel", nivel.name())
                .bind("sla", minutos).bind("ahora", ahora).bind("vence", ahora.plusMinutes(minutos));
        return tx.transactional(insertar.fetch().rowsUpdated()
                        .then(auditar(id, 1, ahora, "paciente_registrado", nivel, null, Estado.REGISTRADO, false, correlacion)))
                .then(Mono.fromSupplier(() -> {
                    metricas.counter("triage.clasificaciones", "nivel", nivel.name()).increment();
                    return new AltaRegistro(id, nivel, minutos, Estado.REGISTRADO, ahora.toInstant());
                }));
    }

    Mono<Detalle> obtener(UUID id) {
        return cargar(id, false).map(paciente -> detalle(paciente, reloj.instant()));
    }

    Mono<Detalle> cambiar(UUID id, Estado nuevo, String correlacion) {
        return tx.transactional(cargar(id, true).flatMap(paciente -> {
            if (!paciente.estado().permite(nuevo)) {
                return Mono.error(new ResponseStatusException(HttpStatus.CONFLICT,
                        "Transición inválida de " + paciente.estado() + " a " + nuevo));
            }
            var ahora = utc(reloj.instant());
            long version = paciente.version() + 1;
            String tipo = nuevo == Estado.ALTA ? "paciente_alta" : "paciente_en_consulta";
            return db.sql("""
                    UPDATE paciente SET estado = :estado, desde_estado = :ahora, version = :version WHERE id = :id
                    """).bind("estado", nuevo.name()).bind("ahora", ahora).bind("version", version).bind("id", id)
                    .fetch().rowsUpdated().then(auditar(id, version, ahora, tipo, paciente.nivel(),
                            paciente.estado(), nuevo, paciente.escalado(), correlacion))
                    .thenReturn(new Detalle(id, paciente.datos(), paciente.nivel(), paciente.slaMinutos(), nuevo,
                            paciente.escalado(), paciente.fechaRegistro(), 0));
        }));
    }

    @Scheduled(fixedDelayString = "${app.revisar-sla}")
    public Mono<Void> revisarSla() {
        return Mono.defer(() -> escalarVencidos().then());
    }

    Mono<Integer> escalarVencidos() {
        var ahora = utc(reloj.instant());
        String correlacion = UUID.randomUUID().toString();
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
                                        .concatMap(paciente -> auditar(paciente.id(), paciente.version(), ahora,
                                                "paciente_escalado", paciente.nivel(), Estado.REGISTRADO, Estado.REGISTRADO,
                                                true, correlacion))
                                        .then(Mono.just(pacientes.size())))).defaultIfEmpty(0))
                .doOnNext(cantidad -> {
                    if (cantidad > 0) {
                        metricas.counter("triage.escalamientos").increment(cantidad);
                    }
                });
    }

    @Scheduled(fixedDelayString = "${app.publicar-eventos}")
    public Mono<Void> publicar() {
        return Mono.defer(() -> tx.transactional(db.sql("""
                        SELECT a.* FROM auditoria a WHERE NOT a.publicado AND NOT EXISTS (
                            SELECT 1 FROM auditoria previa WHERE previa.paciente_id = a.paciente_id
                              AND previa.version < a.version AND NOT previa.publicado
                        ) ORDER BY a.orden LIMIT 1 FOR UPDATE OF a SKIP LOCKED
                        """).map((row, meta) -> evento(row)).one().flatMap(evento ->
                        Mono.defer(() -> Mono.fromFuture(kafka.send(EventoTriage.TOPIC,
                                        evento.pacienteId().toString(), serializar(evento))))
                                .subscribeOn(Schedulers.boundedElastic())
                                .then(db.sql("UPDATE auditoria SET publicado = true WHERE evento_id = :id")
                                        .bind("id", evento.eventoId()).fetch().rowsUpdated())
                                .doOnSuccess(resultado -> LOG.atInfo().addKeyValue("evento", evento.tipo())
                                        .addKeyValue("correlacion", evento.correlacion()).log("Evento enviado a Kafka"))
                                .then())));
    }

    Flux<Alerta> alertas(long cursor) {
        return db.sql("""
                SELECT orden, evento_id, paciente_id, nivel, ocurrido FROM auditoria
                WHERE tipo = 'paciente_escalado' AND orden > :cursor ORDER BY orden LIMIT 100
                """).bind("cursor", cursor).map((row, meta) -> new Alerta(row.get("orden", Long.class),
                row.get("evento_id", UUID.class), row.get("paciente_id", UUID.class),
                Nivel.valueOf(row.get("nivel", String.class)), row.get("ocurrido", OffsetDateTime.class).toInstant())).all();
    }

    private Mono<Void> auditar(UUID id, long version, OffsetDateTime ahora, String tipo, Nivel nivel,
                               Estado anterior, Estado nuevo, boolean escalado, String correlacion) {
        var comando = db.sql("""
                INSERT INTO auditoria (evento_id, paciente_id, version, ocurrido, tipo, nivel, estado_anterior,
                                       estado_nuevo, escalado, correlacion)
                VALUES (:evento, :id, :version, :ahora, :tipo, :nivel, :anterior, :nuevo, :escalado, :correlacion)
                """).bind("evento", UUID.randomUUID()).bind("id", id).bind("version", version).bind("ahora", ahora)
                .bind("tipo", tipo).bind("nivel", nivel.name()).bind("nuevo", nuevo.name())
                .bind("escalado", escalado).bind("correlacion", correlacion);
        return (anterior == null ? comando.bindNull("anterior", String.class) : comando.bind("anterior", anterior.name()))
                .fetch().rowsUpdated().then();
    }

    private Mono<Paciente> cargar(UUID id, boolean bloquear) {
        String consulta = "SELECT id, datos::text AS datos, nivel, sla_minutos, estado, escalado, fecha_registro, "
                + "desde_estado, version FROM paciente WHERE id = :id";
        return db.sql(bloquear ? consulta + " FOR UPDATE" : consulta).bind("id", id).map((row, meta) -> new Paciente(
                        row.get("id", UUID.class), leerDatos(row.get("datos", String.class)),
                        Nivel.valueOf(row.get("nivel", String.class)), row.get("sla_minutos", Integer.class),
                        Estado.valueOf(row.get("estado", String.class)), row.get("escalado", Boolean.class),
                        row.get("fecha_registro", OffsetDateTime.class).toInstant(),
                        row.get("desde_estado", OffsetDateTime.class).toInstant(), row.get("version", Long.class)))
                .one().switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND, "Paciente no encontrado")));
    }

    private static Detalle detalle(Paciente paciente, Instant ahora) {
        long segundos = Math.max(0, Duration.between(paciente.desdeEstado(), ahora).getSeconds());
        return new Detalle(paciente.id(), paciente.datos(), paciente.nivel(), paciente.slaMinutos(), paciente.estado(),
                paciente.escalado(), paciente.fechaRegistro(), segundos);
    }

    private static EventoTriage evento(Row row) {
        return new EventoTriage(1, row.get("evento_id", UUID.class), row.get("paciente_id", UUID.class),
                row.get("version", Long.class), row.get("ocurrido", OffsetDateTime.class).toInstant(),
                row.get("tipo", String.class), Nivel.valueOf(row.get("nivel", String.class)),
                Estado.valueOf(row.get("estado_nuevo", String.class)), row.get("escalado", Boolean.class),
                row.get("correlacion", String.class));
    }

    private String serializar(Object datos) {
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

    record AltaRegistro(UUID id, Nivel nivel, int slaMinutos, Estado estado, Instant fechaRegistro) {}
    record Detalle(UUID id, RegistroPaciente datos, Nivel nivel, int slaMinutos, Estado estado,
                   boolean escalado, Instant fechaRegistro, long segundosEstadoActual) {}
    record Alerta(long cursor, UUID eventoId, UUID pacienteId, Nivel nivel, Instant timestamp) {}
    private record Vencido(UUID id, long version, Nivel nivel) {}
    private record Paciente(UUID id, RegistroPaciente datos, Nivel nivel, int slaMinutos, Estado estado,
                            boolean escalado, Instant fechaRegistro, Instant desdeEstado, long version) {}
}
