package com.vidacruz.triage.domain;

import com.vidacruz.shared.TriageEvent.Status;
import com.vidacruz.shared.TriageEvent.Level;
import java.time.Instant;
import java.util.UUID;

/** Patient state and transition policy. The version increases for each audited change. */
public record Patient(UUID id, PatientRegistration data, Level level, int slaMinutes, Status status,
                       boolean escalated, Instant registeredAt, Instant statusSince, long version) {
    public static boolean allows(Status current, Status next) {
        return (current == Status.REGISTRADO && next == Status.EN_CONSULTA)
                || (current != Status.ALTA && next == Status.ALTA);
    }
}
