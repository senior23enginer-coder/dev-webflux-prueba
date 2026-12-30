package com.vidacruz.asistente;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(scanBasePackages = {"com.vidacruz.asistente", "com.vidacruz.comun"})
public class AsistenteApplication {
    public static void main(String[] args) {
        SpringApplication.run(AsistenteApplication.class, args);
    }
}
