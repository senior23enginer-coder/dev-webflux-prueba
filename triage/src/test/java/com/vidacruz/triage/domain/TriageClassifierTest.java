package com.vidacruz.triage.domain;

import com.vidacruz.shared.TriageEvent.Status;
import com.vidacruz.shared.TriageEvent.Level;
import java.math.BigDecimal;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.assertj.core.api.Assertions.assertThat;

class TriageClassifierTest {
    private final TriageClassifier classifier = new TriageClassifier();

    @ParameterizedTest(name = "{0}")
    @CsvSource({
            "E1, 130,180,110,97,36.8,8,15,Dolor torácico,CRITICO",
            "E2, 95,150,95,91,37.0,4,15,Dificultad para respirar,URGENTE",
            "E3, 88,130,85,98,38.2,6,15,Fiebre,URGENTE_2",
            "E4, 72,120,80,99,36.5,2,15,Herida por cortar,NO_URGENTE",
            "E5, 70,115,75,99,36.4,0,15,Renovación de recetario,NO_URGENTE_2",
            "E6, 35,80,50,85,35.9,0,6,Inconsciente,CRITICO",
            "prioridad, 130,120,80,98,38.5,8,15,Vacunación,CRITICO",
            "límite crítico, 39,120,80,98,36.5,1,15,Seguimiento,CRITICO",
            "límite urgente, 40,120,80,93,36.5,1,15,Seguimiento,URGENTE",
            "fracción sobre el límite, 40,120,80,93.001,36.5,1,15,Seguimiento,NO_URGENTE_2",
            "límite temperatura, 89,120,80,98,38.5,1,15,Seguimiento,URGENTE"
    })
    void classifies(String testCase, int fc, int systolic, int diastolic, String spo2, String temperature,
                   int pain, int gcs, String queja, Level esperado) {
        var data = new PatientRegistration("Nombre de prueba", 30, fc, systolic, diastolic, new BigDecimal(spo2),
                new BigDecimal(temperature), pain, gcs, queja);
        assertThat(classifier.classify(data)).isEqualTo(esperado);
    }

    @ParameterizedTest
    @CsvSource({
            "REGISTRADO,REGISTRADO,false", "REGISTRADO,EN_CONSULTA,true", "REGISTRADO,ALTA,true",
            "EN_CONSULTA,REGISTRADO,false", "EN_CONSULTA,EN_CONSULTA,false", "EN_CONSULTA,ALTA,true",
            "ALTA,REGISTRADO,false", "ALTA,EN_CONSULTA,false", "ALTA,ALTA,false"
    })
    void validatesTransitions(Status from, Status to, boolean valid) {
        assertThat(Patient.allows(from, to)).isEqualTo(valid);
    }
}
