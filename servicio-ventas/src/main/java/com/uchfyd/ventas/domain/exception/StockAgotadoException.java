package com.uchfyd.ventas.domain.exception;

import org.springframework.http.HttpStatus;

public class StockAgotadoException extends VentasException {
    public StockAgotadoException(String detalle) {
        super(HttpStatus.CONFLICT, "stock-agotado", "Stock agotado", detalle);
    }
}
