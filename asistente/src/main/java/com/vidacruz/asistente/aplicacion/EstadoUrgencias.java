package com.vidacruz.asistente.aplicacion;

import com.vidacruz.comun.EventoTriage;
import com.vidacruz.comun.EventoTriage.Estado;
import com.vidacruz.comun.EventoTriage.Nivel;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import reactor.core.publisher.Mono;

public record EstadoUrgencias(Proyeccion proyeccion) {
    public Mono<Boolean> aplicar(EventoTriage evento) {
        if (evento.esquema() != 1 || evento.version() < 1 || evento.pacienteId() == null
                || evento.estado() == null || evento.nivel() == null) {
            return Mono.error(new IllegalArgumentException("Evento de triaje inválido"));
        }
        Optional<Nivel> activo = evento.estado() == Estado.ALTA ? Optional.empty() : Optional.of(evento.nivel());
        return proyeccion.actualizar(evento.pacienteId(), evento.version(), activo);
    }

    public Mono<Map<Nivel, Long>> conteos() {
        return proyeccion.conteos();
    }

    public interface Proyeccion {
        Mono<Boolean> actualizar(UUID pacienteId, long version, Optional<Nivel> nivelActivo);

        Mono<Map<Nivel, Long>> conteos();
    }
}
