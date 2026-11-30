package com.uchfyd.ventas.controller;

import com.uchfyd.ventas.controller.dto.ArticuloRequest;
import com.uchfyd.ventas.controller.dto.ArticuloResponse;
import com.uchfyd.ventas.controller.dto.PaginaArticulosResponse;
import com.uchfyd.ventas.domain.exception.AccesoDenegadoException;
import com.uchfyd.ventas.security.JwtAuthFilter;
import com.uchfyd.ventas.security.UsuarioAutenticado;
import com.uchfyd.ventas.service.ConsultarCatalogoService;
import com.uchfyd.ventas.service.MantenerArticuloService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * Catálogo de artículos. GET es público; POST/PUT exigen rol admin (403 si no lo tiene).
 * El controller no tiene lógica de negocio: delega en los servicios.
 */
@RestController
@RequestMapping("/v1/articulos")
public class ArticuloController {

    private final ConsultarCatalogoService consultarCatalogoService;
    private final MantenerArticuloService mantenerArticuloService;

    public ArticuloController(ConsultarCatalogoService consultarCatalogoService,
                              MantenerArticuloService mantenerArticuloService) {
        this.consultarCatalogoService = consultarCatalogoService;
        this.mantenerArticuloService = mantenerArticuloService;
    }

    @GetMapping
    public PaginaArticulosResponse listar(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String categoria) {
        return consultarCatalogoService.listar(page, size, q, categoria);
    }

    @GetMapping("/{id}")
    public ArticuloResponse obtener(@PathVariable String id) {
        return consultarCatalogoService.obtenerPorCodigoOId(id);
    }

    @PostMapping
    public ResponseEntity<ArticuloResponse> crear(@Valid @RequestBody ArticuloRequest body,
                                                  HttpServletRequest request) {
        exigirAdmin(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(mantenerArticuloService.crear(body));
    }

    @PutMapping("/{id}")
    public ArticuloResponse actualizar(@PathVariable String id,
                                       @Valid @RequestBody ArticuloRequest body,
                                       HttpServletRequest request) {
        exigirAdmin(request);
        return mantenerArticuloService.actualizar(id, body);
    }

    /** El JwtAuthFilter ya validó el token y dejó el usuario en la petición; acá solo se controla el rol. */
    private void exigirAdmin(HttpServletRequest request) {
        UsuarioAutenticado usuario = (UsuarioAutenticado) request.getAttribute(JwtAuthFilter.ATRIBUTO_USUARIO);
        if (usuario == null || !usuario.esAdmin()) {
            throw new AccesoDenegadoException("Esta operación requiere el rol 'admin'.");
        }
    }
}
