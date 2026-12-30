package com.vidacruz.triage;

import com.vidacruz.comun.ConfiguracionHttp;
import com.vidacruz.comun.EventoTriage.Estado;
import com.vidacruz.comun.EventoTriage.Nivel;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/triage")
class TriageController {
    private final TriageService servicio;
    private final DatabaseClient db;

    TriageController(TriageService servicio, DatabaseClient db) {
        this.servicio = servicio;
        this.db = db;
    }

    @PostMapping("/pacientes")
    @ResponseStatus(HttpStatus.CREATED)
    Mono<TriageService.AltaRegistro> registrar(@Valid @RequestBody RegistroPaciente datos, ServerWebExchange exchange) {
        return servicio.registrar(datos, exchange.getRequiredAttribute(ConfiguracionHttp.CORRELACION));
    }

    @GetMapping("/pacientes/{id}")
    Mono<TriageService.Detalle> obtener(@PathVariable UUID id) {
        return servicio.obtener(id);
    }

    @PatchMapping("/pacientes/{id}/estado")
    Mono<TriageService.Detalle> cambiar(@PathVariable UUID id, @Valid @RequestBody CambioEstado cambio,
                                        ServerWebExchange exchange) {
        return servicio.cambiar(id, cambio.estado(), exchange.getRequiredAttribute(ConfiguracionHttp.CORRELACION));
    }

    @GetMapping(value = "/alertas/escalamientos", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    Flux<ServerSentEvent<TriageService.Alerta>> alertas(
            @RequestHeader(name = "Last-Event-ID", defaultValue = "0") long desde) {
        if (desde < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Last-Event-ID debe ser mayor o igual a cero");
        }
        return Flux.defer(() -> {
            var cursor = new AtomicLong(desde);
            return Flux.defer(() -> servicio.alertas(cursor.get()))
                    .doOnNext(alerta -> cursor.set(alerta.cursor()))
                    .map(alerta -> ServerSentEvent.builder(alerta).id(Long.toString(alerta.cursor()))
                            .event("paciente_escalado").build())
                    .repeatWhen(fin -> fin.delayElements(Duration.ofSeconds(1)));
        });
    }

    @GetMapping("/reportes/operacion")
    Flux<OperacionHora> operacion(@RequestParam OffsetDateTime desde, @RequestParam OffsetDateTime hasta) {
        if (!hasta.isAfter(desde)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "hasta debe ser posterior a desde");
        }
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
                        niveles.put(nivel, row.get(nivel.name().toLowerCase(java.util.Locale.ROOT), Long.class));
                    }
                    return new OperacionHora(row.get("hora", OffsetDateTime.class).toInstant(),
                            row.get("total", Long.class), niveles, row.get("promedio", Double.class),
                            row.get("p95", Double.class));
                }).all();
    }

    record CambioEstado(@NotNull Estado estado) {}
    record OperacionHora(java.time.Instant hora, long totalRegistrados, Map<Nivel, Long> porNivel,
                         Double esperaPromedioMinutos, Double esperaP95Minutos) {}
}
