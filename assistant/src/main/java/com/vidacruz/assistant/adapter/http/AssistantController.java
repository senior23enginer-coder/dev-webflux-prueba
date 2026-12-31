package com.vidacruz.assistant.adapter.http;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.vidacruz.assistant.application.ClinicalConsultation;
import com.vidacruz.assistant.application.EmergencyStatus;
import com.vidacruz.shared.TriageEvent.Level;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

/** Exposes protocol consultations and active patient counts through HTTP. */
@RestController
@RequestMapping("/asistente")
class AssistantController {
    private final ClinicalConsultation consultations;
    private final EmergencyStatus emergencyStatus;

    AssistantController(ClinicalConsultation consultations, EmergencyStatus emergencyStatus) {
        this.consultations = consultations;
        this.emergencyStatus = emergencyStatus;
    }

    @PostMapping("/consulta")
    Mono<ClinicalConsultation.Answer> ask(@Valid @RequestBody Question request) {
        return consultations.ask(request.question());
    }

    @GetMapping("/estado-urgencias")
    Mono<Map<Level, Long>> status() {
        return emergencyStatus.counts();
    }

    @ExceptionHandler(ClinicalConsultation.ProviderUnavailable.class)
    ProblemDetail unavailable(ClinicalConsultation.ProviderUnavailable error) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, error.getMessage());
    }

    record Question(
            @NotBlank @Size(max = 2000) @JsonProperty("pregunta") String question
    ) {}
}
