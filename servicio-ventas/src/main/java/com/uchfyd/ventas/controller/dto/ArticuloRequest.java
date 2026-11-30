package com.uchfyd.ventas.controller.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * DTO de entrada para alta (POST) y actualización (PUT) de artículos del catálogo.
 * El campo version es opcional y permite control optimista explícito en PUT.
 */
public record ArticuloRequest(
        @NotBlank(message = "El código es obligatorio")
        @Size(min = 2, max = 50, message = "El código debe tener entre 2 y 50 caracteres")
        String codigo,

        @NotBlank(message = "El nombre es obligatorio")
        @Size(min = 2, max = 150, message = "El nombre debe tener entre 2 y 150 caracteres")
        String nombre,

        @Size(max = 500, message = "La descripción no puede superar los 500 caracteres")
        String descripcion,

        @NotBlank(message = "La categoría es obligatoria")
        @Size(max = 80, message = "La categoría no puede superar los 80 caracteres")
        String categoria,

        @NotNull(message = "El precio unitario es obligatorio")
        @DecimalMin(value = "0.01", message = "El precio unitario debe ser al menos 0.01")
        BigDecimal precioUnitario,

        @NotNull(message = "El stock es obligatorio")
        @Min(value = 0, message = "El stock no puede ser negativo")
        Integer stock,

        Boolean activo,

        @Size(max = 500, message = "La URL de imagen no puede superar los 500 caracteres")
        String imagenUrl,

        Long version
) {
}
