package com.uchfyd.ventas.security;

/**
 * Representa al usuario autenticado extraído localmente de los claims del JWT RS256.
 * Ventas nunca consulta MongoDB ni llama a Identidad para obtener estos datos.
 */
public record UsuarioAutenticado(
        String sub,
        String name,
        String rol
) {
    public boolean esAdmin() {
        return "admin".equalsIgnoreCase(rol);
    }

    public boolean esCliente() {
        return "cliente".equalsIgnoreCase(rol);
    }
}
