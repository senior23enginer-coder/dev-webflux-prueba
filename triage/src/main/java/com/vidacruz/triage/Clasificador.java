package com.vidacruz.triage;

import com.vidacruz.comun.EventoTriage.Nivel;
import java.math.BigDecimal;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
class Clasificador {
    private static final Set<String> ADMINISTRATIVAS = Set.of("documentos", "recolección de resultados",
            "renovación de recetario", "vacunación", "seguimiento");
    private static final BigDecimal OXIGENO_CRITICO = BigDecimal.valueOf(90);
    private static final BigDecimal OXIGENO_URGENTE = BigDecimal.valueOf(93);
    private static final BigDecimal FIEBRE_URGENTE = new BigDecimal("38.5");
    private static final BigDecimal FIEBRE = new BigDecimal("38.0");

    Nivel clasificar(RegistroPaciente paciente) {
        int frecuencia = paciente.frecuenciaCardiaca();
        int sistolica = paciente.presionSistolica();
        BigDecimal oxigeno = paciente.spo2();
        BigDecimal temperatura = paciente.temperatura();
        int gcs = paciente.gcs();

        if (frecuencia < 40 || frecuencia > 120 || oxigeno.compareTo(OXIGENO_CRITICO) < 0 || sistolica < 90 || gcs <= 8) {
            return Nivel.CRITICO;
        }
        if (oxigeno.compareTo(OXIGENO_URGENTE) <= 0 || sistolica <= 100
                || temperatura.compareTo(FIEBRE_URGENTE) >= 0 || gcs <= 13) {
            return Nivel.URGENTE;
        }
        if (frecuencia >= 90 || temperatura.compareTo(FIEBRE) >= 0 || paciente.dolor() >= 7) {
            return Nivel.URGENTE_2;
        }
        return ADMINISTRATIVAS.contains(paciente.quejaPrincipal().strip().toLowerCase(Locale.ROOT))
                ? Nivel.NO_URGENTE_2 : Nivel.NO_URGENTE;
    }
}
