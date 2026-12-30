package com.vidacruz.asistente.adaptador.http;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.vidacruz.asistente.adaptador.llm.SelectorResiliente;
import com.vidacruz.asistente.aplicacion.ConsultaClinica;
import com.vidacruz.asistente.aplicacion.EstadoUrgencias;
import com.vidacruz.asistente.dominio.Seccion;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;
import static org.mockito.Mockito.mock;

class AsistenteControllerTest {
    @Test
    void falloDelProveedorEs503ConMensajeExplicito() {
        var evidencia = new Seccion("PRUEBA", "Ejemplo", "Sección", "ejemplo", "Texto de prueba");
        var selector = new SelectorResiliente((pregunta, secciones) ->
                Mono.error(new IllegalStateException("Proveedor de prueba caído")),
                new ObjectMapper(), new SimpleMeterRegistry(), Duration.ofSeconds(1));
        var consulta = new ConsultaClinica(pregunta -> List.of(evidencia), selector);
        var urgencias = new EstadoUrgencias(mock(EstadoUrgencias.Proyeccion.class));
        var cliente = WebTestClient.bindToController(new AsistenteController(consulta, urgencias)).build();

        cliente.post().uri("/asistente/consulta").bodyValue(java.util.Map.of("pregunta", "Consulta de prueba"))
                .exchange().expectStatus().isEqualTo(503)
                .expectBody().jsonPath("$.detail").isEqualTo("El proveedor LLM no está disponible. Intente más tarde.");
    }
}
