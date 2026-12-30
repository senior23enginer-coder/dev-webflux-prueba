package com.vidacruz.triage.aplicacion;

import com.vidacruz.comun.EventoTriage;
import java.util.function.Function;
import reactor.core.publisher.Mono;

public record PublicarEventos(Pendientes pendientes, Emisor emisor) {
    public Mono<Void> ejecutar() {
        return pendientes.publicarSiguiente(emisor::enviar);
    }

    public interface Pendientes {
        Mono<Void> publicarSiguiente(Function<EventoTriage, Mono<Void>> enviar);
    }

    public interface Emisor {
        Mono<Void> enviar(EventoTriage evento);
    }
}
