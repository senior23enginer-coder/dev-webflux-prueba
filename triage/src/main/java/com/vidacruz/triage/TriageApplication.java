package com.vidacruz.triage;

import java.time.Clock;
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
}
