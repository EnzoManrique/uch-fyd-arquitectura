package com.uchfyd.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * API Gateway de UCH-FyD (ADR 7): único punto público del sistema (puerto 8080).
 * Ruteo, JWT en el borde, rate limiting, caché HTTP, CORS y X-Request-ID. Sin lógica de negocio.
 */
@SpringBootApplication
public class GatewayApplication {
    public static void main(String[] args) {
        SpringApplication.run(GatewayApplication.class, args);
    }
}
