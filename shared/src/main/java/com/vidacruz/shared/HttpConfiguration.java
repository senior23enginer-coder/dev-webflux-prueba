package com.vidacruz.shared;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Set;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.config.ResourceHandlerRegistry;
import org.springframework.web.reactive.config.WebFluxConfigurer;
import org.springframework.web.server.WebFilter;

/** Authenticates API requests and propagates a correlation ID without logging credentials. */
@Configuration(proxyBeanMethods = false)
public class HttpConfiguration implements WebFluxConfigurer {
    public static final String CORRELATION_ID = "X-Correlation-Id";
    private static final Set<String> DOCUMENTATION_FILES = Set.of(
            "index.html", "openapi.yaml", "swagger-initializer.js", "swagger-ui.css", "swagger-ui-bundle.js");
    private final String documentationPath;

    public HttpConfiguration(@Value("${app.documentation-path}") String documentationPath) {
        this.documentationPath = documentationPath;
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler(documentationPath + "/**").addResourceLocations(
                "classpath:/api-docs-ui/", "classpath:/api-docs-contract/",
                "classpath:/META-INF/resources/webjars/swagger-ui/5.36.0/");
    }

    @Bean
    WebFilter httpFilter(@Value("${app.api-key:}") String key) {
        var log = LoggerFactory.getLogger(HttpConfiguration.class);
        byte[] expected = key.getBytes(StandardCharsets.UTF_8);
        return (exchange, chain) -> {
            var request = exchange.getRequest();
            String supplied = request.getHeaders().getFirst(CORRELATION_ID);
            String correlationId = supplied != null && supplied.matches("[A-Za-z0-9_.-]{1,80}")
                    ? supplied : UUID.randomUUID().toString();
            exchange.getAttributes().put(CORRELATION_ID, correlationId);
            var response = exchange.getResponse();
            response.getHeaders().set(CORRELATION_ID, correlationId);
            String path = request.getPath().value();
            boolean probe = path.equals("/actuator/health/liveness") || path.equals("/actuator/health/readiness");
            String docsPrefix = documentationPath + "/";
            boolean documentation = (HttpMethod.GET.equals(request.getMethod()) || HttpMethod.HEAD.equals(request.getMethod()))
                    && path.startsWith(docsPrefix) && DOCUMENTATION_FILES.contains(path.substring(docsPrefix.length()));
            String credential = request.getHeaders().getFirst("X-API-Key");
            response.beforeCommit(() -> {
                int code = response.getStatusCode() == null ? 200 : response.getStatusCode().value();
                log.atInfo().addKeyValue("correlacion", correlationId)
                        .addKeyValue("metodo", request.getMethod().name()).addKeyValue("estado", code)
                        .log("Solicitud HTTP");
                return reactor.core.publisher.Mono.empty();
            });
            if (!probe && !documentation && (expected.length == 0 || credential == null
                    || !MessageDigest.isEqual(expected, credential.getBytes(StandardCharsets.UTF_8)))) {
                response.setStatusCode(HttpStatus.UNAUTHORIZED);
                return response.setComplete();
            }
            return chain.filter(exchange);
        };
    }
}
