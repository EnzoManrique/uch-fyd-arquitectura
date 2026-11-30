package com.uchfyd.ventas.controller.dto;

import java.math.BigDecimal;
import java.util.List;

/** Respuesta del asistente. origen = "IA" (Gemini) o "FALLBACK" (búsqueda por palabras clave). */
public record RecomendacionResponse(
        String explicacion,
        List<ItemSugeridoResponse> itemsSugeridos,
        BigDecimal importeEstimado,
        String origen
) {
}
