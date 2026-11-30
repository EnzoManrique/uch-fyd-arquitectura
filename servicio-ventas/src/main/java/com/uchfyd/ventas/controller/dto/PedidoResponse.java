package com.uchfyd.ventas.controller.dto;

import com.uchfyd.ventas.domain.LineaPedido;
import com.uchfyd.ventas.domain.Pedido;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record PedidoResponse(
        String numero,
        String clienteId,
        String clienteNombre,
        String estado,
        Instant fechaCreacion,
        BigDecimal total,
        List<LineaPedidoResponse> lineas
) {
    public record LineaPedidoResponse(
            String codigoArticulo,
            String nombreArticulo,
            Integer cantidad,
            BigDecimal precioUnitario,
            BigDecimal subtotal
    ) {
        public static LineaPedidoResponse desdeEntidad(LineaPedido l) {
            return new LineaPedidoResponse(
                    l.getCodigoArticulo(),
                    l.getNombreArticulo(),
                    l.getCantidad(),
                    l.getPrecioUnitario(),
                    l.getSubtotal()
            );
        }
    }

    public static PedidoResponse desdeEntidad(Pedido p) {
        List<LineaPedidoResponse> lineasDto = p.getLineas().stream()
                .map(LineaPedidoResponse::desdeEntidad)
                .toList();

        return new PedidoResponse(
                p.getNumero(),
                p.getClienteId(),
                p.getNombreCliente(),
                p.getEstado().name(),
                p.getFechaCreacion(),
                p.getImporteTotal(),
                lineasDto
        );
    }
}
