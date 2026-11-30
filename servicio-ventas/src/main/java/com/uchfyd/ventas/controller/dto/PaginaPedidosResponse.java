package com.uchfyd.ventas.controller.dto;

import java.util.List;

public record PaginaPedidosResponse(
        List<PedidoResponse> contenido,
        int page,
        int size,
        long totalElementos,
        int totalPaginas
) {
}
