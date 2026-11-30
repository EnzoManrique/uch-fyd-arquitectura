package com.uchfyd.gateway.filter;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.http.server.reactive.ServerHttpResponseDecorator;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Mono;

import com.uchfyd.gateway.http.RutasPublicas;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Caché HTTP liviana en memoria SOLO para GET /v1/articulos y GET /v1/articulos/{codigo}.
 *
 * - Respeta Cache-Control de la respuesta: no guarda no-store / no-cache / private / max-age=0,
 *   y usa max-age como TTL cuando existe (si no, TTL corto por defecto).
 * - Respeta Cache-Control de la petición: no-cache / no-store saltan la caché.
 * - Nunca cachea /v1/pedidos (ni nada fuera del catálogo público).
 * - Cualquier escritura (POST/PUT/PATCH/DELETE) en /v1/articulos/** invalida la caché.
 * - Responde X-Cache: HIT | MISS para poder verlo en las pruebas.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 4)
public class CacheHttpWebFilter implements WebFilter {

    private record Entrada(byte[] cuerpo, MediaType contentType, String cacheControl, long expiraMs) {
    }

    private static final Pattern MAX_AGE = Pattern.compile("max-age=(\\d+)");

    private final Map<String, Entrada> cache = new ConcurrentHashMap<>();
    private final long ttlDefectoMs;
    private final long ttlMaximoMs;
    private final int maxEntradas;

    public CacheHttpWebFilter(
            @Value("${gateway.cache.ttl-segundos:15}") long ttlSegundos,
            @Value("${gateway.cache.ttl-maximo-segundos:300}") long ttlMaximoSegundos,
            @Value("${gateway.cache.max-entradas:200}") int maxEntradas) {
        this.ttlDefectoMs = ttlSegundos * 1000;
        this.ttlMaximoMs = ttlMaximoSegundos * 1000;
        this.maxEntradas = maxEntradas;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        HttpMethod metodo = exchange.getRequest().getMethod();
        String path = exchange.getRequest().getURI().getPath();

        // Escrituras sobre artículos: se invalida la caché para no servir catálogo viejo
        if (path.startsWith("/v1/articulos") && !HttpMethod.GET.equals(metodo)
                && !HttpMethod.OPTIONS.equals(metodo) && !HttpMethod.HEAD.equals(metodo)) {
            return chain.filter(exchange).doFinally(s -> cache.clear());
        }

        // Cualquier otra ruta (incluido /v1/pedidos) pasa sin tocar la caché
        if (!RutasPublicas.esCatalogoPublico(metodo, path)) {
            return chain.filter(exchange);
        }

        String cacheControlPeticion = exchange.getRequest().getHeaders().getCacheControl();
        if (cacheControlPeticion != null
                && (cacheControlPeticion.contains("no-cache") || cacheControlPeticion.contains("no-store"))) {
            return chain.filter(exchange);
        }

        String clave = exchange.getRequest().getURI().getRawPath() + "?"
                + (exchange.getRequest().getURI().getRawQuery() == null ? "" : exchange.getRequest().getURI().getRawQuery());

        Entrada guardada = cache.get(clave);
        if (guardada != null && guardada.expiraMs() > System.currentTimeMillis()) {
            return responderDesdeCache(exchange, guardada);
        }
        cache.remove(clave);

        // MISS: se deja pasar la petición y se "espía" el cuerpo de la respuesta para guardarlo
        ServerHttpResponse original = exchange.getResponse();
        ServerHttpResponse espia = new ServerHttpResponseDecorator(original) {
            @Override
            public Mono<Void> writeWith(Publisher<? extends DataBuffer> body) {
                getHeaders().set("X-Cache", "MISS");
                long ttlMs = calcularTtlMs(getStatusCode() != null ? getStatusCode().value() : 0, getHeaders());
                if (ttlMs <= 0) {
                    return super.writeWith(body);
                }
                // Se junta el cuerpo (el catálogo es chico), se guarda y se escribe una copia
                return DataBufferUtils.join(body)
                        .map(buffer -> {
                            byte[] bytes = new byte[buffer.readableByteCount()];
                            buffer.read(bytes);
                            DataBufferUtils.release(buffer);
                            return bytes;
                        })
                        .defaultIfEmpty(new byte[0])
                        .flatMap(bytes -> {
                            if (bytes.length > 0) {
                                if (cache.size() >= maxEntradas) {
                                    cache.clear();
                                }
                                cache.put(clave, new Entrada(bytes, getHeaders().getContentType(),
                                        getHeaders().getCacheControl(), System.currentTimeMillis() + ttlMs));
                            }
                            return super.writeWith(Mono.just(bufferFactory().wrap(bytes)));
                        });
            }
        };
        return chain.filter(exchange.mutate().response(espia).build());
    }

    private Mono<Void> responderDesdeCache(ServerWebExchange exchange, Entrada e) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(HttpStatus.OK);
        if (e.contentType() != null) {
            response.getHeaders().setContentType(e.contentType());
        }
        if (e.cacheControl() != null) {
            response.getHeaders().setCacheControl(e.cacheControl());
        }
        response.getHeaders().set("X-Cache", "HIT");
        response.getHeaders().setContentLength(e.cuerpo().length);
        return response.writeWith(Mono.just(response.bufferFactory().wrap(e.cuerpo())));
    }

    /** TTL en ms según el Cache-Control de la respuesta; 0 significa "no cachear". */
    private long calcularTtlMs(int status, HttpHeaders headers) {
        if (status != 200 || headers.getFirst(HttpHeaders.CONTENT_ENCODING) != null) {
            return 0;
        }
        String cc = headers.getCacheControl();
        if (cc == null) {
            return ttlDefectoMs;
        }
        String valor = cc.toLowerCase();
        if (valor.contains("no-store") || valor.contains("no-cache") || valor.contains("private")) {
            return 0;
        }
        Matcher m = MAX_AGE.matcher(valor);
        if (m.find()) {
            return Math.min(Long.parseLong(m.group(1)) * 1000, ttlMaximoMs);
        }
        return ttlDefectoMs;
    }
}
