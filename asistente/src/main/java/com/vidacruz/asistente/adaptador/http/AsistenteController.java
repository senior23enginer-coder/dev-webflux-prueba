package com.vidacruz.asistente.adaptador.http;

import com.vidacruz.asistente.aplicacion.ConsultaClinica;
import com.vidacruz.asistente.aplicacion.EstadoUrgencias;
import com.vidacruz.comun.EventoTriage.Nivel;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/asistente")
class AsistenteController {
    private final ConsultaClinica consultas;
    private final EstadoUrgencias urgencias;

    AsistenteController(ConsultaClinica consultas, EstadoUrgencias urgencias) {
        this.consultas = consultas;
        this.urgencias = urgencias;
    }

    @PostMapping("/consulta")
    Mono<ConsultaClinica.Respuesta> consultar(@Valid @RequestBody Pregunta solicitud) {
        return consultas.consultar(solicitud.pregunta());
    }

    @GetMapping("/estado-urgencias")
    Mono<Map<Nivel, Long>> estado() {
        return urgencias.conteos();
    }

    @ExceptionHandler(ConsultaClinica.ProveedorIndisponible.class)
    ProblemDetail indisponible(ConsultaClinica.ProveedorIndisponible error) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, error.getMessage());
    }

    record Pregunta(@NotBlank @Size(max = 2000) String pregunta) {}
}
