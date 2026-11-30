package com.uchfyd.gateway.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.stereotype.Component;

import java.security.interfaces.RSAPublicKey;
import java.util.Date;

/**
 * Valida en el borde el Access Token: algoritmo RS256, firma contra la clave pública JWKS,
 * vencimiento y presencia de claims sub/rol. No autoriza por rol (eso lo decide cada servicio).
 */
@Component
public class JwtValidador {

    /** Error de autenticación: siempre se traduce a 401 application/problem+json. */
    public static class AutenticacionException extends RuntimeException {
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

    private final JwksClienteService jwks;

    public JwtValidador(JwksClienteService jwks) {
        this.jwks = jwks;
    }

    public void validar(String token) {
        SignedJWT jwt;
        try {
            jwt = SignedJWT.parse(token);
        } catch (Exception ex) {
            throw new AutenticacionException("token-malformado", "Token inválido",
                    "El formato del Access Token JWT es inválido.");
        }

        try {
            // Solo RS256: rechaza "none" o HS256 (ataques de confusión de algoritmo)
            if (!JWSAlgorithm.RS256.equals(jwt.getHeader().getAlgorithm())) {
                throw new AutenticacionException("algoritmo-no-soportado", "Token inválido",
                        "El token debe estar firmado con algoritmo RS256.");
            }

            // Clave pública desde caché local / JWKS (protegido por Circuit Breaker)
            RSAPublicKey clave = jwks.obtenerClavePublica(jwt.getHeader().getKeyID())
                    .orElseThrow(() -> new AutenticacionException("jwks-no-disponible", "No autenticado",
                            "No hay clave pública JWKS disponible en caché para verificar el token."));

            if (!jwt.verify(new RSASSAVerifier(clave))) {
                throw new AutenticacionException("firma-invalida", "Token inválido",
                        "La firma criptográfica del Access Token no es válida.");
            }

            JWTClaimsSet claims = jwt.getJWTClaimsSet();
            Date exp = claims.getExpirationTime();
            if (exp == null || exp.before(new Date())) {
                throw new AutenticacionException("token-expirado", "Token expirado",
                        "El Access Token ha expirado. Renueve la sesión con su Refresh Token.");
            }
            String rol = claims.getStringClaim("rol");
            if (claims.getSubject() == null || rol == null || rol.isBlank()) {
                throw new AutenticacionException("claims-incompletos", "Token inválido",
                        "El Access Token no contiene los claims obligatorios (sub, rol).");
            }
        } catch (AutenticacionException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new AutenticacionException("token-invalido", "Token inválido",
                    "No se pudo verificar el Access Token.");
        }
    }
}
