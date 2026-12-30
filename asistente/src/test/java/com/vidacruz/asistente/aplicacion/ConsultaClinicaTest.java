package com.vidacruz.asistente.aplicacion;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.vidacruz.asistente.adaptador.corpus.Corpus;
import com.vidacruz.asistente.adaptador.llm.SelectorResiliente;
import com.vidacruz.asistente.dominio.Seccion;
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

class ConsultaClinicaTest {
    private final ObjectMapper json = new ObjectMapper();
    private Corpus corpus;

    @BeforeEach
    void cargar() throws Exception {
        corpus = new Corpus(json);
    }

    @ParameterizedTest
    @CsvSource({
            "¿Cuáles son las medidas iniciales ante una crisis hipertensiva?,PROTO-001,Medidas iniciales,Reconfirmar",
            "¿Cuándo se administra el primer antibiótico en sepsis?,PROTO-002,Acciones iniciales,Antibiótico",
            "¿Qué tratamiento indica el protocolo de deshidratación pediátrica?,PROTO-003,Rehidratación,solución oral"
    })
    void citaPasajesDelCorpus(String pregunta, String protocolo, String seccion, String fragmento) {
        StepVerifier.create(servicio((texto, resultados) -> Mono.just("[1]")).consultar(pregunta))
                .assertNext(respuesta -> {
                    assertThat(respuesta.fuentes()).containsExactly(new ConsultaClinica.Fuente(protocolo, seccion));
                    assertThat(respuesta.respuesta()).contains(fragmento);
                }).verifyComplete();
    }

    @Test
    void noConsultaAlModeloSiNoHayCoincidencia() {
        var servicio = servicio((texto, resultados) -> Mono.error(new AssertionError("No debe invocar al proveedor")));
        StepVerifier.create(servicio.consultar("¿Cuál es el tratamiento de primera línea para la diabetes tipo 2?"))
                .expectNext(new ConsultaClinica.Respuesta(ConsultaClinica.SIN_PROTOCOLO, java.util.List.of()))
                .verifyComplete();
    }

    @ParameterizedTest
    @ValueSource(strings = {"[99]", "[1] {\"inventado\": true}", "[\"PROTO-999\"]", "Respuesta clínica inventada"})
    void rechazaSalidaQueNoCorrespondeAlCorpus(String salida) {
        StepVerifier.create(servicio((texto, resultados) -> Mono.just(salida)).consultar("Sepsis y sus criterios"))
                .expectNext(new ConsultaClinica.Respuesta(ConsultaClinica.SIN_PROTOCOLO, java.util.List.of()))
                .verifyComplete();
    }

    @Test
    void proveedorIndisponibleDevuelve503YAbrirCircuitoLimitaLlamadas() {
        var intentos = new java.util.concurrent.atomic.AtomicInteger();
        var servicio = servicio((texto, resultados) -> {
            intentos.incrementAndGet();
            return Mono.error(new IllegalStateException("proveedor caído"));
        });
        for (int i = 0; i < 4; i++) {
            StepVerifier.create(servicio.consultar("Sepsis y sus criterios"))
                    .expectError(ConsultaClinica.ProveedorIndisponible.class).verify();
        }
        assertThat(intentos).hasValue(3);
    }

    private ConsultaClinica servicio(BiFunction<String, List<Seccion>, Mono<String>> proveedor) {
        return new ConsultaClinica(corpus,
                new SelectorResiliente(proveedor, json, new SimpleMeterRegistry(), Duration.ofSeconds(1)));
    }
}
