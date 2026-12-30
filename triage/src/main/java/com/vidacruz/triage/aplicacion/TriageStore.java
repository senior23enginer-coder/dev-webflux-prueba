package com.vidacruz.triage.aplicacion;

import com.vidacruz.comun.EventoTriage.Estado;
import com.vidacruz.comun.EventoTriage.Nivel;
import com.vidacruz.triage.dominio.Paciente;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public interface TriageStore {
    <T> Mono<T> enTransaccion(Mono<T> operacion);

    Mono<Void> insertar(Paciente paciente);

    Mono<Paciente> obtener(UUID id, boolean paraActualizar);

    Mono<Void> actualizarEstado(UUID id, Estado estado, Instant desdeEstado, long version);

    Mono<Void> auditar(Auditoria entrada);

    // Persiste el flag y su auditoría en la misma transacción, solo si el paciente sigue siendo elegible.
    Mono<Integer> escalarVencidos(Instant ahora, String correlacion);

    Flux<Alerta> alertas(long cursor);

    Flux<OperacionHora> reporte(OffsetDateTime desde, OffsetDateTime hasta);

    record Auditoria(UUID pacienteId, long version, Instant timestamp, String tipo, Nivel nivel,
                     Estado estadoAnterior, Estado estadoNuevo, boolean escalado, String correlacion) {}

    record Alerta(long cursor, UUID eventoId, UUID pacienteId, Nivel nivel, Instant timestamp) {}

    record OperacionHora(Instant hora, long totalRegistrados, Map<Nivel, Long> porNivel,
                         Double esperaPromedioMinutos, Double esperaP95Minutos) {}
}
