package com.vidacruz.shared;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.introspect.BeanPropertyDefinition;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.support.WebExchangeBindException;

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
        var details = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Hay campos inválidos");
        details.setProperty("campos", fields);
        return details;
    }
}
