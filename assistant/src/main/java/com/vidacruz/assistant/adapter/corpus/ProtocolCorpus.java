package com.vidacruz.assistant.adapter.corpus;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.vidacruz.assistant.application.ClinicalConsultation.ProtocolIndex;
import com.vidacruz.assistant.domain.ProtocolSection;
import java.io.IOException;
import java.text.Normalizer;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** Ranks candidate protocol sections in memory after loading the supplied corpus at startup. */
@Component
public class ProtocolCorpus implements ProtocolIndex {
    private static final Set<String> STOP_WORDS = Set.of("cuales", "cuando", "como", "para", "ante",
            "cual", "dice", "tiene", "sobre", "primera", "puedo", "debe", "segun", "entre", "desde");
    private static final Map<String, Set<String>> TOPICS = Map.of(
            "PROTO-001", Set.of("hipertensiva", "hipertensivas", "hipertensivo", "hipertension", "001"),
            "PROTO-002", Set.of("sepsis", "septico", "septica", "qsofa", "002"),
            "PROTO-003", Set.of("deshidratacion", "deshidratado", "deshidratada", "003"));
    // Specific terms present in the supplied sections can identify evidence without the protocol topic.
    private static final Set<String> CONTENT_ANCHORS = Set.of(
            "nifedipino", "encefalopatia", "lactato", "hemocultivos", "cristaloides", "rehidratacion");
    private final List<SectionVector> index;

    public ProtocolCorpus(ObjectMapper json) throws IOException {
        try (var entry = new ClassPathResource("protocols.json").getInputStream()) {
            List<ProtocolSection> sections = json.readValue(entry, new TypeReference<>() {});
            this.index = sections.stream().map(section -> new SectionVector(section,
                    TOPICS.getOrDefault(section.protocol(), tokenize(section.title())),
                    tokenize(section.section() + " " + section.terms() + " " + section.text()))).toList();
        }
    }

    @Override
    public List<ProtocolSection> retrieve(String question) {
        Set<String> query = tokenize(question);
        Set<String> anchors = query.stream().filter(CONTENT_ANCHORS::contains).collect(Collectors.toUnmodifiableSet());
        return index.stream().filter(vector -> overlap(query, vector.topic()) > 0
                        || overlap(anchors, vector.content()) > 0)
                .map(vector -> new SearchResult(vector.section(), similarity(query, vector)))
                .sorted(Comparator.comparingDouble(SearchResult::score).reversed())
                .limit(4).map(SearchResult::section).toList();
    }

    private static double similarity(Set<String> query, SectionVector vector) {
        double product = overlap(query, vector.topic()) + 2 * overlap(query, vector.content());
        return product / Math.sqrt(query.size() * (vector.topic().size() + 4 * vector.content().size()));
    }

    private static long overlap(Set<String> left, Set<String> right) {
        return left.stream().filter(right::contains).count();
    }

    private static Set<String> tokenize(String value) {
        String normalized = Normalizer.normalize(value.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "");
        return Arrays.stream(normalized.split("[^a-z0-9]+"))
                .filter(word -> word.length() >= 3 && !STOP_WORDS.contains(word))
                .collect(Collectors.toUnmodifiableSet());
    }

    private record SectionVector(ProtocolSection section, Set<String> topic, Set<String> content) {}
    private record SearchResult(ProtocolSection section, double score) {}
}
