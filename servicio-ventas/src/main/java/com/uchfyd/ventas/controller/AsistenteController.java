package com.uchfyd.ventas.controller;

import com.uchfyd.ventas.controller.dto.RecomendacionRequest;
import com.uchfyd.ventas.controller.dto.RecomendacionResponse;
import com.uchfyd.ventas.service.AsistenteComprasService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Asistente de Compras con IA. Requiere JWT (lo exige JwtAuthFilter: la ruta no es pública).
 * Sin lógica de negocio: delega en el servicio.
 */
@RestController
@RequestMapping("/v1/asistente")
public class AsistenteController {

    private final AsistenteComprasService asistenteService;

    public AsistenteController(AsistenteComprasService asistenteService) {
        this.asistenteService = asistenteService;
    }

    @PostMapping("/recomendar")
    public RecomendacionResponse recomendar(@Valid @RequestBody RecomendacionRequest request) {
        return asistenteService.recomendar(request);
    }
}
