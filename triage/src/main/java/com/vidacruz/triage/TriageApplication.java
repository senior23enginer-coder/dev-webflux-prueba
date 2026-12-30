package com.vidacruz.triage;

import com.vidacruz.comun.EventoTriage.Nivel;
import com.vidacruz.triage.aplicacion.PublicarEventos;
import com.vidacruz.triage.aplicacion.TriageService;
import com.vidacruz.triage.aplicacion.TriageStore;
import com.vidacruz.triage.dominio.Clasificador;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.ReactiveTransactionManager;
import org.springframework.transaction.reactive.TransactionalOperator;

@SpringBootApplication(scanBasePackages = {"com.vidacruz.triage", "com.vidacruz.comun"})
@EnableScheduling
public class TriageApplication {
    public static void main(String[] args) {
        SpringApplication.run(TriageApplication.class, args);
    }

    @Bean
    Clock reloj() {
        return Clock.systemUTC();
    }

    @Bean
    TransactionalOperator transacciones(ReactiveTransactionManager gestor) {
        return TransactionalOperator.create(gestor);
    }

    @Bean
    TriageService triage(TriageStore datos, Clock reloj, MeterRegistry metricas,
                         @Value("${app.sla.critico}") int critico, @Value("${app.sla.urgente}") int urgente,
                         @Value("${app.sla.urgente-2}") int urgente2, @Value("${app.sla.no-urgente}") int noUrgente,
                         @Value("${app.sla.no-urgente-2}") int noUrgente2) {
        return new TriageService(datos, new Clasificador(), reloj, metricas, Map.of(
                Nivel.CRITICO, critico, Nivel.URGENTE, urgente, Nivel.URGENTE_2, urgente2,
                Nivel.NO_URGENTE, noUrgente, Nivel.NO_URGENTE_2, noUrgente2));
    }

    @Bean
    PublicarEventos publicarEventos(PublicarEventos.Pendientes pendientes, PublicarEventos.Emisor emisor) {
        return new PublicarEventos(pendientes, emisor);
    }
}
