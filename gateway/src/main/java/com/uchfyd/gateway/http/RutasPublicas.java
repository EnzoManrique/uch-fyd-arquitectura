package com.uchfyd.gateway.http;

import org.springframework.http.HttpMethod;

/**
 * Reglas de rutas del contrato que el Gateway necesita conocer.
 * Un único lugar para que el filtro JWT y el filtro de caché usen la misma definición.
 */
public final class RutasPublicas {

    private RutasPublicas() {
    }

    /** GET /v1/articulos y GET /v1/articulos/{codigo} (un solo segmento tras /articulos). */
    public static boolean esCatalogoPublico(HttpMethod metodo, String path) {
        if (!HttpMethod.GET.equals(metodo)) {
            return false;
        }
        String p = quitarBarraFinal(path);
        if (p.equals("/v1/articulos")) {
            return true;
        }
        if (p.startsWith("/v1/articulos/")) {
            String resto = p.substring("/v1/articulos/".length());
            return !resto.isEmpty() && !resto.contains("/");
        }
        return false;
    }

    /** Rutas que pasan sin token: registro, login, refresh, catálogo (lectura) y health del propio Gateway. */
    public static boolean esPublica(HttpMethod metodo, String path) {
        String p = quitarBarraFinal(path);
        if (HttpMethod.POST.equals(metodo)
                && (p.equals("/v1/auth/registro") || p.equals("/v1/auth/login") || p.equals("/v1/auth/refresh"))) {
            return true;
        }
        if (p.equals("/actuator/health") && HttpMethod.GET.equals(metodo)) {
            return true;
        }
        return esCatalogoPublico(metodo, path);
    }

    private static String quitarBarraFinal(String path) {
        return (path.length() > 1 && path.endsWith("/")) ? path.substring(0, path.length() - 1) : path;
    }
}
