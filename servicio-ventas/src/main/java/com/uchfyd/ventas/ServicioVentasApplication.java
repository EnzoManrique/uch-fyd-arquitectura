package com.uchfyd.ventas;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Punto de entrada del Servicio de Ventas (UCH-FyD Ferretería Mayorista).
 * Arquitectura interna en capas: controller -> service -> domain -> repository.
 */
@SpringBootApplication
public class ServicioVentasApplication {

    public static void main(String[] args) {
        SpringApplication.run(ServicioVentasApplication.class, args);
    }
}
