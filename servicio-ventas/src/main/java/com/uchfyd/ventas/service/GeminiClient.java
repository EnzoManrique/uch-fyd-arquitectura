package com.uchfyd.ventas.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

/**
 * Cliente mínimo de Vercel AI Gateway (formato compatible con OpenAI Chat Completions)
 * usando RestClient. Cualquier problema (sin clave, timeout, HTTP != 2xx, JSON inválido)
 * se propaga como IaNoDisponibleException para que AsistenteComprasService active el fallback.
 */
@Component
public class GeminiClient {

    private static final String URL_BASE_DEFECTO = "https://ai-gateway.vercel.sh";
    private static final String MODELO_DEFECTO = "google/gemini-2.5-flash";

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
            @Value("${ventas.ia.model:google/gemini-2.5-flash}") String modelo,
            @Value("${ventas.ia.base-url:https://ai-gateway.vercel.sh}") String baseUrl,
            @Value("${ventas.ia.connect-timeout-ms:3000}") int connectTimeoutMs,
            @Value("${ventas.ia.read-timeout-ms:10000}") int readTimeoutMs
    ) {
        this.objectMapper = objectMapper;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.modelo = (modelo == null || modelo.isBlank()) ? MODELO_DEFECTO : modelo.trim();
        String baseLimpia = (baseUrl == null || baseUrl.isBlank() ? URL_BASE_DEFECTO : baseUrl.trim())
                .replaceAll("/+$", "");
        // Timeouts: el Gateway corta a los 15s, así que Ventas debe rendirse antes (10s).
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeoutMs);
        factory.setReadTimeout(readTimeoutMs);
        this.restClient = RestClient.builder().baseUrl(baseLimpia).requestFactory(factory).build();
    }

    public boolean estaConfigurado() {
        return !apiKey.isEmpty();
    }

    /** Envía el prompt y devuelve el JSON (ya parseado) que generó el modelo. */
    public JsonNode generarJson(String prompt) {
        if (!estaConfigurado()) {
            throw new IaNoDisponibleException("AI_API_KEY no configurada", null);
        }
        // Formato compatible con OpenAI (Vercel AI Gateway):
        // {"model": "{AI_MODEL}", "messages": [{"role": "user", "content": "..."}]}
        Map<String, Object> cuerpo = Map.of(
                "model", modelo,
                "messages", List.of(Map.of("role", "user", "content", prompt))
        );
        try {
            JsonNode respuesta = restClient.post()
                    .uri("/v1/chat/completions")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                    .body(cuerpo)
                    .retrieve()
                    .body(JsonNode.class);
            if (respuesta == null) {
                throw new IaNoDisponibleException("Vercel AI Gateway devolvió una respuesta vacía", null);
            }
            String texto = respuesta.path("choices").path(0).path("message").path("content").asText("");
            if (texto.isBlank()) {
                throw new IaNoDisponibleException("Vercel AI Gateway devolvió una respuesta vacía", null);
            }
            return objectMapper.readTree(limpiarMarkdown(texto));
        } catch (IaNoDisponibleException e) {
            throw e;
        } catch (Exception e) {
            throw new IaNoDisponibleException("Falla al consultar Vercel AI Gateway: " + e.getClass().getSimpleName(), e);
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
