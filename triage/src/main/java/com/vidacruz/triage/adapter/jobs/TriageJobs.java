package com.vidacruz.triage.adapter.jobs;

import com.vidacruz.triage.application.PublishEvents;
import com.vidacruz.triage.application.TriageService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/** Subscribes to periodic SLA checks and outbox publishing through Spring scheduling. */
@Component
class TriageJobs {
    private final TriageService triage;
    private final PublishEvents publishEvents;

    TriageJobs(TriageService triage, PublishEvents publishEvents) {
        this.triage = triage;
        this.publishEvents = publishEvents;
    }

    @Scheduled(fixedDelayString = "${app.revisar-sla}")
    public Mono<Void> checkSla() {
        return Mono.defer(triage::escalateOverdue);
    }

    @Scheduled(fixedDelayString = "${app.publicar-eventos}")
    public Mono<Void> publish() {
        return Mono.defer(publishEvents::execute);
    }
}
