package com.uchfyd.gateway.config;

import com.uchfyd.gateway.http.Problemas;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebExceptionHandler;
import reactor.core.publisher.Mono;

import java.net.ConnectException;
import java.net.UnknownHostException;
import java.util.concurrent.TimeoutException;

/**
 * Convierte cualquier excepción del Gateway (ruta inexistente, servicio caído, timeout) en
 * application/problem+json. Order -2 para ganarle al manejador por defecto de Spring Boot (-1).
 */
@Component
@Order(-2)
public class ManejadorErroresGlobal implements WebExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ManejadorErroresGlobal.class);

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable ex) {
        if (exchange.getResponse().isCommitted()) {
            return Mono.error(ex);
        }

        HttpStatusCode status;
        String slug;
        String titulo;
        String detalle;

        if (esCausa(ex, ConnectException.class) || esCausa(ex, UnknownHostException.class)) {
            status = HttpStatus.SERVICE_UNAVAILABLE;
            slug = "servicio-no-disponible";
            titulo = "Servicio no disponible";
            detalle = "El servicio destino no está disponible en este momento.";
        } else if (esCausa(ex, TimeoutException.class)) {
            status = HttpStatus.GATEWAY_TIMEOUT;
            slug = "tiempo-agotado";
            titulo = "Tiempo de espera agotado";
            detalle = "El servicio destino no respondió a tiempo.";
        } else if (ex instanceof ResponseStatusException rse) {
            status = rse.getStatusCode();
            HttpStatus hs = HttpStatus.resolve(status.value());
            titulo = hs != null ? hs.getReasonPhrase() : "Error";
            slug = status.value() == 404 ? "ruta-no-encontrada" : "error-gateway";
            detalle = status.value() == 404
                    ? "No existe la ruta " + exchange.getRequest().getURI().getPath() + " en el contrato."
                    : (rse.getReason() != null ? rse.getReason() : titulo);
        } else {
            log.error("Error inesperado en el Gateway", ex);
            status = HttpStatus.INTERNAL_SERVER_ERROR;
            slug = "error-interno";
            titulo = "Error interno";
            detalle = "Ocurrió un error inesperado en el Gateway.";
        }

        return Problemas.escribir(exchange, status, slug, titulo, detalle, null);
    }

    private boolean esCausa(Throwable ex, Class<? extends Throwable> tipo) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (tipo.isInstance(t)) {
                return true;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return false;
    }
}
