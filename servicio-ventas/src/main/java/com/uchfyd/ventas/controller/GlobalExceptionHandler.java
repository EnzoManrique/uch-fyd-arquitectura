package com.uchfyd.ventas.controller;

import com.uchfyd.ventas.config.RequestIdFilter;
import com.uchfyd.ventas.controller.dto.ProblemDetails;
import com.uchfyd.ventas.domain.exception.VentasException;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.stream.Collectors;

/**
 * Traduce toda excepción a Problem Details (RFC 9457) con Content-Type application/problem+json.
 * Siempre incluye type, title, status, detail, instance y requestId.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final MediaType PROBLEM_JSON = MediaType.APPLICATION_PROBLEM_JSON;

    @ExceptionHandler(VentasException.class)
    public ResponseEntity<ProblemDetails> negocio(VentasException ex, HttpServletRequest req) {
        return responder(ex.getStatus(), ex.getSlug(), ex.getTitulo(), ex.getMessage(), req);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetails> validacion(MethodArgumentNotValidException ex, HttpServletRequest req) {
        String detalle = ex.getBindingResult().getFieldErrors().stream()
                .map(e -> e.getField() + ": " + e.getDefaultMessage())
                .collect(Collectors.joining("; "));
        return responder(HttpStatus.BAD_REQUEST, "validacion", "Error de validación", detalle, req);
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<ProblemDetails> cuerpoInvalido(Exception ex, HttpServletRequest req) {
        return responder(HttpStatus.BAD_REQUEST, "peticion-invalida", "Petición inválida",
                "El cuerpo o los parámetros de la petición no tienen un formato válido.", req);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ProblemDetails> rutaInexistente(NoResourceFoundException ex, HttpServletRequest req) {
        return responder(HttpStatus.NOT_FOUND, "recurso-no-encontrado", "Recurso no encontrado",
                "La ruta solicitada no existe.", req);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ProblemDetails> metodo(HttpRequestMethodNotSupportedException ex, HttpServletRequest req) {
        return responder(HttpStatus.METHOD_NOT_ALLOWED, "metodo-no-permitido", "Método no permitido",
                ex.getMessage(), req);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetails> inesperado(Exception ex, HttpServletRequest req) {
        log.error("Error inesperado en {} {}", req.getMethod(), req.getRequestURI(), ex);
        return responder(HttpStatus.INTERNAL_SERVER_ERROR, "error-interno", "Error interno",
                "Ocurrió un error inesperado. Use el requestId para rastrearlo en los logs.", req);
    }

    private ResponseEntity<ProblemDetails> responder(HttpStatus status, String slug, String titulo,
                                                     String detalle, HttpServletRequest req) {
        String requestId = (String) req.getAttribute(RequestIdFilter.MDC_REQUEST_ID);
        ProblemDetails problema = ProblemDetails.of(slug, titulo, status.value(), detalle,
                req.getRequestURI(), requestId);
        return ResponseEntity.status(status).contentType(PROBLEM_JSON).body(problema);
    }
}
