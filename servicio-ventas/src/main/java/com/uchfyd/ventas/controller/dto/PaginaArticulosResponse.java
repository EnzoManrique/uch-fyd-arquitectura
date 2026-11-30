package com.uchfyd.ventas.controller.dto;

import java.util.List;

public record PaginaArticulosResponse(
        List<ArticuloResponse> contenido,
        int page,
        int size,
        long totalElementos,
        int totalPaginas
) {
}
