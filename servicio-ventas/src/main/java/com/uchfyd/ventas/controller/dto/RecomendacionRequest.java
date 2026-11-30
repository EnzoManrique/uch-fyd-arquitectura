package com.uchfyd.ventas.controller.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/** Pedido al asistente: necesidad en lenguaje natural y, opcionalmente, un tope de presupuesto. */
public record RecomendacionRequest(
        @NotBlank @Size(min = 5, max = 500) String consulta,
        @DecimalMin(value = "0.01") BigDecimal presupuestoMaximo
) {
}
