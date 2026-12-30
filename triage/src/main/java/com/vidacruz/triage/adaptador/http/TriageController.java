package com.vidacruz.triage.adaptador.http;

import com.vidacruz.comun.ConfiguracionHttp;
import com.vidacruz.comun.EventoTriage.Estado;
import com.vidacruz.triage.aplicacion.TriageService;
import com.vidacruz.triage.aplicacion.TriageStore.Alerta;
import com.vidacruz.triage.aplicacion.TriageStore.OperacionHora;
import com.vidacruz.triage.dominio.RegistroPaciente;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/triage")
class TriageController {
    private final TriageService servicio;

    TriageController(TriageService servicio) {
        this.servicio = servicio;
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
    Flux<ServerSentEvent<Alerta>> alertas(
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
        return servicio.reporte(desde, hasta);
    }

    @ExceptionHandler(TriageService.ErrorClinico.class)
    ProblemDetail responder(TriageService.ErrorClinico error) {
        HttpStatus estado = switch (error.motivo()) {
            case ENTRADA_INVALIDA -> HttpStatus.BAD_REQUEST;
            case NO_ENCONTRADO -> HttpStatus.NOT_FOUND;
            case TRANSICION_INVALIDA -> HttpStatus.CONFLICT;
        };
        return ProblemDetail.forStatusAndDetail(estado, error.getMessage());
    }

    record CambioEstado(@NotNull Estado estado) {}
}
