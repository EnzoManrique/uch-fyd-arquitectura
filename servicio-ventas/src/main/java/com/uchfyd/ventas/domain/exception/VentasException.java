package com.uchfyd.ventas.domain.exception;

import org.springframework.http.HttpStatus;

/**
 * Excepción base de negocio del Servicio de Ventas.
 * Mapeada a Problem Details (RFC 9457) por GlobalExceptionHandler.
 */
public class VentasException extends RuntimeException {

    private final HttpStatus status;
    private final String slug;
    private final String titulo;

    public VentasException(HttpStatus status, String slug, String titulo, String detalle) {
        super(detalle);
        this.status = status;
        this.slug = slug;
        this.titulo = titulo;
    }

    public HttpStatus getStatus() { return status; }
    public String getSlug() { return slug; }
    public String getTitulo() { return titulo; }
}
