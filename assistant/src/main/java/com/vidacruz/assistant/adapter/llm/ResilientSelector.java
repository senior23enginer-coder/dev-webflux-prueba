package com.vidacruz.assistant.adapter.llm;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.vidacruz.assistant.application.ClinicalConsultation;
import com.vidacruz.assistant.domain.ProtocolSection;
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

/** Runs protocol selection with a timeout, circuit breaker, and latency metric. */
public final class ResilientSelector implements ClinicalConsultation.SectionSelector {
    private final BiFunction<String, List<ProtocolSection>, Mono<String>> provider;
    private final ObjectReader reader;
    private final MeterRegistry metrics;
    private final Duration timeout;
    private final CircuitBreaker circuitBreaker = CircuitBreaker.of("openai", CircuitBreakerConfig.custom()
            .slidingWindowSize(10).minimumNumberOfCalls(3).failureRateThreshold(50)
            .waitDurationInOpenState(Duration.ofSeconds(30)).build());

    public ResilientSelector(BiFunction<String, List<ProtocolSection>, Mono<String>> provider, ObjectMapper json,
                              MeterRegistry metrics, Duration timeout) {
        this.provider = provider;
        this.reader = json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        this.metrics = metrics;
        this.timeout = timeout;
    }

    @Override
    public Mono<List<Integer>> select(String question, List<ProtocolSection> candidates) {
        return Mono.defer(() -> {
            Timer.Sample sample = Timer.start(metrics);
            return Mono.defer(() -> provider.apply(question, candidates)).timeout(timeout)
                    .transformDeferred(CircuitBreakerOperator.of(circuitBreaker))
                    .doFinally(signal -> sample.stop(metrics.timer("asistente.llm.latencia", "resultado", signal.name())))
                    .onErrorMap(ClinicalConsultation.ProviderUnavailable::new)
                    .map(output -> readIndices(output, candidates.size()));
        });
    }

    private List<Integer> readIndices(String output, int maximum) {
        try {
            var indices = reader.readTree(output);
            if (indices == null || !indices.isArray() || indices.size() > maximum) {
                return List.of();
            }
            var selection = new ArrayList<Integer>(indices.size());
            for (var index : indices) {
                if (!index.isIntegralNumber() || !index.canConvertToInt()) {
                    return List.of();
                }
                selection.add(index.intValue());
            }
            return selection;
        } catch (JsonProcessingException ex) {
            return List.of();
        }
    }
}
