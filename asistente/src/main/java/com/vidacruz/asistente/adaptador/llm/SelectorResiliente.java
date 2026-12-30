package com.vidacruz.asistente.adaptador.llm;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.vidacruz.asistente.aplicacion.ConsultaClinica;
import com.vidacruz.asistente.dominio.Seccion;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.reactor.circuitbreaker.operator.CircuitBreakerOperator;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import reactor.core.publisher.Mono;

public final class SelectorResiliente implements ConsultaClinica.Seleccionador {
    private final BiFunction<String, List<Seccion>, Mono<String>> proveedor;
    private final ObjectReader lector;
    private final MeterRegistry metricas;
    private final Duration timeout;
    private final CircuitBreaker circuito = CircuitBreaker.of("openai", CircuitBreakerConfig.custom()
            .slidingWindowSize(10).minimumNumberOfCalls(3).failureRateThreshold(50)
            .waitDurationInOpenState(Duration.ofSeconds(30)).build());

    public SelectorResiliente(BiFunction<String, List<Seccion>, Mono<String>> proveedor, ObjectMapper json,
                              MeterRegistry metricas, Duration timeout) {
        this.proveedor = proveedor;
        this.lector = json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        this.metricas = metricas;
        this.timeout = timeout;
    }

    @Override
    public Mono<List<Integer>> seleccionar(String pregunta, List<Seccion> candidatas) {
        return Mono.defer(() -> {
            Timer.Sample muestra = Timer.start(metricas);
            return Mono.defer(() -> proveedor.apply(pregunta, candidatas)).timeout(timeout)
                    .transformDeferred(CircuitBreakerOperator.of(circuito))
                    .doFinally(senal -> muestra.stop(metricas.timer("asistente.llm.latencia", "resultado", senal.name())))
                    .onErrorMap(ConsultaClinica.ProveedorIndisponible::new)
                    .map(salida -> leerIndices(salida, candidatas.size()));
        });
    }

    private List<Integer> leerIndices(String salida, int maximo) {
        try {
            var indices = lector.readTree(salida);
            if (indices == null || !indices.isArray() || indices.size() > maximo) {
                return List.of();
            }
            var seleccion = new ArrayList<Integer>(indices.size());
            for (var indice : indices) {
                if (!indice.isIntegralNumber() || !indice.canConvertToInt()) {
                    return List.of();
                }
                seleccion.add(indice.intValue());
            }
            return seleccion;
        } catch (JsonProcessingException ex) {
            return List.of();
        }
    }
}
