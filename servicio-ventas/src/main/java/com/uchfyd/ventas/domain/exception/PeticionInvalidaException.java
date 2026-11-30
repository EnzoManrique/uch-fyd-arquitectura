package com.uchfyd.ventas.domain.exception;

import org.springframework.http.HttpStatus;

public class PeticionInvalidaException extends VentasException {
    public PeticionInvalidaException(String detalle) {
        super(HttpStatus.BAD_REQUEST, "peticion-invalida", "Petición inválida", detalle);
    }
}
