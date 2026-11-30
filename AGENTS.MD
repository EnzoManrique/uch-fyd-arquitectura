# Instrucciones para el Agente (Antigravity IDE)

## Contexto del Proyecto
Este repositorio implementa el MVP del proyecto integrador de **Arquitectura de Sistemas** (Caso UCH-FyD: Ferretería Mayorista). El desarrollador debe defender y explicar todo el código en un examen oral, por lo que la **claridad, simplicidad y fidelidad a `arquitectura.md`** son prioritarias sobre optimizaciones innecesarias.

## Reglas de Stack y Diseño
1. **Java 21 + Spring Boot 3.x** para `gateway` y `servicio-ventas`. Usar código limpio, explícito y bien comentado en español en las partes críticas (bloqueo optimista, idempotencia, Circuit Breaker, validación JWT).
2. **Node.js (Express)** para `servicio-identidad` con **MongoDB** (Restricción R1). Mantenerlo minimalista, en pocos archivos claros y sin frameworks pesados.
3. **PostgreSQL** únicamente para `servicio-ventas` (Restricción R3). Prohibido que Ventas acceda a MongoDB o que Identidad acceda a PostgreSQL.
4. **Frontend:** Usar **HTML5 + CSS3 + JavaScript Vanilla mínimo** (sin React, sin TypeScript, sin bundlers). Mantener el JS corto, modular y muy fácil de leer.
5. **Contratos y Errores:**
   - Todos los endpoints llevan prefijo `/v1`.
   - Todos los errores deben devolver `Content-Type: application/problem+json` (RFC 9457) con `type`, `title`, `status`, `detail`, `instance` y `requestId`.
   - Propagar siempre la cabecera `X-Request-ID`.
6. **Sin sobreingeniería:** No agregar Kafka, RabbitMQ, Redis ni Eureka (fueron explícitamente descartados en TP2 y TP3). Usar caché en memoria local y DNS interno de Docker Compose.
7. **Idioma:** Nombres de rutas, entidades de negocio, comentarios y documentación en español (coherente con los contratos del TP3).
8. **Documentación para defensa oral (`/docs`):** Al finalizar cada etapa del roadmap, crear un archivo en `/docs/0X-nombre-etapa.md` explicado en español claro y didáctico que incluya:
   - Qué hace el módulo y qué archivos clave lo componen.
   - Cómo se aplicaron los patrones y ADRs del proyecto (ej. RS256, JWKS, Circuit Breaker, Bloqueo Optimista).
   - Flujo paso a paso de una petición real.
   - 3 preguntas típicas de examen oral con sus respuestas concretas basadas en el código generado.