package com.vidacruz.comun;

import java.time.Instant;
import java.util.UUID;

public record EventoTriage(
        int esquema, UUID eventoId, UUID pacienteId, long version, Instant timestamp,
        String tipo, Nivel nivel, Estado estado, boolean escalado, String correlacion) {
    public static final String TOPIC = "triaje.eventos";

    public enum Nivel { CRITICO, URGENTE, URGENTE_2, NO_URGENTE, NO_URGENTE_2 }

    public enum Estado {
        REGISTRADO, EN_CONSULTA, ALTA;

        public boolean permite(Estado siguiente) {
            return (this == REGISTRADO && siguiente == EN_CONSULTA)
                    || (this != ALTA && siguiente == ALTA);
        }
    }
}
