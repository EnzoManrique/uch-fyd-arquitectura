# Arquitectura del Sistema — UCH-FyD (Ferretería Mayorista)

## 1. Propósito y Dominio
Sistema distribuido de gestión de catálogo y toma de pedidos para una **ferretería mayorista** (caños de PVC, surtidores, cañerías, accesorios de plomería y materiales).
- **Fuera de alcance:** cobros online (pagos externos) y logística/envío físico.
- **Estilo general:** SOA liviana implementada sobre REST (**WOA = SOA + WWW + REST**), sin SOAP (Restricción R2).

## 2. Restricciones Innegociables
- **R1 (Identidad distribuida):** El Servicio de Identidad debe estar en **Node.js + MongoDB**, aislado en su propio contenedor/nodo.
- **R2 (Solo REST):** Comunicación exclusivamente REST/JSON sobre HTTP(S). Prohibido SOAP/WSDL/ESB.
- **R3 (Persistencia relacional):** El Servicio de Ventas debe usar una base de datos relacional (**PostgreSQL**) con transacciones ACID para garantizar **0% de sobreventa**.

## 3. Componentes y Stack Tecnológico

| Componente | Rol SOA | Stack | Base de Datos | Puerto interno |
| :--- | :--- | :--- | :--- | :--- |
| **Frontend SPA** | Service Consumer | HTML5 + CSS3 + JS mínimo (Vanilla) | Ninguna | `80` (Nginx) |
| **API Gateway** | Service Broker / Mediator | Java 21 + Spring Cloud Gateway | Ninguna (caché efímera) | `8080` (Único público) |
| **Servicio de Identidad** | Service Provider | Node.js (Express) | MongoDB | `3001` (Red privada) |
| **Servicio de Ventas** | Service Provider | Java 21 + Spring Boot (N-Capas) | PostgreSQL | `8081` (Red privada) |
| **Módulo Asistente IA** | Capacidad IA (en Ventas o microservicio liviano) | Java 21 (Spring AI / HTTP a LLM API) | Lee catálogo vía Ventas | Integrado en Ventas (`/v1/asistente`) |

## 4. Patrones Arquitectónicos Aplicados (Trazabilidad TP2 y TP3)
1. **API Gateway como único punto público (ADR 7):** Centraliza ruteo (`/v1/auth/**`, `/v1/usuarios/**` -> Identidad; `/v1/articulos/**`, `/v1/pedidos/**`, `/v1/asistente/**` -> Ventas), validación JWT en el borde, Rate Limiting (`429/503` + `Retry-After`), caché HTTP para `GET /v1/articulos`, CORS y generación/propagación de `X-Request-ID`. Sin lógica de negocio.
2. **Doble Token + JWKS (ADR 1, ADR 3):**
   - **Access Token:** JWT firmado asimétricamente (`RS256`, vigencia 15 min) con claims `sub`, `name`, `rol` (`cliente` | `admin`) y `kid`.
   - **Refresh Token:** vigencia 7 días, persistido en MongoDB para permitir revocación en logout o desactivación de cuenta.
   - **Endpoint público interno:** `GET /.well-known/jwks.json` expuesto por Identidad.
3. **Circuit Breaker + Caché local de JWKS (ADR 4):** El Gateway y el Servicio de Ventas cachean la clave pública JWKS protegida por **Resilience4j**. Si Identidad cae, el circuito se abre y las compras continúan usando la clave en caché. Si no hay clave en caché, se rechaza con `401 Unauthorized`.
4. **Arquitectura Interna en Capas (Servicio de Ventas):**
   - `controller` (Fachada REST v1, validación DTO, re-verificación local de JWT y rol).
   - `service` (Procesos de negocio de grano grueso: `ConfirmarPedido`, `ConsultarCatalogo`, `MantenerArticulo`, `AsistenteCompras`).
   - `domain` (Entidades `Articulo`, `Pedido`, `LineaPedido`, reglas de stock e importe).
   - `repository` (Spring Data JPA + Cache-Aside).
5. **Cache-Aside para Catálogo (ADR 5):** Lecturas de `GET /v1/articulos` cacheadas en memoria (TTL corto, ej. 10-30s). La confirmación de pedidos **jamás** lee stock desde caché; siempre va a PostgreSQL.
6. **Bloqueo Optimista (ADR 2):** Columna `version` (`@Version` en JPA) en tabla `articulos`. Transacción breve: valida stock, ejecuta `UPDATE ... WHERE id=? AND version=?`, inserta pedido. Ante conflicto de versión realiza **1 reintento automático**; si falla o no hay stock, devuelve `409 Conflict` ("Stock agotado").
7. **Idempotencia en Pedidos (ADR 10):** `POST /v1/pedidos` exige cabecera `Idempotency-Key` (UUID). Se guarda con restricción `UNIQUE` junto al hash del cuerpo en la misma transacción. Reintento con misma clave y mismo cuerpo -> `200 OK` con el pedido original. Misma clave con distinto cuerpo -> `422 Unprocessable Entity`.
8. **Contratos OpenAPI 3 y Errores Uniformes (ADR 9):** Todos los endpoints están versionados en `/v1` y documentados en OpenAPI 3. Todos los errores devuelven **Problem Details** (`application/problem+json`, RFC 9457) incluyendo `requestId`.
9. **Observabilidad:** Logs estructurados en JSON con `X-Request-ID` en Gateway, Identidad y Ventas.

## 5. Integración de Inteligencia Artificial (Asistente de Compras / Buscador Semántico)
- **Endpoint:** `POST /v1/asistente/recomendar` (consumido vía Gateway por clientes autenticados).
- **Flujo:**
  1. El cliente escribe una necesidad en lenguaje natural (ej. *"Necesito armar una bajada de agua con caños de PVC de 110mm y 2 surtidores por menos de $80.000"*).
  2. El Servicio de Ventas obtiene los artículos disponibles del catálogo y envía el contexto + consulta del usuario al LLM.
  3. El LLM devuelve una respuesta estructurada en JSON con los códigos de artículo sugeridos, cantidades recomendadas y explicación breve.
  4. El frontend muestra la propuesta y permite al cliente confirmar el pedido con un clic usando el flujo normal de `POST /v1/pedidos` (respetando stock real, bloqueo optimista e idempotencia).