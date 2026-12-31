package com.vidacruz.triage.application;

import com.vidacruz.shared.TriageEvent;
import java.util.function.Function;
import reactor.core.publisher.Mono;

/** Publishes an outbox event through the configured publisher before the store marks it sent. */
public record PublishEvents(Outbox outbox, Publisher publisher) {
    public Mono<Void> execute() {
        return outbox.publishNext(publisher::send);
    }

    public interface Outbox {
        /** Claims a pending event and marks it published only after the supplied publisher succeeds. */
        Mono<Void> publishNext(Function<TriageEvent, Mono<Void>> send);
    }

    public interface Publisher {
        Mono<Void> send(TriageEvent event);
    }
}
