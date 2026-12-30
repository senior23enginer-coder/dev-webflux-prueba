package com.vidacruz.triage.dominio;

import com.vidacruz.comun.EventoTriage.Estado;
import com.vidacruz.comun.EventoTriage.Nivel;
import java.time.Instant;
import java.util.UUID;

public record Paciente(UUID id, RegistroPaciente datos, Nivel nivel, int slaMinutos, Estado estado,
                       boolean escalado, Instant fechaRegistro, Instant desdeEstado, long version) {
    public static boolean permite(Estado actual, Estado siguiente) {
        return (actual == Estado.REGISTRADO && siguiente == Estado.EN_CONSULTA)
                || (actual != Estado.ALTA && siguiente == Estado.ALTA);
    }
}
