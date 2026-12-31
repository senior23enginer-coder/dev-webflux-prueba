package com.vidacruz.triage.adapter.http;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.vidacruz.shared.HttpConfiguration;
import com.vidacruz.shared.TriageEvent.Status;
import com.vidacruz.triage.application.TriageService;
import com.vidacruz.triage.application.TriageStore.EscalationAlert;
import com.vidacruz.triage.application.TriageStore.HourlyReport;
import com.vidacruz.triage.domain.PatientRegistration;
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

/** Exposes the triage use cases and translates clinical errors into HTTP responses. */
@RestController
@RequestMapping("/triage")
class TriageController {
    private final TriageService service;

    TriageController(TriageService service) {
        this.service = service;
    }

    @PostMapping("/pacientes")
    @ResponseStatus(HttpStatus.CREATED)
    Mono<TriageService.RegistrationResult> register(@Valid @RequestBody PatientRegistration data, ServerWebExchange exchange) {
        return service.register(data, exchange.getRequiredAttribute(HttpConfiguration.CORRELATION_ID));
    }

    @GetMapping("/pacientes/{id}")
    Mono<TriageService.PatientDetails> find(@PathVariable UUID id) {
        return service.find(id);
    }

    @PatchMapping("/pacientes/{id}/estado")
    Mono<TriageService.PatientDetails> changeStatus(@PathVariable UUID id, @Valid @RequestBody StatusChange change,
                                        ServerWebExchange exchange) {
        return service.changeStatus(id, change.status(), exchange.getRequiredAttribute(HttpConfiguration.CORRELATION_ID));
    }

    @GetMapping(value = "/alertas/escalamientos", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    Flux<ServerSentEvent<EscalationAlert>> alerts(
            @RequestHeader(name = "Last-Event-ID", defaultValue = "0") long from) {
        if (from < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Last-Event-ID debe ser mayor o igual a cero");
        }
        return Flux.defer(() -> {
            var cursor = new AtomicLong(from);
            return Flux.defer(() -> service.alerts(cursor.get()))
                    .doOnNext(alerta -> cursor.set(alerta.cursor()))
                    .map(alerta -> ServerSentEvent.builder(alerta).id(Long.toString(alerta.cursor()))
                            .event("paciente_escalado").build())
                    .repeatWhen(fin -> fin.delayElements(Duration.ofSeconds(1)));
        });
    }

    @GetMapping("/reportes/operacion")
    Flux<HourlyReport> operation(@RequestParam("desde") OffsetDateTime from, @RequestParam("hasta") OffsetDateTime to) {
        return service.report(from, to);
    }

    @ExceptionHandler(TriageService.ClinicalError.class)
    ProblemDetail handle(TriageService.ClinicalError error) {
        HttpStatus status = switch (error.reason()) {
            case INVALID_INPUT -> HttpStatus.BAD_REQUEST;
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case INVALID_TRANSITION -> HttpStatus.CONFLICT;
        };
        return ProblemDetail.forStatusAndDetail(status, error.getMessage());
    }

    record StatusChange(
            @NotNull @JsonProperty("estado") Status status
    ) {}
}
