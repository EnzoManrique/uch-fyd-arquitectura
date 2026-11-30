package com.uchfyd.ventas.service;

import com.uchfyd.ventas.controller.dto.ArticuloRequest;
import com.uchfyd.ventas.controller.dto.ArticuloResponse;
import com.uchfyd.ventas.domain.Articulo;
import com.uchfyd.ventas.domain.exception.ConflictoNegocioException;
import com.uchfyd.ventas.repository.ArticuloRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Proceso de negocio de grano grueso: MantenerArtículo (solo rol admin).
 *
 * Crea o actualiza artículos en PostgreSQL controlando duplicados y versión optimista,
 * e invalida la caché de catálogo inmediatamente tras cada modificación.
 */
@Service
public class MantenerArticuloService {

    private static final Logger log = LoggerFactory.getLogger(MantenerArticuloService.class);

    private final ArticuloRepository articuloRepository;
    private final ConsultarCatalogoService consultarCatalogoService;
    private final CatalogoCache catalogoCache;

    public MantenerArticuloService(
            ArticuloRepository articuloRepository,
            ConsultarCatalogoService consultarCatalogoService,
            CatalogoCache catalogoCache
    ) {
        this.articuloRepository = articuloRepository;
        this.consultarCatalogoService = consultarCatalogoService;
        this.catalogoCache = catalogoCache;
    }

    @Transactional
    public ArticuloResponse crear(ArticuloRequest request) {
        String codigoNormalizado = request.codigo().trim().toUpperCase();
        if (articuloRepository.existsByCodigoIgnoreCase(codigoNormalizado)) {
            throw new ConflictoNegocioException(
                    "codigo-duplicado",
                    "Código de artículo duplicado",
                    "Ya existe un artículo registrado con el código '" + codigoNormalizado + "'."
            );
        }

        boolean activo = request.activo() == null || request.activo();
        Articulo nuevo = new Articulo(
                codigoNormalizado,
                request.nombre(),
                request.descripcion(),
                request.categoria(),
                request.precioUnitario(),
                request.stock(),
                activo,
                request.imagenUrl()
        );

        Articulo guardado = articuloRepository.saveAndFlush(nuevo);
        // Invalidación inmediata de la caché Cache-Aside (ADR 5) para reflejar el alta al instante
        catalogoCache.invalidarTodo();

        log.info("Artículo creado por admin codigo={} stock={}", guardado.getCodigo(), guardado.getStock());
        return ArticuloResponse.desdeEntidad(guardado);
    }

    @Transactional
    public ArticuloResponse actualizar(String identificador, ArticuloRequest request) {
        Articulo articulo = consultarCatalogoService.buscarEntidadPorCodigoOId(identificador);

        // Control explícito de versión optimista si el cliente envió el campo "version"
        if (request.version() != null && !request.version().equals(articulo.getVersion())) {
            throw new ConflictoNegocioException(
                    "conflicto-version",
                    "Conflicto de versión",
                    "El artículo '" + articulo.getCodigo() + "' fue modificado por otra operación "
                            + "(versión enviada: " + request.version()
                            + ", versión actual: " + articulo.getVersion() + ")."
            );
        }

        boolean activo = request.activo() != null ? request.activo() : articulo.isActivo();
        // Compatibilidad con clientes v1 que omiten imagenUrl (null): conserva la imagen vigente.
        // Si el admin envía cadena vacía "", se limpia para caer al SVG por rubro en el frontend.
        String imagenUrlFinal = request.imagenUrl() != null ? request.imagenUrl() : articulo.getImagenUrl();
        articulo.actualizarDatos(
                request.nombre(),
                request.descripcion(),
                request.categoria(),
                request.precioUnitario(),
                request.stock(),
                activo,
                imagenUrlFinal
        );

        Articulo actualizado = articuloRepository.saveAndFlush(articulo);
        // Invalidación inmediata de la caché Cache-Aside (ADR 5) para reflejar cambios de precio, stock o imagen
        catalogoCache.invalidarTodo();

        log.info("Artículo actualizado por admin codigo={} stock={} version={}",
                actualizado.getCodigo(), actualizado.getStock(), actualizado.getVersion());
        return ArticuloResponse.desdeEntidad(actualizado);
    }
}
