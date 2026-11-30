package com.uchfyd.gateway.filter;

import com.uchfyd.gateway.http.Problemas;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Trazabilidad distribuida: genera (o respeta) X-Request-ID, lo propaga hacia los servicios
 * internos, lo devuelve en la respuesta y registra un log JSON por petición.
 * Es el primer filtro de la cadena para que todos los errores posteriores ya incluyan el requestId.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdWebFilter implements WebFilter {

    private static final Logger log = LoggerFactory.getLogger(RequestIdWebFilter.class);
    public static final String HEADER = "X-Request-ID";
    // Solo se acepta un ID "seguro" (evita inyección en logs); si no cumple, se genera uno nuevo
    private static final Pattern ID_VALIDO = Pattern.compile("[A-Za-z0-9._-]{1,100}");

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String entrante = exchange.getRequest().getHeaders().getFirst(HEADER);
        String requestId = (entrante != null && ID_VALIDO.matcher(entrante.trim()).matches())
                ? entrante.trim()
                : UUID.randomUUID().toString();

        // 1) Guardar para los demás filtros; 2) propagar hacia el servicio destino
        exchange.getAttributes().put(Problemas.ATRIBUTO_REQUEST_ID, requestId);
        ServerHttpRequest requestConId = exchange.getRequest().mutate().header(HEADER, requestId).build();

        // 3) Devolver en la respuesta (set pisa el valor que el servicio destino haya copiado)
        exchange.getResponse().beforeCommit(() -> {
            exchange.getResponse().getHeaders().set(HEADER, requestId);
            return Mono.empty();
        });

        long inicioMs = System.currentTimeMillis();
        return chain.filter(exchange.mutate().request(requestConId).build())
                .doFinally(senal -> {
                    var status = exchange.getResponse().getStatusCode();
                    log.atInfo()
                            .addKeyValue("requestId", requestId)
                            .addKeyValue("metodo", exchange.getRequest().getMethod().name())
                            .addKeyValue("ruta", exchange.getRequest().getURI().getPath())
                            .addKeyValue("status", status == null ? 0 : status.value())
                            .addKeyValue("duracionMs", System.currentTimeMillis() - inicioMs)
                            .log("HTTP {} {} -> {}", exchange.getRequest().getMethod(),
                                    exchange.getRequest().getURI().getPath(), status == null ? 0 : status.value());
                });
    }
}
