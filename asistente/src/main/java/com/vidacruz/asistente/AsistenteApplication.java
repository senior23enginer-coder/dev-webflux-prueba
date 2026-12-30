package com.vidacruz.asistente;

import com.vidacruz.asistente.aplicacion.ConsultaClinica;
import com.vidacruz.asistente.aplicacion.EstadoUrgencias;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication(scanBasePackages = {"com.vidacruz.asistente", "com.vidacruz.comun"})
public class AsistenteApplication {
    public static void main(String[] args) {
        SpringApplication.run(AsistenteApplication.class, args);
    }

    @Bean
    ConsultaClinica consultas(ConsultaClinica.IndiceProtocolos indice, ConsultaClinica.Seleccionador seleccionador) {
        return new ConsultaClinica(indice, seleccionador);
    }

    @Bean
    EstadoUrgencias urgencias(EstadoUrgencias.Proyeccion proyeccion) {
        return new EstadoUrgencias(proyeccion);
    }
}
