package com.uchfyd.ventas.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

/**
 * Cliente mínimo de la API REST de Gemini (generateContent) con RestClient.
 * Cualquier problema (sin clave, timeout, HTTP != 2xx, JSON inválido) se propaga como
 * IaNoDisponibleException para que el servicio active el fallback.
 */
@Component
public class GeminiClient {

    /** Falla controlada del proveedor de IA. */
    public static class IaNoDisponibleException extends RuntimeException {
        public IaNoDisponibleException(String mensaje, Throwable causa) {
            super(mensaje, causa);
        }
    }

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String apiKey;
    private final String modelo;

    public GeminiClient(
            ObjectMapper objectMapper,
            @Value("${ventas.ia.api-key:}") String apiKey,
            @Value("${ventas.ia.model:gemini-2.5-flash}") String modelo,
            @Value("${ventas.ia.base-url:https://generativelanguage.googleapis.com}") String baseUrl,
            @Value("${ventas.ia.connect-timeout-ms:3000}") int connectTimeoutMs,
            @Value("${ventas.ia.read-timeout-ms:10000}") int readTimeoutMs
    ) {
        this.objectMapper = objectMapper;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.modelo = modelo;
        // Timeouts: el Gateway corta a los 15s, así que Ventas debe rendirse antes (10s).
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeoutMs);
        factory.setReadTimeout(readTimeoutMs);
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    public boolean estaConfigurado() {
        return !apiKey.isEmpty();
    }

    /** Envía el prompt y devuelve el JSON (ya parseado) que generó el modelo. */
    public JsonNode generarJson(String prompt) {
        if (!estaConfigurado()) {
            throw new IaNoDisponibleException("AI_API_KEY no configurada", null);
        }
        // responseMimeType=application/json obliga a Gemini a responder JSON puro.
        Map<String, Object> cuerpo = Map.of(
                "contents", List.of(Map.of("parts", List.of(Map.of("text", prompt)))),
                "generationConfig", Map.of("responseMimeType", "application/json", "temperature", 0.2)
        );
        try {
            JsonNode respuesta = restClient.post()
                    .uri("/v1beta/models/{modelo}:generateContent", modelo)
                    .header("x-goog-api-key", apiKey)
                    .body(cuerpo)
                    .retrieve()
                    .body(JsonNode.class);
            String texto = respuesta.path("candidates").path(0).path("content").path("parts").path(0)
                    .path("text").asText("");
            if (texto.isBlank()) {
                throw new IaNoDisponibleException("Gemini devolvió una respuesta vacía", null);
            }
            return objectMapper.readTree(limpiarMarkdown(texto));
        } catch (IaNoDisponibleException e) {
            throw e;
        } catch (Exception e) {
            throw new IaNoDisponibleException("Falla al consultar Gemini: " + e.getClass().getSimpleName(), e);
        }
    }

    /** Por si el modelo envuelve el JSON en ```json ... ``` */
    private String limpiarMarkdown(String texto) {
        String t = texto.trim();
        if (t.startsWith("```")) {
            t = t.replaceFirst("^```[a-zA-Z]*\\s*", "").replaceFirst("\\s*```$", "");
        }
        return t;
    }
}
