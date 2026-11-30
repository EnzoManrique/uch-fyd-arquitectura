package com.uchfyd.gateway.http;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Construye respuestas de error en formato Problem Details (RFC 9457, application/problem+json)
 * con type, title, status, detail, instance y requestId.
 */
public final class Problemas {

    /** Atributo del exchange donde el filtro de X-Request-ID deja el identificador de la petición. */
    public static final String ATRIBUTO_REQUEST_ID = "requestId";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private Problemas() {
    }

    public static Mono<Void> escribir(ServerWebExchange exchange, HttpStatusCode status, String slug,
                                      String title, String detail, Map<String, String> cabecerasExtra) {
        ServerHttpResponse response = exchange.getResponse();
        if (response.isCommitted()) {
            return Mono.empty();
        }

        Map<String, Object> problema = new LinkedHashMap<>();
        problema.put("type", "https://uchfyd.com/problemas/" + slug);
        problema.put("title", title);
        problema.put("status", status.value());
        problema.put("detail", detail);
        problema.put("instance", exchange.getRequest().getURI().getPath());
        problema.put("requestId", exchange.getAttributeOrDefault(ATRIBUTO_REQUEST_ID, ""));

        byte[] cuerpo;
        try {
            cuerpo = MAPPER.writeValueAsBytes(problema);
        } catch (Exception ex) {
            cuerpo = "{}".getBytes(StandardCharsets.UTF_8);
        }

        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        response.getHeaders().setContentLength(cuerpo.length);
        if (cabecerasExtra != null) {
            cabecerasExtra.forEach((k, v) -> response.getHeaders().set(k, v));
        }
        DataBuffer buffer = response.bufferFactory().wrap(cuerpo);
        return response.writeWith(Mono.just(buffer));
    }

    public static Mono<Void> escribir(ServerWebExchange exchange, HttpStatus status, String slug,
                                      String title, String detail) {
        return escribir(exchange, status, slug, title, detail, null);
    }
}
