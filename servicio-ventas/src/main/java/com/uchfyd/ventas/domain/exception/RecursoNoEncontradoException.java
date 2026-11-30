package com.uchfyd.ventas.domain.exception;

import org.springframework.http.HttpStatus;

public class RecursoNoEncontradoException extends VentasException {
    public RecursoNoEncontradoException(String detalle) {
        super(HttpStatus.NOT_FOUND, "recurso-no-encontrado", "Recurso no encontrado", detalle);
    }
}
