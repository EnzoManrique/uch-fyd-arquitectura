package com.uchfyd.ventas.domain.exception;

import org.springframework.http.HttpStatus;

public class ConflictoNegocioException extends VentasException {
    public ConflictoNegocioException(String slug, String titulo, String detalle) {
        super(HttpStatus.CONFLICT, slug, titulo, detalle);
    }
}
