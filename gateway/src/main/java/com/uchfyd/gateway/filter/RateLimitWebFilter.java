package com.uchfyd.gateway.filter;

import com.uchfyd.gateway.http.Problemas;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Rate Limiting en memoria (ventana fija) por IP de origen y por regla.
 * - Regla "pedidos": POST /v1/pedidos con cupo ajustado.
 * - Regla "general": cualquier otra ruta con cupo holgado.
 * Al excederse responde 429 + Retry-After en application/problem+json.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 2)
public class RateLimitWebFilter implements WebFilter {

    /** Estado inmutable de una ventana: cuándo empezó y cuántas peticiones llevan. */
    private record Ventana(long inicioMs, int conteo) {
    }

    private final Map<String, Ventana> ventanas = new ConcurrentHashMap<>();

    private final int pedidosMax;
    private final long pedidosVentanaMs;
    private final int generalMax;
    private final long generalVentanaMs;

    public RateLimitWebFilter(
            @Value("${gateway.rate-limit.pedidos-max}") int pedidosMax,
            @Value("${gateway.rate-limit.pedidos-ventana-segundos}") long pedidosVentanaSeg,
            @Value("${gateway.rate-limit.general-max}") int generalMax,
            @Value("${gateway.rate-limit.general-ventana-segundos}") long generalVentanaSeg) {
        this.pedidosMax = pedidosMax;
        this.pedidosVentanaMs = pedidosVentanaSeg * 1000;
        this.generalMax = generalMax;
        this.generalVentanaMs = generalVentanaSeg * 1000;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        HttpMethod metodo = exchange.getRequest().getMethod();
        String path = exchange.getRequest().getURI().getPath();

        // Preflight CORS y health del Gateway no consumen cupo
        if (HttpMethod.OPTIONS.equals(metodo) || path.equals("/actuator/health")) {
            return chain.filter(exchange);
        }

        boolean esCrearPedido = HttpMethod.POST.equals(metodo) && path.matches("/v1/pedidos/?");
        String regla = esCrearPedido ? "pedidos" : "general";
        int max = esCrearPedido ? pedidosMax : generalMax;
        long ventanaMs = esCrearPedido ? pedidosVentanaMs : generalVentanaMs;

        var direccion = exchange.getRequest().getRemoteAddress();
        String ip = (direccion != null && direccion.getAddress() != null)
                ? direccion.getAddress().getHostAddress() : "desconocida";
        String clave = regla + "|" + ip;

        long ahora = System.currentTimeMillis();
        limpiarVencidas(ahora);

        // compute() es atómico por clave: cuenta la petición dentro de la ventana vigente
        Ventana v = ventanas.compute(clave, (k, actual) ->
                (actual == null || ahora - actual.inicioMs() >= ventanaMs)
                        ? new Ventana(ahora, 1)
                        : new Ventana(actual.inicioMs(), actual.conteo() + 1));

        if (v.conteo() > max) {
            long restanteMs = v.inicioMs() + ventanaMs - ahora;
            long retryAfterSeg = Math.max(1, (restanteMs + 999) / 1000);
            return Problemas.escribir(exchange, HttpStatus.TOO_MANY_REQUESTS, "demasiadas-peticiones",
                    "Demasiadas peticiones",
                    "Superó el límite de " + max + " peticiones por " + (ventanaMs / 1000)
                            + " segundos para esta operación. Reintente en " + retryAfterSeg + " segundos.",
                    Map.of("Retry-After", String.valueOf(retryAfterSeg)));
        }
        return chain.filter(exchange);
    }

    /** Evita crecimiento indefinido del mapa: descarta ventanas ya vencidas cuando hay muchas. */
    private void limpiarVencidas(long ahora) {
        if (ventanas.size() > 10_000) {
            long maxVentana = Math.max(pedidosVentanaMs, generalVentanaMs);
            ventanas.entrySet().removeIf(e -> ahora - e.getValue().inicioMs() >= maxVentana);
        }
    }
}
