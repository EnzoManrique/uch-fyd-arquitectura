package com.uchfyd.ventas.domain.exception;

import org.springframework.http.HttpStatus;

public class AccesoDenegadoException extends VentasException {
    public AccesoDenegadoException(String detalle) {
        super(HttpStatus.FORBIDDEN, "acceso-denegado", "Acceso denegado", detalle);
    }
}
