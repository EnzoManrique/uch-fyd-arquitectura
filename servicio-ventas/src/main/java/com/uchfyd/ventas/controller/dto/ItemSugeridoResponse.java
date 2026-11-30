package com.uchfyd.ventas.controller.dto;

import java.math.BigDecimal;

/** Línea sugerida. Precio y subtotal salen SIEMPRE de PostgreSQL, nunca del LLM. */
public record ItemSugeridoResponse(
        String codigoArticulo,
        String nombre,
        int cantidad,
        BigDecimal precioUnitario,
        BigDecimal subtotal
) {
}
