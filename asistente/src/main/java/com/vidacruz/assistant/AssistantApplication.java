package com.vidacruz.assistant;

import com.vidacruz.assistant.application.ClinicalConsultation;
import com.vidacruz.assistant.application.EmergencyStatus;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

/** Wires the clinical consultation and emergency status use cases to their adapters. */
@SpringBootApplication(scanBasePackages = {"com.vidacruz.assistant", "com.vidacruz.shared"})
public class AssistantApplication {
    public static void main(String[] args) {
        SpringApplication.run(AssistantApplication.class, args);
    }

    @Bean
    ClinicalConsultation consultations(ClinicalConsultation.ProtocolIndex index, ClinicalConsultation.SectionSelector selector) {
        return new ClinicalConsultation(index, selector);
    }

    @Bean
    EmergencyStatus emergencyStatus(EmergencyStatus.Projection projection) {
        return new EmergencyStatus(projection);
    }
}
