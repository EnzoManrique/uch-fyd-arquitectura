# Guía de Estudio — Etapa 2: Servicio de Ventas (Java 21 + Spring Boot + PostgreSQL)

Resumen del diseño e implementación del **Servicio de Ventas** de **UCH-FyD (Ferretería Mayorista)** para la defensa oral.

---

## 1. Rol en la Arquitectura y Restricciones

- **Rol SOA:** *Service Provider* de los procesos de grano grueso `ConsultarCatálogo`, `MantenerArtículo` y `ConfirmarPedido`.
- **Restricción R3:** usa **PostgreSQL** como base exclusiva (`uch-fyd-postgres`). Nunca accede a MongoDB; Identidad nunca accede a PostgreSQL.
- **Red:** contenedor `uch-fyd-ventas` en la red `privada`. El puerto `8081` se expone **temporalmente** en `docker-compose.yml` para probar; la Etapa 3 (Gateway) lo elimina.
- **Autenticación sin acoplamiento:** valida el JWT localmente con la clave pública (JWKS). No consulta a Identidad por cada petición.

---

## 2. Estructura de Capas

```text
servicio-ventas/
├── Dockerfile                 # Multi-stage: maven:3.9-temurin-21 (build) -> temurin:21-jre-alpine (run)
├── pom.xml
└── src/main/
    ├── resources/
    │   ├── application.yml    # Datasource, JWKS, TTL de caché, logs JSON
    │   └── schema.sql         # CREATE SEQUENCE IF NOT EXISTS pedidos_numero_seq
    └── java/com/uchfyd/ventas/
        ├── config/       RequestIdFilter (X-Request-ID + MDC), DataSeeder
        ├── security/     JwtAuthFilter, JwtValidator, JwksClientService (Circuit Breaker + caché)
        ├── controller/   ArticuloController, PedidoController, GlobalExceptionHandler (+ dto/)
        ├── service/      ConsultarCatalogoService, MantenerArticuloService,
        │                 ConfirmarPedidoService, PedidoTransaccionalService, CatalogoCache
        ├── domain/       Articulo (@Version), Pedido, LineaPedido, RegistroIdempotencia, excepciones
        └── repository/   ArticuloRepository, PedidoRepository, RegistroIdempotenciaRepository
```

Regla de capas: el `controller` solo traduce HTTP; la lógica vive en `service` y `domain`.

---

## 3. Patrones Implementados

### 3.1 Validación JWT local + Circuit Breaker (ADR 1, 3)
- `JwtAuthFilter` exige `Authorization: Bearer` en todo salvo `GET /v1/articulos*` y `/actuator/health`. Sin token → **401**.
- `JwtValidator` verifica firma RS256, expiración y claims (`sub`, `name`, `rol`) con la clave pública.
- `JwksClientService` descarga el JWKS de Identidad, lo guarda en **caché local** (TTL 300 s) y protege la llamada con **Resilience4j Circuit Breaker**: si Identidad cae, se sigue validando con la clave cacheada.
- El rol se controla en el controller: `POST/PUT /v1/articulos` solo `admin` → **403** si no.

### 3.2 Cache-Aside en memoria (ADR 5)
- `ConsultarCatalogoService.listar`: primero busca en `CatalogoCache` (clave = página|tamaño|texto|categoría, TTL 15 s); si no está (**MISS**) consulta PostgreSQL y guarda; si está (**HIT**) responde de memoria.
- Se **invalida** al crear/editar un artículo y al confirmar un pedido (el stock cambió).
- El stock usado para vender **nunca** se lee de caché, siempre de PostgreSQL.

### 3.3 Bloqueo Optimista — 0% sobreventa (ADR 2)
- `Articulo` tiene `@Version`. Al hacer `UPDATE ... WHERE version = ?`, si otro pedido modificó la fila, Hibernate lanza `ObjectOptimisticLockingFailureException`.
- `ConfirmarPedidoService` hace **1 reintento** (cada intento en transacción nueva `REQUIRES_NEW` en `PedidoTransaccionalService`, releyendo stock fresco). Si persiste el conflicto o no hay stock → **409** `stock-agotado`.
- Se evita deadlock ordenando los artículos por código antes de descontar.
- `Articulo.descontarStock` valida `stock >= cantidad`: el stock jamás queda negativo.

### 3.4 Idempotencia (ADR 10)
- `POST /v1/pedidos` exige `Idempotency-Key` (sin ella → **400**).
- Tabla `idempotencia_pedidos` con `UNIQUE(idempotency_key)` + **hash SHA-256** del cuerpo (ítems ordenados).
- Misma key + mismo cuerpo → **200** con el pedido original (no crea otro). Misma key + cuerpo distinto → **422**. Primera vez → **201**.
- Pedido y registro de idempotencia se guardan en la **misma transacción ACID**. Si dos peticiones con la misma key chocan en el `UNIQUE`, se captura `DataIntegrityViolationException` y se devuelve el pedido original.

### 3.5 Errores RFC 9457 y trazabilidad (ADR 9)
- `GlobalExceptionHandler` y `JwtAuthFilter` responden `Content-Type: application/problem+json` con `type, title, status, detail, instance, requestId`.
- `RequestIdFilter` lee o genera `X-Request-ID`, lo pone en el MDC (aparece en cada log JSON) y lo devuelve en la respuesta.

---

## 4. Endpoints (contrato `contratos/ventas-v1.yaml`)

| Método | Ruta | Acceso | Respuestas |
|---|---|---|---|
| GET | `/v1/articulos?page&size&q&categoria` | Público | 200 |
| GET | `/v1/articulos/{id}` | Público | 200, 404 |
| POST | `/v1/articulos` | admin | 201, 400, 401, 403, 409 |
| PUT | `/v1/articulos/{id}` | admin | 200, 400, 401, 403, 404, 409 |
| POST | `/v1/pedidos` (+ `Idempotency-Key`) | Autenticado | 201, 200, 400, 401, 404, 409, 422 |
| GET | `/v1/pedidos` | Autenticado (cliente ve los suyos, admin todos) | 200, 401 |
| GET | `/v1/pedidos/{numero}` | Dueño o admin | 200, 401, 403, 404 |

Seed: ~45 artículos de ferretería mayorista (caños PVC, codos, tes, adhesivos, termofusión PPR, surtidores, canillas, llaves de paso, flexibles, flotantes, bombas y tanques). `PVC-40-3M` tiene **stock = 5** para la demo de concurrencia. Además, `DataSeeder` asigna de forma idempotente el campo opcional `imagenUrl` (`/assets/productos/<rubro>.svg`) cuando está vacío o nulo, sin tocar stock, precios ni pedidos existentes (ver detalle en `docs/07-imagenes-catalogo.md`).

---

## 5. Docker

- `Dockerfile` multi-stage: etapa 1 compila con Maven (JDK 21), etapa 2 corre solo el JAR en JRE 21 Alpine (imagen liviana).
- `docker-compose.yml`: `servicio-ventas` depende de `postgres` (`service_healthy`) y su healthcheck consulta `/actuator/health`.
- Levantar: `docker compose up --build -d`.

---

## 6. Resultados de verificación (`scripts/probar-ventas.ps1`)

| Prueba | Resultado |
|---|---|
| Catálogo cacheado | 1ª consulta: log `MISS`; 2ª: log `HIT` |
| Sin token en `/v1/pedidos` | 401 `application/problem+json` con `requestId` |
| Cliente en `POST /v1/articulos` | 403; admin → 201 |
| Idempotencia | 1ª: 201 `PED-2026-00002`; reintento misma key: 200 mismo número; otro cuerpo: 422; sin key: 400 |
| Concurrencia: 15 pedidos simultáneos sobre stock=5 | **5 × 201, 10 × 409**, stock final 0 (0% sobreventa) |

---

## 7. Preguntas probables de examen

- **¿Por qué optimista y no pesimista?** Los conflictos son raros y las transacciones cortas; evita bloquear filas y escala mejor. El costo es reintentar o rechazar con 409.
- **¿Por qué ordenar artículos antes de descontar?** Para que dos pedidos con los mismos artículos tomen los recursos en el mismo orden y no haya deadlocks.
- **¿Qué pasa si Identidad se cae?** Ventas valida con la clave pública cacheada; el Circuit Breaker corta los reintentos al JWKS.
- **¿Por qué el hash del cuerpo en idempotencia?** Para distinguir un reintento legítimo (mismo cuerpo) de un mal uso de la key (cuerpo distinto → 422).
- **¿Por qué no leer stock de caché al vender?** Podría estar desactualizado (TTL 15 s) y causaría sobreventa.
