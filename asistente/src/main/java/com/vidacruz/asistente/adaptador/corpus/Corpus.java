package com.vidacruz.asistente.adaptador.corpus;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.vidacruz.asistente.aplicacion.ConsultaClinica.IndiceProtocolos;
import com.vidacruz.asistente.dominio.Seccion;
import java.io.IOException;
import java.text.Normalizer;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

@Component
public class Corpus implements IndiceProtocolos {
    private static final Set<String> PALABRAS_COMUNES = Set.of("cuales", "cuando", "como", "para", "ante",
            "cual", "dice", "tiene", "sobre", "primera", "puedo", "debe", "segun", "entre", "desde");
    private static final Map<String, Set<String>> TEMAS = Map.of(
            "PROTO-001", Set.of("hipertensiva", "hipertensivas", "hipertensivo", "hipertension", "001"),
            "PROTO-002", Set.of("sepsis", "septico", "septica", "qsofa", "002"),
            "PROTO-003", Set.of("deshidratacion", "deshidratado", "deshidratada", "003"));
    private final List<VectorSeccion> indice;

    public Corpus(ObjectMapper json) throws IOException {
        try (var entrada = new ClassPathResource("protocolos.json").getInputStream()) {
            List<Seccion> secciones = json.readValue(entrada, new TypeReference<>() {});
            this.indice = secciones.stream().map(seccion -> new VectorSeccion(seccion,
                    TEMAS.getOrDefault(seccion.protocolo(), palabras(seccion.titulo())),
                    palabras(seccion.seccion() + " " + seccion.terminos() + " " + seccion.texto()))).toList();
        }
    }

    @Override
    public List<Seccion> recuperar(String pregunta) {
        Set<String> consulta = palabras(pregunta);
        return indice.stream().filter(vector -> coincidencias(consulta, vector.tema()) > 0)
                .map(vector -> new Resultado(vector.seccion(), similitud(consulta, vector)))
                .sorted(Comparator.comparingDouble(Resultado::puntuacion).reversed())
                .limit(4).map(Resultado::seccion).toList();
    }

    private static double similitud(Set<String> consulta, VectorSeccion vector) {
        double producto = coincidencias(consulta, vector.tema()) + 2 * coincidencias(consulta, vector.contenido());
        return producto / Math.sqrt(consulta.size() * (vector.tema().size() + 4 * vector.contenido().size()));
    }

    private static long coincidencias(Set<String> izquierdo, Set<String> derecho) {
        return izquierdo.stream().filter(derecho::contains).count();
    }

    private static Set<String> palabras(String valor) {
        String normalizado = Normalizer.normalize(valor.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "");
        return Arrays.stream(normalizado.split("[^a-z0-9]+"))
                .filter(palabra -> palabra.length() >= 3 && !PALABRAS_COMUNES.contains(palabra))
                .collect(Collectors.toUnmodifiableSet());
    }

    private record VectorSeccion(Seccion seccion, Set<String> tema, Set<String> contenido) {}
    private record Resultado(Seccion seccion, double puntuacion) {}
}
