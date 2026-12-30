package com.vidacruz.comun;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.WebFilter;

@Configuration(proxyBeanMethods = false)
public class ConfiguracionHttp {
    public static final String CORRELACION = "X-Correlation-Id";

    @Bean
    WebFilter controlHttp(@Value("${app.api-key:}") String clave) {
        var log = LoggerFactory.getLogger(ConfiguracionHttp.class);
        byte[] esperada = clave.getBytes(StandardCharsets.UTF_8);
        return (exchange, chain) -> {
            var solicitud = exchange.getRequest();
            String recibida = solicitud.getHeaders().getFirst(CORRELACION);
            String correlacion = recibida != null && recibida.matches("[A-Za-z0-9_.-]{1,80}")
                    ? recibida : UUID.randomUUID().toString();
            exchange.getAttributes().put(CORRELACION, correlacion);
            var respuesta = exchange.getResponse();
            respuesta.getHeaders().set(CORRELACION, correlacion);
            String ruta = solicitud.getPath().value();
            boolean sonda = ruta.equals("/actuator/health/liveness") || ruta.equals("/actuator/health/readiness");
            String credencial = solicitud.getHeaders().getFirst("X-API-Key");
            respuesta.beforeCommit(() -> {
                int codigo = respuesta.getStatusCode() == null ? 200 : respuesta.getStatusCode().value();
                log.atInfo().addKeyValue("correlacion", correlacion)
                        .addKeyValue("metodo", solicitud.getMethod().name()).addKeyValue("estado", codigo)
                        .log("Solicitud HTTP");
                return reactor.core.publisher.Mono.empty();
            });
            if (!sonda && (esperada.length == 0 || credencial == null
                    || !MessageDigest.isEqual(esperada, credencial.getBytes(StandardCharsets.UTF_8)))) {
                respuesta.setStatusCode(HttpStatus.UNAUTHORIZED);
                return respuesta.setComplete();
            }
            return chain.filter(exchange);
        };
    }
}
