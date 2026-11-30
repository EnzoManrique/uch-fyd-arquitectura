package com.uchfyd.ventas.controller;

import com.uchfyd.ventas.controller.dto.CrearPedidoRequest;
import com.uchfyd.ventas.controller.dto.PaginaPedidosResponse;
import com.uchfyd.ventas.controller.dto.PedidoResponse;
import com.uchfyd.ventas.security.JwtAuthFilter;
import com.uchfyd.ventas.security.UsuarioAutenticado;
import com.uchfyd.ventas.service.ConfirmarPedidoService;
import com.uchfyd.ventas.service.PedidoTransaccionalService.ResultadoConfirmacion;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * Pedidos. Todas las rutas requieren JWT válido (lo verifica JwtAuthFilter).
 * POST exige la cabecera Idempotency-Key (se valida en el servicio).
 */
@RestController
@RequestMapping("/v1/pedidos")
public class PedidoController {

    private final ConfirmarPedidoService confirmarPedidoService;

    public PedidoController(ConfirmarPedidoService confirmarPedidoService) {
        this.confirmarPedidoService = confirmarPedidoService;
    }

    @PostMapping
    public ResponseEntity<PedidoResponse> crear(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody CrearPedidoRequest body,
            HttpServletRequest request) {
        ResultadoConfirmacion resultado =
                confirmarPedidoService.confirmar(usuario(request), idempotencyKey, body);
        // 201 si se creó un pedido nuevo; 200 si fue un reintento idempotente (devuelve el original)
        HttpStatus status = resultado.esReintentoIdempotente() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(resultado.pedido());
    }

    @GetMapping
    public PaginaPedidosResponse listar(@RequestParam(defaultValue = "0") int page,
                                        @RequestParam(defaultValue = "20") int size,
                                        HttpServletRequest request) {
        return confirmarPedidoService.listar(usuario(request), page, size);
    }

    @GetMapping("/{numero}")
    public PedidoResponse obtener(@PathVariable String numero, HttpServletRequest request) {
        return confirmarPedidoService.obtenerPorNumero(usuario(request), numero);
    }

    private UsuarioAutenticado usuario(HttpServletRequest request) {
        return (UsuarioAutenticado) request.getAttribute(JwtAuthFilter.ATRIBUTO_USUARIO);
    }
}
