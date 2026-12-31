package com.vidacruz.assistant.domain;

import com.fasterxml.jackson.annotation.JsonProperty;
/** A section of the supplied corpus, including the metadata required to cite it. */
public record ProtocolSection(
        @JsonProperty("protocolo") String protocol,
        @JsonProperty("titulo") String title,
        @JsonProperty("seccion") String section,
        @JsonProperty("terminos") String terms,
        @JsonProperty("texto") String text
) {}
