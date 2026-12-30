package com.vidacruz.triage.dominio;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;

public record RegistroPaciente(
        @NotBlank @Size(min = 3, max = 100) String nombreCompleto,
        @NotNull @Min(0) @Max(120) Integer edad,
        @NotNull @Min(20) @Max(250) Integer frecuenciaCardiaca,
        @NotNull @Min(60) @Max(260) Integer presionSistolica,
        @NotNull @Min(30) @Max(160) Integer presionDiastolica,
        @NotNull @DecimalMin("70") @DecimalMax("100") BigDecimal spo2,
        @NotNull @DecimalMin("34.0") @DecimalMax("42.0") BigDecimal temperatura,
        @NotNull @Min(0) @Max(10) Integer dolor,
        @NotNull @Min(3) @Max(15) Integer gcs,
        @NotBlank String quejaPrincipal) {
}
