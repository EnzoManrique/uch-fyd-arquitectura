package com.uchfyd.ventas.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.stereotype.Component;

import java.security.interfaces.RSAPublicKey;
import java.util.Date;

/**
 * Validador local de Access Tokens JWT firmados asimétricamente con RS256.
 *
 * Verifica algoritmo, firma RSA contra la clave pública cacheada (JWKS),
 * expiración y claims obligatorios (sub, name, rol).
 */
@Component
public class JwtValidator {

    private final JwksClientService jwksClientService;

    public JwtValidator(JwksClientService jwksClientService) {
        this.jwksClientService = jwksClientService;
    }

    public UsuarioAutenticado validar(String token) {
        try {
            SignedJWT signedJwt = SignedJWT.parse(token);

            if (!JWSAlgorithm.RS256.equals(signedJwt.getHeader().getAlgorithm())) {
                throw new AutenticacionException(
                        "algoritmo-no-soportado",
                        "Token inválido",
                        "El token debe estar firmado con algoritmo RS256."
                );
            }

            String kid = signedJwt.getHeader().getKeyID();
            RSAPublicKey clavePublica = jwksClientService.obtenerClavePublica(kid)
                    .orElseThrow(() -> new AutenticacionException(
                            "jwks-no-disponible",
                            "No autenticado",
                            "No hay clave pública JWKS disponible en caché para verificar el token."
                    ));

            RSASSAVerifier verifier = new RSASSAVerifier(clavePublica);
            if (!signedJwt.verify(verifier)) {
                throw new AutenticacionException(
                        "firma-invalida",
                        "Token inválido",
                        "La firma criptográfica del Access Token no es válida."
                );
            }

            JWTClaimsSet claims = signedJwt.getJWTClaimsSet();
            Date expiracion = claims.getExpirationTime();
            if (expiracion == null || expiracion.before(new Date())) {
                throw new AutenticacionException(
                        "token-expirado",
                        "Token expirado",
                        "El Access Token ha expirado. Renueve la sesión con su Refresh Token."
                );
            }

            String sub = claims.getSubject();
            String name = claims.getStringClaim("name");
            String rol = claims.getStringClaim("rol");

            if (sub == null || sub.isBlank() || rol == null || rol.isBlank()) {
                throw new AutenticacionException(
                        "claims-incompletos",
                        "Token inválido",
                        "El Access Token no contiene los claims obligatorios (sub, rol)."
                );
            }

            String nombreSeguro = (name != null && !name.isBlank()) ? name : "Cliente " + sub;
            return new UsuarioAutenticado(sub, nombreSeguro, rol);

        } catch (AutenticacionException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new AutenticacionException(
                    "token-malformado",
                    "Token inválido",
                    "El formato del Access Token JWT es inválido."
            );
        }
    }
}
