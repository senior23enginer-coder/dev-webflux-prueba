package com.vidacruz.assistant.adapter.http;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.vidacruz.assistant.adapter.llm.ResilientSelector;
import com.vidacruz.assistant.application.ClinicalConsultation;
import com.vidacruz.assistant.application.EmergencyStatus;
import com.vidacruz.assistant.domain.ProtocolSection;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;
import static org.mockito.Mockito.mock;

class AssistantControllerTest {
    @Test
    void returns503WithExplicitMessage() {
        var evidence = new ProtocolSection("PRUEBA", "Ejemplo", "Sección", "ejemplo", "Texto de prueba");
        var selector = new ResilientSelector((question, secciones) ->
                Mono.error(new IllegalStateException("Proveedor de prueba caído")),
                new ObjectMapper(), new SimpleMeterRegistry(), Duration.ofSeconds(1));
        var query = new ClinicalConsultation(question -> List.of(evidence), selector);
        var emergencyStatus = new EmergencyStatus(mock(EmergencyStatus.Projection.class));
        var client = WebTestClient.bindToController(new AssistantController(query, emergencyStatus)).build();

        client.post().uri("/asistente/consulta").bodyValue(java.util.Map.of("pregunta", "Consulta de prueba"))
                .exchange().expectStatus().isEqualTo(503)
                .expectBody().jsonPath("$.detail").isEqualTo("El proveedor LLM no está disponible. Intente más tarde.");
    }
}
