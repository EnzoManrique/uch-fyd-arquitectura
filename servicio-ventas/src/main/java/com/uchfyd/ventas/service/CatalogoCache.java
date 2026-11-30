package com.uchfyd.ventas.service;

import com.uchfyd.ventas.controller.dto.PaginaArticulosResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Caché local en memoria para lecturas de catálogo (Patrón Cache-Aside - ADR 5).
 *
 * - Sin Redis ni infraestructura extra (regla de simplicidad de AGENTS.md).
 * - TTL corto (15s por defecto) e invalidación inmediata al crear/modificar artículos o confirmar pedidos.
 * - IMPORTANTE: La confirmación de pedidos JAMÁS consulta esta caché; siempre lee stock real de PostgreSQL.
 */
@Component
public class CatalogoCache {

    private static final Logger log = LoggerFactory.getLogger(CatalogoCache.class);

    private record Entrada(PaginaArticulosResponse valor, Instant expiraEn) {
        boolean estaVigente() {
            return Instant.now().isBefore(expiraEn);
        }
    }

    private final long ttlSegundos;
    private final Map<String, Entrada> almacenamiento = new ConcurrentHashMap<>();

    public CatalogoCache(@Value("${ventas.catalogo.cache-ttl-segundos:15}") long ttlSegundos) {
        this.ttlSegundos = ttlSegundos;
    }

    public Optional<PaginaArticulosResponse> obtener(String clave) {
        Entrada entrada = almacenamiento.get(clave);
        if (entrada == null) {
            return Optional.empty();
        }
        if (!entrada.estaVigente()) {
            almacenamiento.remove(clave);
            return Optional.empty();
        }
        return Optional.of(entrada.valor());
    }

    public void guardar(String clave, PaginaArticulosResponse valor) {
        almacenamiento.put(clave, new Entrada(valor, Instant.now().plusSeconds(ttlSegundos)));
    }

    public void invalidarTodo() {
        if (!almacenamiento.isEmpty()) {
            almacenamiento.clear();
            log.info("Caché de catálogo invalidada");
        }
    }
}
