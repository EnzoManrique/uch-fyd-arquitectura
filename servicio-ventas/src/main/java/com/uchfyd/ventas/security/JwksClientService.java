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
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Cliente JWKS con caché local en memoria y Circuit Breaker de Resilience4j (ADR 4).
 *
 * Comportamiento ante fallas y cold starts de servicio-identidad:
 * - Si la clave pública ya está en caché y vigente, se devuelve en memoria sin llamar por red.
 * - Recarga bajo demanda: si la caché está vacía (0 claves), falta el kid solicitado o venció
 *   el TTL, vuelve a consultar /.well-known/jwks.json antes de rechazar el token.
 * - El timestamp de actualización (TTL) solo avanza cuando se obtiene al menos una clave válida.
 * - Si servicio-identidad cae o el circuito está OPEN y hay clave en caché, el fallback devuelve
 *   la última clave pública almacenada: las compras con JWT vigente continúan funcionando.
 * - Si no existe ninguna clave en caché tras intentar refrescar, devuelve Optional.empty() y
 *   el validador rechaza con 401.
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
    private final Object bloqueoRefresco = new Object();
    private volatile Instant ultimaActualizacion = Instant.EPOCH;

    public JwksClientService(
            @Value("${ventas.jwks.uri}") String jwksUri,
            @Value("${ventas.jwks.cache-ttl-segundos:300}") long cacheTtlSegundos,
            @Value("${ventas.jwks.connect-timeout-ms:60000}") long connectTimeoutMs,
            @Value("${ventas.jwks.read-timeout-ms:60000}") long readTimeoutMs
    ) {
        this.jwksUri = jwksUri;
        this.cacheTtlSegundos = cacheTtlSegundos;
        this.readTimeout = Duration.ofMillis(readTimeoutMs);
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .followRedirects(HttpClient.Redirect.NORMAL)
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
     * Precarga al iniciar el servicio para tener la clave pública lista en caché
     * incluso antes de la primera compra.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void precargarClavesAlIniciar() {
        try {
            synchronized (bloqueoRefresco) {
                if (cacheClaves.isEmpty()) {
                    refrescarDesdeIdentidadConCircuitBreaker(false);
                }
            }
        } catch (Exception ex) {
            log.warn("No se pudo precargar JWKS al iniciar (se reintentará bajo demanda): {}", ex.getMessage());
        }
    }

    /**
     * Obtiene la clave pública RSA para el kid indicado.
     * Nunca realiza llamadas HTTP innecesarias durante una compra si la clave está en caché.
     */
    public Optional<RSAPublicKey> obtenerClavePublica(String kid) {
        // 1. Fast-path: caché con claves, dentro del TTL y contiene el kid -> cero tráfico hacia servicio-identidad
        if (estaCacheVigente()) {
            Optional<RSAPublicKey> enCache = buscarEnCache(kid);
            if (enCache.isPresent()) {
                return enCache;
            }
        }

        // 2. Recarga bajo demanda (lazy/on-demand refresh):
        //    Se dispara si la caché está vacía (0 claves), no contiene el kid o venció el TTL.
        //    Sincronizamos el refresco para evitar múltiples descargas simultáneas durante un cold start.
        synchronized (bloqueoRefresco) {
            boolean cacheVacia = cacheClaves.isEmpty();
            Optional<RSAPublicKey> enCache = buscarEnCache(kid);
            boolean faltaKid = enCache.isEmpty();

            if (!cacheVacia && !faltaKid && estaCacheVigente()) {
                return enCache;
            }

            if (cacheVacia || faltaKid) {
                log.info("Recarga JWKS bajo demanda: caché vacía={} ({} claves), kid '{}' presente={}.",
                        cacheVacia, cacheClaves.size(), kid, !faltaKid);
            }

            refrescarDesdeIdentidadConCircuitBreaker(cacheVacia);
        }

        // 3. Devolver lo que haya en caché (actualizado o fallback si Identidad cayó)
        return buscarEnCache(kid);
    }

    public String obtenerEstadoCircuito() {
        return circuitBreaker.getState().name();
    }

    private boolean estaCacheVigente() {
        return !cacheClaves.isEmpty()
                && !ultimaActualizacion.equals(Instant.EPOCH)
                && Instant.now().isBefore(ultimaActualizacion.plusSeconds(cacheTtlSegundos));
    }

    private void refrescarDesdeIdentidadConCircuitBreaker(boolean cacheVacia) {
        try {
            circuitBreaker.executeRunnable(this::descargarYActualizarClaves);
        } catch (CallNotPermittedException ex) {
            // Si el circuito está OPEN pero la caché tiene 0 claves (ej. fallos durante cold start inicial),
            // intentamos una recarga directa bajo demanda antes de rechazar el token con 401.
            if (cacheVacia) {
                log.warn("Circuit Breaker JWKS ABIERTO ({}) con 0 claves en caché. Reintentando descarga directa en {}...",
                        circuitBreaker.getState(), jwksUri);
                try {
                    descargarYActualizarClaves();
                    circuitBreaker.reset();
                } catch (Exception recargaEx) {
                    log.warn("Falló la recarga directa de JWKS en {} ({}). Caché sigue vacía (0 claves).",
                            jwksUri, recargaEx.getMessage());
                }
            } else {
                log.warn("Circuit Breaker JWKS ABIERTO ({}). Usando caché local de claves públicas ({} claves).",
                        circuitBreaker.getState(), cacheClaves.size());
            }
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
            Map<String, RSAPublicKey> nuevasClaves = new HashMap<>();
            for (JWK jwk : jwkSet.getKeys()) {
                if (jwk instanceof RSAKey rsaKey) {
                    String kid = rsaKey.getKeyID();
                    if (kid != null && !kid.isBlank()) {
                        RSAPublicKey clavePublica = rsaKey.toRSAPublicKey();
                        if (clavePublica != null) {
                            nuevasClaves.put(kid, clavePublica);
                        }
                    }
                }
            }

            if (nuevasClaves.isEmpty()) {
                throw new IllegalStateException("El JWKS recibido no contiene claves públicas RSA válidas");
            }

            // Actualizar caché y TTL únicamente cuando la descarga trajo al menos una clave pública válida
            cacheClaves.putAll(nuevasClaves);
            ultimaActualizacion = Instant.now();
            log.info("JWKS actualizado correctamente desde {} ({} claves RSA en caché)", jwksUri, cacheClaves.size());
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
