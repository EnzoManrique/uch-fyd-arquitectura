package com.uchfyd.ventas.domain.exception;

import org.springframework.http.HttpStatus;

public class IdempotenciaConflictoException extends VentasException {
    public IdempotenciaConflictoException(String detalle) {
        super(HttpStatus.UNPROCESSABLE_ENTITY, "idempotencia-cuerpo-distinto",
                "Conflicto de idempotencia", detalle);
    }
}
