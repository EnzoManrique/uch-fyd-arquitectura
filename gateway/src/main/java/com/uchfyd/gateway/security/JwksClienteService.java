package com.uchfyd.gateway.security;

import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Cliente JWKS con caché local y Circuit Breaker de Resilience4j (ADR 4).
 *
 * - Clave en caché y dentro del TTL: se usa directo, sin tráfico hacia Identidad.
 * - Si hay que refrescar, la llamada a /.well-known/jwks.json pasa por el Circuit Breaker.
 * - Si Identidad cae o el circuito está OPEN, se usa la última clave guardada (las compras siguen).
 * - Si no hay ninguna clave en caché, devuelve vacío y el filtro responde 401.
 *
 * Nota: las llamadas son bloqueantes, por eso el filtro JWT las ejecuta en un scheduler
 * aparte (boundedElastic) para no frenar el event loop reactivo de Netty.
 */
@Service
public class JwksClienteService {

    private static final Logger log = LoggerFactory.getLogger(JwksClienteService.class);

    private final String jwksUri;
    private final long cacheTtlSegundos;
    private final Duration readTimeout;
    private final HttpClient httpClient;
    private final CircuitBreaker circuitBreaker;

    // Caché local de claves públicas RSA indexadas por "kid"
    private final Map<String, RSAPublicKey> cacheClaves = new ConcurrentHashMap<>();
    private volatile Instant ultimaActualizacion = Instant.EPOCH;

    public JwksClienteService(
            @Value("${gateway.jwks.uri}") String jwksUri,
            @Value("${gateway.jwks.cache-ttl-segundos:300}") long cacheTtlSegundos,
            @Value("${gateway.jwks.connect-timeout-ms:2000}") long connectTimeoutMs,
            @Value("${gateway.jwks.read-timeout-ms:2000}") long readTimeoutMs) {
        this.jwksUri = jwksUri;
        this.cacheTtlSegundos = cacheTtlSegundos;
        this.readTimeout = Duration.ofMillis(readTimeoutMs);
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .build();

        // Si 50% de las últimas 5 llamadas fallan (mínimo 3), el circuito se abre 30 s
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
                .slidingWindowSize(5)
                .minimumNumberOfCalls(3)
                .failureRateThreshold(50.0f)
                .waitDurationInOpenState(Duration.ofSeconds(30))
                .permittedNumberOfCallsInHalfOpenState(2)
                .build();
        this.circuitBreaker = CircuitBreaker.of("jwks-identidad", config);
        this.circuitBreaker.getEventPublisher().onStateTransition(event ->
                log.warn("Transición Circuit Breaker JWKS: {}", event.getStateTransition()));
    }

    /** Precarga la clave pública al iniciar para tenerla lista antes de la primera petición. */
    @EventListener(ApplicationReadyEvent.class)
    public void precargarClavesAlIniciar() {
        try {
            refrescarConCircuitBreaker();
        } catch (Exception ex) {
            log.warn("No se pudo precargar JWKS al iniciar (se reintentará bajo demanda): {}", ex.getMessage());
        }
    }

    public Optional<RSAPublicKey> obtenerClavePublica(String kid) {
        boolean cacheVigente = Instant.now().isBefore(ultimaActualizacion.plusSeconds(cacheTtlSegundos));

        // 1. Fast-path: clave en caché y dentro del TTL
        if (cacheVigente) {
            Optional<RSAPublicKey> enCache = buscarEnCache(kid);
            if (enCache.isPresent()) {
                return enCache;
            }
        }
        // 2. Refrescar protegido por Circuit Breaker
        refrescarConCircuitBreaker();
        // 3. Lo que haya en caché (actualizado, o el último valor conocido si Identidad cayó)
        return buscarEnCache(kid);
    }

    private void refrescarConCircuitBreaker() {
        try {
            circuitBreaker.executeRunnable(this::descargarYActualizar);
        } catch (CallNotPermittedException ex) {
            log.warn("Circuit Breaker JWKS ABIERTO. Usando caché local ({} claves).", cacheClaves.size());
        } catch (Exception ex) {
            log.warn("Error al consultar JWKS en {} ({}). Usando caché local ({} claves).",
                    jwksUri, ex.getMessage(), cacheClaves.size());
        }
    }

    private void descargarYActualizar() {
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(jwksUri))
                    .timeout(readTimeout)
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new IllegalStateException("Respuesta HTTP inesperada desde JWKS: " + response.statusCode());
            }

            JWKSet jwkSet = JWKSet.parse(response.body());
            int cargadas = 0;
            for (JWK jwk : jwkSet.getKeys()) {
                if (jwk instanceof RSAKey rsaKey && rsaKey.getKeyID() != null && !rsaKey.getKeyID().isBlank()) {
                    cacheClaves.put(rsaKey.getKeyID(), rsaKey.toRSAPublicKey());
                    cargadas++;
                }
            }
            if (cargadas == 0) {
                throw new IllegalStateException("El JWKS recibido no contiene claves públicas RSA válidas");
            }
            ultimaActualizacion = Instant.now();
            log.info("JWKS actualizado desde {} ({} claves RSA en caché)", jwksUri, cargadas);
        } catch (RuntimeException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("Fallo de red o parseo al obtener JWKS: " + ex.getMessage(), ex);
        }
    }

    private Optional<RSAPublicKey> buscarEnCache(String kid) {
        if (kid != null && !kid.isBlank()) {
            return Optional.ofNullable(cacheClaves.get(kid));
        }
        // Token sin kid y una única clave en caché: usarla
        if (cacheClaves.size() == 1) {
            return Optional.of(cacheClaves.values().iterator().next());
        }
        return Optional.empty();
    }
}
