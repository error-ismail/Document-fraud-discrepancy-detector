package com.example.documentocr;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class DocumentOcrApplication {
    public static void main(String[] args) {
        SpringApplication.run(DocumentOcrApplication.class, args);
    }
}