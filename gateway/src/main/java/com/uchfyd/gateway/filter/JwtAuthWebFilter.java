package com.uchfyd.gateway.filter;

import com.uchfyd.gateway.http.Problemas;
import com.uchfyd.gateway.http.RutasPublicas;
import com.uchfyd.gateway.security.JwtValidador;
import com.uchfyd.gateway.security.JwtValidador.AutenticacionException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.Map;

/**
 * Seguridad en el borde: toda ruta que no sea pública exige un Bearer JWT válido.
 * Falta de token, firma inválida o vencimiento -> 401 application/problem+json.
 * Si pasa, la petición continúa intacta (Ventas vuelve a verificar el token y el rol).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 3)
public class JwtAuthWebFilter implements WebFilter {

    private static final String PREFIJO = "Bearer ";
    private final JwtValidador validador;

    public JwtAuthWebFilter(JwtValidador validador) {
        this.validador = validador;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        HttpMethod metodo = exchange.getRequest().getMethod();
        String path = exchange.getRequest().getURI().getPath();

        // Preflight CORS ya lo resolvió CorsWebFilter; rutas públicas pasan sin token
        if (HttpMethod.OPTIONS.equals(metodo) || RutasPublicas.esPublica(metodo, path)) {
            return chain.filter(exchange);
        }

        String authorization = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (authorization == null || !authorization.regionMatches(true, 0, PREFIJO, 0, PREFIJO.length())) {
            return rechazar(exchange, "token-ausente", "No autenticado",
                    "Falta la cabecera Authorization con un Bearer JWT.");
        }
        String token = authorization.substring(PREFIJO.length()).trim();

        // La validación puede hacer una llamada HTTP bloqueante (JWKS): se aísla del event loop
        return Mono.fromRunnable(() -> validador.validar(token))
                .subscribeOn(Schedulers.boundedElastic())
                .then(Mono.defer(() -> chain.filter(exchange)))
                .onErrorResume(AutenticacionException.class,
                        ex -> rechazar(exchange, ex.getSlug(), ex.getTitulo(), ex.getMessage()));
    }

    private Mono<Void> rechazar(ServerWebExchange exchange, String slug, String titulo, String detalle) {
        return Problemas.escribir(exchange, HttpStatus.UNAUTHORIZED, slug, titulo, detalle,
                Map.of(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));
    }
}
