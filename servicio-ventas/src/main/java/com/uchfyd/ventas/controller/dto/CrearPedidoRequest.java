package com.uchfyd.ventas.controller.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;

public record CrearPedidoRequest(
        @NotEmpty(message = "El pedido debe incluir al menos un artículo")
        @Valid
        List<LineaPedidoRequest> items
) {
    public record LineaPedidoRequest(
            @NotBlank(message = "El código de artículo es obligatorio")
            String codigoArticulo,

            @NotNull(message = "La cantidad es obligatoria")
            @Min(value = 1, message = "La cantidad mínima por artículo es 1")
            Integer cantidad
    ) {
    }
}
