package com.uchfyd.ventas.security;

/**
 * Excepción lanzada cuando el JWT está ausente, expirado, mal formado,
 * con firma inválida o sin clave JWKS disponible en caché.
 */
public class AutenticacionException extends RuntimeException {

    private final String slug;
    private final String titulo;

    public AutenticacionException(String slug, String titulo, String detalle) {
        super(detalle);
        this.slug = slug;
        this.titulo = titulo;
    }

    public String getSlug() {
        return slug;
    }

    public String getTitulo() {
        return titulo;
    }
}
