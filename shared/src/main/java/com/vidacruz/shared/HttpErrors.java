package com.vidacruz.shared;

import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.introspect.BeanPropertyDefinition;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.support.WebExchangeBindException;
import org.springframework.web.server.ServerWebInputException;

/** Reports validation errors using the same field names as the HTTP request body. */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class HttpErrors {
    private final ObjectMapper json;

    HttpErrors(ObjectMapper json) {
        this.json = json;
    }

    @ExceptionHandler(WebExchangeBindException.class)
    ProblemDetail validate(WebExchangeBindException error) {
        Object target = error.getTarget();
        Map<String, String> wireNames = target == null ? Map.of() : json.getDeserializationConfig()
                .introspect(json.constructType(target.getClass())).findProperties().stream()
                .collect(Collectors.toMap(BeanPropertyDefinition::getInternalName, BeanPropertyDefinition::getName));
        Map<String, String> fields = new TreeMap<>();
        error.getFieldErrors().forEach(field -> {
            String name = wireNames.getOrDefault(field.getField(), field.getField());
            fields.putIfAbsent(name, field.getDefaultMessage());
        });
        return invalidFields(fields);
    }

    /** Reports malformed field values before Bean Validation receives a decoded object. */
    @ExceptionHandler(ServerWebInputException.class)
    ProblemDetail decode(ServerWebInputException error) {
        for (Throwable cause = error.getCause(); cause != null; cause = cause.getCause()) {
            if (cause instanceof JsonMappingException mapping) {
                String field = mapping.getPath().stream().map(JsonMappingException.Reference::getFieldName)
                        .filter(Objects::nonNull).collect(Collectors.joining("."));
                if (!field.isEmpty()) {
                    return invalidFields(Map.of(field, "El valor no tiene el tipo JSON requerido"));
                }
            }
        }
        return error.getBody();
    }

    private static ProblemDetail invalidFields(Map<String, String> fields) {
        var details = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Hay campos inválidos");
        details.setProperty("campos", fields);
        return details;
    }
}
