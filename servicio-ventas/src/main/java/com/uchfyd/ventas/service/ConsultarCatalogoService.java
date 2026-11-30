package com.uchfyd.ventas.service;

import com.uchfyd.ventas.controller.dto.ArticuloResponse;
import com.uchfyd.ventas.controller.dto.PaginaArticulosResponse;
import com.uchfyd.ventas.domain.Articulo;
import com.uchfyd.ventas.domain.exception.RecursoNoEncontradoException;
import com.uchfyd.ventas.repository.ArticuloRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * Proceso de negocio de grano grueso: ConsultarCatálogo.
 *
 * Aplica Cache-Aside en memoria (TTL corto de 15s) para las consultas paginadas del catálogo.
 */
@Service
public class ConsultarCatalogoService {

    private static final Logger log = LoggerFactory.getLogger(ConsultarCatalogoService.class);

    private final ArticuloRepository articuloRepository;
    private final CatalogoCache catalogoCache;
    private final int maxPaginaTamano;

    public ConsultarCatalogoService(
            ArticuloRepository articuloRepository,
            CatalogoCache catalogoCache,
            @Value("${ventas.catalogo.max-pagina-tamano:50}") int maxPaginaTamano
    ) {
        this.articuloRepository = articuloRepository;
        this.catalogoCache = catalogoCache;
        this.maxPaginaTamano = maxPaginaTamano;
    }

    @Transactional(readOnly = true)
    public PaginaArticulosResponse listar(int pagina, int tamano, String texto, String categoria) {
        int paginaSegura = Math.max(0, pagina);
        int tamanoSeguro = Math.min(Math.max(1, tamano), maxPaginaTamano);
        String textoNorm = texto != null ? texto.trim() : "";
        String categoriaNorm = categoria != null ? categoria.trim() : "";

        String claveCache = paginaSegura + "|" + tamanoSeguro + "|"
                + textoNorm.toLowerCase() + "|" + categoriaNorm.toLowerCase();

        // 1. Cache-Aside: intentar leer primero desde memoria
        Optional<PaginaArticulosResponse> enCache = catalogoCache.obtener(claveCache);
        if (enCache.isPresent()) {
            log.info("Catálogo servido desde caché local (HIT) clave={}", claveCache);
            return enCache.get();
        }

        // 2. Cache MISS: consultar PostgreSQL y poblar caché
        Page<Articulo> resultado = articuloRepository.buscarCatalogo(
                textoNorm,
                categoriaNorm,
                PageRequest.of(paginaSegura, tamanoSeguro)
        );

        List<ArticuloResponse> contenido = resultado.getContent().stream()
                .map(ArticuloResponse::desdeEntidad)
                .toList();

        PaginaArticulosResponse respuesta = new PaginaArticulosResponse(
                contenido,
                resultado.getNumber(),
                resultado.getSize(),
                resultado.getTotalElements(),
                resultado.getTotalPages()
        );

        catalogoCache.guardar(claveCache, respuesta);
        log.info("Catálogo consultado en PostgreSQL y cacheado (MISS) clave={} elementos={}",
                claveCache, contenido.size());

        return respuesta;
    }

    @Transactional(readOnly = true)
    public ArticuloResponse obtenerPorCodigoOId(String identificador) {
        Articulo articulo = buscarEntidadPorCodigoOId(identificador);
        return ArticuloResponse.desdeEntidad(articulo);
    }

    public Articulo buscarEntidadPorCodigoOId(String identificador) {
        if (identificador == null || identificador.isBlank()) {
            throw new RecursoNoEncontradoException("Artículo no encontrado.");
        }
        String limpio = identificador.trim();

        Optional<Articulo> porCodigo = articuloRepository.findByCodigoIgnoreCase(limpio);
        if (porCodigo.isPresent()) {
            return porCodigo.get();
        }

        if (limpio.matches("\\d+")) {
            Long id = Long.parseLong(limpio);
            Optional<Articulo> porId = articuloRepository.findById(id);
            if (porId.isPresent()) {
                return porId.get();
            }
        }

        throw new RecursoNoEncontradoException("No existe el artículo con identificador '" + limpio + "'.");
    }
}
