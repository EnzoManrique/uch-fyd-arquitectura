package com.uchfyd.ventas.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.uchfyd.ventas.config.RequestIdFilter;
import com.uchfyd.ventas.controller.dto.ProblemDetails;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Filtro de autenticación JWT local (RS256) para los endpoints protegidos del Servicio de Ventas.
 *
 * - Endpoints públicos: GET /v1/articulos, GET /v1/articulos/{codigo}, GET /health y /actuator/health.
 * - Endpoints protegidos: requieren cabecera "Authorization: Bearer <token>".
 * - Ante falta o invalidez de token responde 401 Unauthorized en formato RFC 9457 (application/problem+json).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class JwtAuthFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(JwtAuthFilter.class);
    public static final String ATRIBUTO_USUARIO = "usuarioAutenticado";

    private final JwtValidator jwtValidator;
    private final ObjectMapper objectMapper;

    public JwtAuthFilter(JwtValidator jwtValidator, ObjectMapper objectMapper) {
        this.jwtValidator = jwtValidator;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {

        if (esRutaPublica(request)) {
            filterChain.doFilter(request, response);
            return;
        }

        String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            escribirError401(
                    request,
                    response,
                    "token-ausente",
                    "No autenticado",
                    "Se requiere un Access Token válido en la cabecera Authorization: Bearer <token>."
            );
            return;
        }

        String token = authHeader.substring(7).trim();
        if (token.isEmpty()) {
            escribirError401(
                    request,
                    response,
                    "token-ausente",
                    "No autenticado",
                    "El token Bearer no puede estar vacío."
            );
            return;
        }

        try {
            UsuarioAutenticado usuario = jwtValidator.validar(token);
            request.setAttribute(ATRIBUTO_USUARIO, usuario);
            filterChain.doFilter(request, response);
        } catch (AutenticacionException ex) {
            log.warn("Autenticación JWT rechazada en {} {}: {}",
                    request.getMethod(), request.getRequestURI(), ex.getMessage());
            escribirError401(request, response, ex.getSlug(), ex.getTitulo(), ex.getMessage());
        }
    }

    private boolean esRutaPublica(HttpServletRequest request) {
        String path = request.getRequestURI();
        String method = request.getMethod();

        if (HttpMethod.OPTIONS.matches(method)) {
            return true;
        }
        if (HttpMethod.GET.matches(method)) {
            if (path.equals("/health") || path.startsWith("/actuator/health")) {
                return true;
            }
            if (path.equals("/v1/articulos") || path.startsWith("/v1/articulos/")) {
                return true;
            }
        }
        return false;
    }

    private void escribirError401(
            HttpServletRequest request,
            HttpServletResponse response,
            String slug,
            String titulo,
            String detalle
    ) throws IOException {
        String requestId = (String) request.getAttribute(RequestIdFilter.MDC_REQUEST_ID);
        ProblemDetails problem = ProblemDetails.of(
                slug,
                titulo,
                HttpStatus.UNAUTHORIZED.value(),
                detalle,
                request.getRequestURI(),
                requestId
        );

        response.setStatus(HttpStatus.UNAUTHORIZED.value());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), problem);
    }
}
