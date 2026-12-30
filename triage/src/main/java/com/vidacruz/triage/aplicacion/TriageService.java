package com.vidacruz.triage.aplicacion;

import com.vidacruz.comun.EventoTriage.Estado;
import com.vidacruz.comun.EventoTriage.Nivel;
import com.vidacruz.triage.aplicacion.TriageStore.Alerta;
import com.vidacruz.triage.aplicacion.TriageStore.Auditoria;
import com.vidacruz.triage.aplicacion.TriageStore.OperacionHora;
import com.vidacruz.triage.dominio.Clasificador;
import com.vidacruz.triage.dominio.Paciente;
import com.vidacruz.triage.dominio.RegistroPaciente;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public final class TriageService {
    private final TriageStore datos;
    private final Clasificador clasificador;
    private final Clock reloj;
    private final MeterRegistry metricas;
    private final Map<Nivel, Integer> sla;

    public TriageService(TriageStore datos, Clasificador clasificador, Clock reloj, MeterRegistry metricas,
                         Map<Nivel, Integer> sla) {
        this.datos = datos;
        this.clasificador = clasificador;
        this.reloj = reloj;
        this.metricas = metricas;
        this.sla = Map.copyOf(sla);
        if (sla.size() != Nivel.values().length || sla.values().stream().anyMatch(minutos -> minutos <= 0)) {
            throw new IllegalArgumentException("Cada nivel requiere un SLA mayor que cero");
        }
    }

    public Mono<AltaRegistro> registrar(RegistroPaciente registro, String correlacion) {
        if (registro.presionDiastolica() >= registro.presionSistolica()) {
            return Mono.error(new ErrorClinico(Motivo.ENTRADA_INVALIDA,
                    "presionDiastolica debe ser menor que presionSistolica"));
        }
        Nivel nivel = clasificador.clasificar(registro);
        int minutos = sla.get(nivel);
        UUID id = UUID.randomUUID();
        Instant ahora = reloj.instant();
        var paciente = new Paciente(id, registro, nivel, minutos, Estado.REGISTRADO, false, ahora, ahora, 1);
        var auditoria = new Auditoria(id, paciente.version(), ahora, "paciente_registrado", nivel,
                null, paciente.estado(), false, correlacion);
        return datos.enTransaccion(datos.insertar(paciente).then(datos.auditar(auditoria)))
                .then(Mono.fromSupplier(() -> {
                    metricas.counter("triage.clasificaciones", "nivel", nivel.name()).increment();
                    return new AltaRegistro(id, nivel, minutos, paciente.estado(), ahora);
                }));
    }

    public Mono<Detalle> obtener(UUID id) {
        return paciente(id, false).map(paciente -> detalle(paciente, reloj.instant()));
    }

    public Mono<Detalle> cambiar(UUID id, Estado nuevo, String correlacion) {
        return datos.enTransaccion(paciente(id, true).flatMap(paciente -> {
            if (!Paciente.permite(paciente.estado(), nuevo)) {
                return Mono.error(new ErrorClinico(Motivo.TRANSICION_INVALIDA,
                        "Transición inválida de " + paciente.estado() + " a " + nuevo));
            }
            Instant ahora = reloj.instant();
            long version = paciente.version() + 1;
            String tipo = nuevo == Estado.ALTA ? "paciente_alta" : "paciente_en_consulta";
            return datos.actualizarEstado(id, nuevo, ahora, version)
                    .then(datos.auditar(new Auditoria(id, version, ahora, tipo, paciente.nivel(),
                            paciente.estado(), nuevo, paciente.escalado(), correlacion)))
                    .thenReturn(new Detalle(id, paciente.datos(), paciente.nivel(), paciente.slaMinutos(), nuevo,
                            paciente.escalado(), paciente.fechaRegistro(), 0));
        }));
    }

    public Mono<Void> escalarVencidos() {
        return datos.escalarVencidos(reloj.instant(), UUID.randomUUID().toString())
                .doOnNext(cantidad -> {
                    if (cantidad > 0) {
                        metricas.counter("triage.escalamientos").increment(cantidad);
                    }
                }).then();
    }

    public Flux<Alerta> alertas(long cursor) {
        return datos.alertas(cursor);
    }

    public Flux<OperacionHora> reporte(OffsetDateTime desde, OffsetDateTime hasta) {
        if (!hasta.isAfter(desde)) {
            return Flux.error(new ErrorClinico(Motivo.ENTRADA_INVALIDA, "hasta debe ser posterior a desde"));
        }
        return datos.reporte(desde, hasta);
    }

    private Mono<Paciente> paciente(UUID id, boolean paraActualizar) {
        return datos.obtener(id, paraActualizar)
                .switchIfEmpty(Mono.error(new ErrorClinico(Motivo.NO_ENCONTRADO, "Paciente no encontrado")));
    }

    private static Detalle detalle(Paciente paciente, Instant ahora) {
        long segundos = Math.max(0, Duration.between(paciente.desdeEstado(), ahora).getSeconds());
        return new Detalle(paciente.id(), paciente.datos(), paciente.nivel(), paciente.slaMinutos(), paciente.estado(),
                paciente.escalado(), paciente.fechaRegistro(), segundos);
    }

    public record AltaRegistro(UUID id, Nivel nivel, int slaMinutos, Estado estado, Instant fechaRegistro) {}

    public record Detalle(UUID id, RegistroPaciente datos, Nivel nivel, int slaMinutos, Estado estado,
                          boolean escalado, Instant fechaRegistro, long segundosEstadoActual) {}

    public enum Motivo { ENTRADA_INVALIDA, NO_ENCONTRADO, TRANSICION_INVALIDA }

    public static final class ErrorClinico extends RuntimeException {
        private final Motivo motivo;

        public ErrorClinico(Motivo motivo, String mensaje) {
            super(mensaje);
            this.motivo = motivo;
        }

        public Motivo motivo() {
            return motivo;
        }
    }
}
