package com.vidacruz.assistant.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.vidacruz.assistant.adapter.corpus.ProtocolCorpus;
import com.vidacruz.assistant.adapter.llm.ResilientSelector;
import com.vidacruz.assistant.domain.ProtocolSection;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.function.BiFunction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;
import static org.assertj.core.api.Assertions.assertThat;

class ClinicalConsultationTest {
    private final ObjectMapper json = new ObjectMapper();
    private ProtocolCorpus corpus;

    @BeforeEach
    void loadCorpus() throws Exception {
        corpus = new ProtocolCorpus(json);
    }

    @ParameterizedTest
    @CsvSource({
            "¿Cuáles son las medidas iniciales ante una crisis hipertensiva?,PROTO-001,Medidas iniciales,Reconfirmar",
            "¿Cuándo se administra el primer antibiótico en sepsis?,PROTO-002,Acciones iniciales,Antibiótico",
            "¿Qué dice el corpus sobre el nifedipino?,PROTO-001,Contraindicaciones,Nifedipino",
            "¿Qué tratamiento indica el protocolo de deshidratación pediátrica?,PROTO-003,Rehidratación,solución oral"
    })
    void citesCorpusPassages(String question, String protocol, String section, String fragment) {
        StepVerifier.create(service((text, results) -> Mono.just("[1]")).ask(question))
                .assertNext(response -> {
                    assertThat(response.sources()).containsExactly(new ClinicalConsultation.Source(protocol, section));
                    assertThat(response.response()).contains(fragment);
                }).verifyComplete();
    }

    @Test
    void skipsProviderWhenNoMatch() {
        var service = service((text, results) -> Mono.error(new AssertionError("No debe invocar al proveedor")));
        StepVerifier.create(service.ask("¿Cuál es el tratamiento de primera línea para la diabetes tipo 2?"))
                .expectNext(new ClinicalConsultation.Answer(ClinicalConsultation.NO_PROTOCOL, java.util.List.of()))
                .verifyComplete();
    }

    @ParameterizedTest
    @ValueSource(strings = {"[99]", "[1] {\"inventado\": true}", "[\"PROTO-999\"]", "Respuesta clínica inventada"})
    void rejectsUnsupportedOutput(String output) {
        StepVerifier.create(service((text, results) -> Mono.just(output)).ask("Sepsis y sus criterios"))
                .expectNext(new ClinicalConsultation.Answer(ClinicalConsultation.NO_PROTOCOL, java.util.List.of()))
                .verifyComplete();
    }

    @Test
    void opensCircuitAfterProviderFailures() {
        var attempts = new java.util.concurrent.atomic.AtomicInteger();
        var service = service((text, results) -> {
            attempts.incrementAndGet();
            return Mono.error(new IllegalStateException("proveedor caído"));
        });
        for (int i = 0; i < 4; i++) {
            StepVerifier.create(service.ask("Sepsis y sus criterios"))
                    .expectError(ClinicalConsultation.ProviderUnavailable.class).verify();
        }
        assertThat(attempts).hasValue(3);
    }

    private ClinicalConsultation service(BiFunction<String, List<ProtocolSection>, Mono<String>> provider) {
        return new ClinicalConsultation(corpus,
                new ResilientSelector(provider, json, new SimpleMeterRegistry(), Duration.ofSeconds(1)));
    }
}
