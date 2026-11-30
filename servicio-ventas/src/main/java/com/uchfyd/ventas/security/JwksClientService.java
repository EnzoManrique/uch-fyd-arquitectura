package com.uchfyd.ventas.security;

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
 * Cliente JWKS con caché local en memoria y Circuit Breaker de Resilience4j (ADR 4).
 *
 * Comportamiento ante fallas de servicio-identidad:
 * - Si la clave pública ya está en caché y vigente, se devuelve en memoria sin llamar por red.
 * - Si hace falta refrescar (arranque, kid nuevo o TTL vencido), la llamada HTTP a
 *   /.well-known/jwks.json pasa por el Circuit Breaker.
 * - Si servicio-identidad cae o el circuito está OPEN, el fallback devuelve la última clave
 *   pública almacenada en caché local: las compras con JWT vigente continúan funcionando.
 * - Si no existe ninguna clave en caché, devuelve Optional.empty() y el validador rechaza con 401.
 */
@Service
public class JwksClientService {

    private static final Logger log = LoggerFactory.getLogger(JwksClientService.class);

    private final String jwksUri;
    private final long cacheTtlSegundos;
    private final Duration readTimeout;
    private final HttpClient httpClient;
    private final CircuitBreaker circuitBreaker;

    // Caché local de claves públicas RSA indexadas por "kid"
    private final Map<String, RSAPublicKey> cacheClaves = new ConcurrentHashMap<>();
    private volatile Instant ultimaActualizacion = Instant.EPOCH;

    public JwksClientService(
            @Value("${ventas.jwks.uri}") String jwksUri,
            @Value("${ventas.jwks.cache-ttl-segundos:300}") long cacheTtlSegundos,
            @Value("${ventas.jwks.connect-timeout-ms:2000}") long connectTimeoutMs,
            @Value("${ventas.jwks.read-timeout-ms:2000}") long readTimeoutMs
    ) {
        this.jwksUri = jwksUri;
        this.cacheTtlSegundos = cacheTtlSegundos;
        this.readTimeout = Duration.ofMillis(readTimeoutMs);
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .build();

        // Configuración explícita de Resilience4j Circuit Breaker (ADR 4)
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

    /**
     * Precarga no bloqueante al iniciar el servicio para tener la clave pública lista en caché
     * incluso antes de la primera compra.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void precargarClavesAlIniciar() {
        try {
            refrescarDesdeIdentidadConCircuitBreaker();
        } catch (Exception ex) {
            log.warn("No se pudo precargar JWKS al iniciar (se reintentará bajo demanda): {}", ex.getMessage());
        }
    }

    /**
     * Obtiene la clave pública RSA para el kid indicado.
     * Nunca realiza llamadas HTTP innecesarias durante una compra si la clave está en caché.
     */
    public Optional<RSAPublicKey> obtenerClavePublica(String kid) {
        boolean cacheVigente = Instant.now().isBefore(ultimaActualizacion.plusSeconds(cacheTtlSegundos));

        // 1. Fast-path: clave en caché y dentro del TTL -> cero tráfico hacia servicio-identidad
        if (cacheVigente) {
            Optional<RSAPublicKey> enCache = buscarEnCache(kid);
            if (enCache.isPresent()) {
                return enCache;
            }
        }

        // 2. Intentar refrescar JWKS protegido por Resilience4j Circuit Breaker
        refrescarDesdeIdentidadConCircuitBreaker();

        // 3. Devolver lo que haya en caché (actualizado o fallback si Identidad cayó)
        return buscarEnCache(kid);
    }

    public String obtenerEstadoCircuito() {
        return circuitBreaker.getState().name();
    }

    private void refrescarDesdeIdentidadConCircuitBreaker() {
        try {
            circuitBreaker.executeRunnable(this::descargarYActualizarClaves);
        } catch (CallNotPermittedException ex) {
            log.warn("Circuit Breaker JWKS ABIERTO ({}). Usando caché local de claves públicas ({} claves).",
                    circuitBreaker.getState(), cacheClaves.size());
        } catch (Exception ex) {
            log.warn("Error al consultar JWKS en {} ({}). Usando caché local ({} claves).",
                    jwksUri, ex.getMessage(), cacheClaves.size());
        }
    }

    private void descargarYActualizarClaves() {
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
                if (jwk instanceof RSAKey rsaKey) {
                    String kid = rsaKey.getKeyID();
                    if (kid != null && !kid.isBlank()) {
                        cacheClaves.put(kid, rsaKey.toRSAPublicKey());
                        cargadas++;
                    }
                }
            }

            if (cargadas == 0) {
                throw new IllegalStateException("El JWKS recibido no contiene claves públicas RSA válidas");
            }

            ultimaActualizacion = Instant.now();
            log.info("JWKS actualizado correctamente desde {} ({} claves RSA en caché)", jwksUri, cargadas);
        } catch (RuntimeException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("Fallo de red o parseo al obtener JWKS: " + ex.getMessage(), ex);
        }
    }

    private Optional<RSAPublicKey> buscarEnCache(String kid) {
        if (kid != null && !kid.isBlank()) {
            RSAPublicKey clave = cacheClaves.get(kid);
            if (clave != null) {
                return Optional.of(clave);
            }
        }
        // Si el token no trajo kid pero hay una única clave en caché, usarla como respaldo
        if ((kid == null || kid.isBlank()) && cacheClaves.size() == 1) {
            return Optional.of(cacheClaves.values().iterator().next());
        }
        return Optional.empty();
    }
}
