package com.uchfyd.ventas.controller.dto;

/**
 * Formato uniforme de errores según RFC 9457 (application/problem+json - ADR 9).
 */
public record ProblemDetails(
        String type,
        String title,
        int status,
        String detail,
        String instance,
        String requestId
) {
    public static final String BASE_TYPE_URI = "https://uch-fyd.local/problemas/";

    public static ProblemDetails of(
            String slug,
            String title,
            int status,
            String detail,
            String instance,
            String requestId
    ) {
        return new ProblemDetails(
                BASE_TYPE_URI + slug,
                title,
                status,
                detail,
                instance,
                requestId
        );
    }
}
