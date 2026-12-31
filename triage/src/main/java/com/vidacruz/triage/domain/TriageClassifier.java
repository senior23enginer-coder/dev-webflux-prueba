package com.vidacruz.triage.domain;

import com.vidacruz.shared.TriageEvent.Level;
import java.math.BigDecimal;
import java.util.Locale;
import java.util.Set;
/** Applies the clinical rules in descending order of severity before checking administrative complaints. */
public class TriageClassifier {
    private static final Set<String> ADMINISTRATIVE_COMPLAINTS = Set.of("documentos", "recolección de resultados",
            "renovación de recetario", "vacunación", "seguimiento");
    private static final BigDecimal CRITICAL_OXYGEN = BigDecimal.valueOf(90);
    private static final BigDecimal URGENT_OXYGEN = BigDecimal.valueOf(93);
    private static final BigDecimal URGENT_FEVER = new BigDecimal("38.5");
    private static final BigDecimal FEVER = new BigDecimal("38.0");

    public Level classify(PatientRegistration patient) {
        int rate = patient.heartRate();
        int systolic = patient.systolicPressure();
        BigDecimal oxygen = patient.spo2();
        BigDecimal temperature = patient.temperature();
        int gcs = patient.gcs();

        if (rate < 40 || rate > 120 || oxygen.compareTo(CRITICAL_OXYGEN) < 0 || systolic < 90 || gcs <= 8) {
            return Level.CRITICO;
        }
        if (oxygen.compareTo(URGENT_OXYGEN) <= 0 || systolic <= 100
                || temperature.compareTo(URGENT_FEVER) >= 0 || gcs <= 13) {
            return Level.URGENTE;
        }
        if (rate >= 90 || temperature.compareTo(FEVER) >= 0 || patient.pain() >= 7) {
            return Level.URGENTE_2;
        }
        return ADMINISTRATIVE_COMPLAINTS.contains(patient.chiefComplaint().strip().toLowerCase(Locale.ROOT))
                ? Level.NO_URGENTE_2 : Level.NO_URGENTE;
    }
}
