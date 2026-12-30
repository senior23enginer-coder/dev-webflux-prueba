package com.vidacruz.asistente.aplicacion;

import com.vidacruz.asistente.dominio.Seccion;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.stream.Collectors;
import reactor.core.publisher.Mono;

public final class ConsultaClinica {
    public static final String SIN_PROTOCOLO = "No existe protocolo disponible para la pregunta.";
    private final IndiceProtocolos indice;
    private final Seleccionador proveedor;

    public ConsultaClinica(IndiceProtocolos indice, Seleccionador proveedor) {
        this.indice = indice;
        this.proveedor = proveedor;
    }

    public Mono<Respuesta> consultar(String pregunta) {
        return Mono.defer(() -> {
            List<Seccion> candidatas = indice.recuperar(pregunta);
            if (candidatas.isEmpty()) {
                return Mono.just(sinProtocolo());
            }
            return proveedor.seleccionar(pregunta, candidatas).map(indices -> respuesta(indices, candidatas))
                    .defaultIfEmpty(sinProtocolo());
        });
    }

    private static Respuesta respuesta(List<Integer> indices, List<Seccion> candidatas) {
        if (indices.isEmpty() || indices.size() > candidatas.size()) {
            return sinProtocolo();
        }
        var seleccionadas = new LinkedHashSet<Seccion>();
        for (Integer indice : indices) {
            if (indice == null || indice < 1 || indice > candidatas.size()) {
                return sinProtocolo();
            }
            seleccionadas.add(candidatas.get(indice - 1));
        }
        String texto = seleccionadas.stream().map(Seccion::texto).collect(Collectors.joining("\n\n"));
        return new Respuesta(texto, seleccionadas.stream().map(seccion ->
                new Fuente(seccion.protocolo(), seccion.seccion())).toList());
    }

    private static Respuesta sinProtocolo() {
        return new Respuesta(SIN_PROTOCOLO, List.of());
    }

    public interface IndiceProtocolos {
        List<Seccion> recuperar(String pregunta);
    }

    public interface Seleccionador {
        Mono<List<Integer>> seleccionar(String pregunta, List<Seccion> candidatas);
    }

    public static final class ProveedorIndisponible extends RuntimeException {
        public ProveedorIndisponible(Throwable causa) {
            super("El proveedor LLM no está disponible. Intente más tarde.", causa);
        }
    }

    public record Fuente(String protocolo, String seccion) {}

    public record Respuesta(String respuesta, List<Fuente> fuentes) {}
}
