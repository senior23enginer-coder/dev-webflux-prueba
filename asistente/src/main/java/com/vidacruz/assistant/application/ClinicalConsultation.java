package com.vidacruz.assistant.application;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.vidacruz.assistant.domain.ProtocolSection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.stream.Collectors;
import reactor.core.publisher.Mono;

/** Builds a cited answer exclusively from retrieved protocol text or returns the no-protocol notice. */
public final class ClinicalConsultation {
    public static final String NO_PROTOCOL = "No existe protocolo disponible para la pregunta.";
    private final ProtocolIndex index;
    private final SectionSelector provider;

    public ClinicalConsultation(ProtocolIndex index, SectionSelector provider) {
        this.index = index;
        this.provider = provider;
    }

    public Mono<Answer> ask(String question) {
        return Mono.defer(() -> {
            List<ProtocolSection> candidates = index.retrieve(question);
            if (candidates.isEmpty()) {
                return Mono.just(noProtocol());
            }
            return provider.select(question, candidates).map(indices -> response(indices, candidates))
                    .defaultIfEmpty(noProtocol());
        });
    }

    private static Answer response(List<Integer> indices, List<ProtocolSection> candidates) {
        if (indices.isEmpty() || indices.size() > candidates.size()) {
            return noProtocol();
        }
        var selected = new LinkedHashSet<ProtocolSection>();
        for (Integer index : indices) {
            if (index == null || index < 1 || index > candidates.size()) {
                return noProtocol();
            }
            selected.add(candidates.get(index - 1));
        }
        String text = selected.stream().map(ProtocolSection::text).collect(Collectors.joining("\n\n"));
        return new Answer(text, selected.stream().map(section ->
                new Source(section.protocol(), section.section())).toList());
    }

    private static Answer noProtocol() {
        return new Answer(NO_PROTOCOL, List.of());
    }

    public interface ProtocolIndex {
        List<ProtocolSection> retrieve(String question);
    }

    public interface SectionSelector {
        /** Returns one-based indices into the candidate sections, or an empty selection when evidence is insufficient. */
        Mono<List<Integer>> select(String question, List<ProtocolSection> candidates);
    }

    public static final class ProviderUnavailable extends RuntimeException {
        public ProviderUnavailable(Throwable cause) {
            super("El proveedor LLM no está disponible. Intente más tarde.", cause);
        }
    }

    public record Source(
            @JsonProperty("protocolo") String protocol,
            @JsonProperty("seccion") String section
    ) {}

    public record Answer(
            @JsonProperty("respuesta") String response,
            @JsonProperty("fuentes") List<Source> sources
    ) {}
}
