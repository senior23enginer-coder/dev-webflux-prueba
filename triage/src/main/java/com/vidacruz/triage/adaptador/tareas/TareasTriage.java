package com.vidacruz.triage.adaptador.tareas;

import com.vidacruz.triage.aplicacion.PublicarEventos;
import com.vidacruz.triage.aplicacion.TriageService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
class TareasTriage {
    private final TriageService triage;
    private final PublicarEventos publicarEventos;

    TareasTriage(TriageService triage, PublicarEventos publicarEventos) {
        this.triage = triage;
        this.publicarEventos = publicarEventos;
    }

    @Scheduled(fixedDelayString = "${app.revisar-sla}")
    public Mono<Void> revisarSla() {
        return Mono.defer(triage::escalarVencidos);
    }

    @Scheduled(fixedDelayString = "${app.publicar-eventos}")
    public Mono<Void> publicar() {
        return Mono.defer(publicarEventos::ejecutar);
    }
}
