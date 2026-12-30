package com.vidacruz.comun;

import java.util.Map;
import java.util.TreeMap;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.support.WebExchangeBindException;

@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class ErroresHttp {
    @ExceptionHandler(WebExchangeBindException.class)
    ProblemDetail validar(WebExchangeBindException error) {
        Map<String, String> campos = new TreeMap<>();
        error.getFieldErrors().forEach(campo -> campos.putIfAbsent(campo.getField(), campo.getDefaultMessage()));
        var detalle = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Hay campos inválidos");
        detalle.setProperty("campos", campos);
        return detalle;
    }
}
