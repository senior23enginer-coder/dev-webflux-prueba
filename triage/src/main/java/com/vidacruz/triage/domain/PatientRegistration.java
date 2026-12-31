package com.vidacruz.triage.domain;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;

/** Captures the registration inputs. JSON names are preserved for existing HTTP clients and stored records. */
public record PatientRegistration(
        @NotBlank @Size(min = 3, max = 100) @JsonProperty("nombreCompleto") String fullName,
        @NotNull @Min(0) @Max(120) @JsonProperty("edad") Integer age,
        @NotNull @Min(20) @Max(250) @JsonProperty("frecuenciaCardiaca") Integer heartRate,
        @NotNull @Min(60) @Max(260) @JsonProperty("presionSistolica") Integer systolicPressure,
        @NotNull @Min(30) @Max(160) @JsonProperty("presionDiastolica") Integer diastolicPressure,
        @NotNull @DecimalMin("70") @DecimalMax("100") BigDecimal spo2,
        @NotNull @DecimalMin("34.0") @DecimalMax("42.0") @JsonProperty("temperatura") BigDecimal temperature,
        @NotNull @Min(0) @Max(10) @JsonProperty("dolor") Integer pain,
        @NotNull @Min(3) @Max(15) Integer gcs,
        @NotBlank @JsonProperty("quejaPrincipal") String chiefComplaint
) {
}
