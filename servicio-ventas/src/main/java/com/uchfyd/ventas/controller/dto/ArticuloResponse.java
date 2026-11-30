package com.uchfyd.ventas.controller.dto;

import com.uchfyd.ventas.domain.Articulo;

import java.math.BigDecimal;

public record ArticuloResponse(
        Long id,
        String codigo,
        String nombre,
        String descripcion,
        String categoria,
        BigDecimal precioUnitario,
        Integer stock,
        boolean activo,
        String imagenUrl,
        Long version
) {
    public static ArticuloResponse desdeEntidad(Articulo a) {
        return new ArticuloResponse(
                a.getId(),
                a.getCodigo(),
                a.getNombre(),
                a.getDescripcion(),
                a.getCategoria(),
                a.getPrecioUnitario(),
                a.getStock(),
                a.isActivo(),
                a.getImagenUrl(),
                a.getVersion()
        );
    }
}
