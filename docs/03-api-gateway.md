# Guía de Estudio — Etapa 3: API Gateway (Java 21 + Spring Cloud Gateway)

Resumen del diseño e implementación del **API Gateway** de **UCH-FyD (Ferretería Mayorista)** para la defensa oral.

---

## 1. Rol en la Arquitectura

- **Rol SOA:** *Service Broker / Mediator*. Es el **único punto público** (ADR 7). Sin lógica de negocio ni base de datos (solo caché efímera en memoria).
- **Contenedor:** `uch-fyd-gateway`, conectado a las redes `publica` y `privada`. Escucha en `8080` dentro del contenedor.
- **Aislamiento de red:** se quitaron los `ports` de `servicio-identidad` (3001) y `servicio-ventas` (8081). Solo el Gateway publica puerto al host.
- **Puerto en el host:** `${GATEWAY_PORT:-8088}:8080`. En esta máquina el `8080` estaba ocupado por un proceso ajeno (Oracle TNS Listener), por eso se publica en `8088`. Si el `8080` está libre: `GATEWAY_PORT=8080` en `.env`.

---

## 2. Estructura

```text
gateway/
├── Dockerfile                  # Multi-stage: maven:3.9-temurin-21 (build) -> temurin:21-jre-alpine (run)
├── pom.xml                     # Spring Boot 3.4.3 + Spring Cloud 2024.0.0 + Resilience4j + Nimbus JOSE
└── src/main/
    ├── resources/application.yml   # Rutas, JWKS, rate limit, caché, CORS, logs JSON
    └── java/com/uchfyd/gateway/
        ├── GatewayApplication
        ├── filter/   RequestIdWebFilter, RateLimitWebFilter, JwtAuthWebFilter, CacheHttpWebFilter
        ├── security/ JwksClienteService (Circuit Breaker + caché), JwtValidador
        ├── config/   CorsConfig, ManejadorErroresGlobal
        └── http/     Problemas (RFC 9457), RutasPublicas
```

---

## 3. Ruteo por contrato (DNS interno de Docker)

| Prefijo | Destino |
| :--- | :--- |
| `/v1/auth/**`, `/v1/usuarios/**` | `http://servicio-identidad:3001` |
| `/v1/articulos/**`, `/v1/pedidos/**`, `/v1/asistente/**` | `http://servicio-ventas:8081` |

Definido en `application.yml` (`spring.cloud.gateway.routes`). Sin Eureka: el nombre del servicio lo resuelve el DNS de Docker Compose.

---

## 4. Cadena de filtros (orden de ejecución)

Spring Cloud Gateway es **reactivo** (WebFlux/Netty). Los filtros son `WebFilter` con `@Order`, anteriores al ruteo:

| Orden | Filtro | Qué hace |
| :--- | :--- | :--- |
| 1 | `RequestIdWebFilter` | Genera/respeta `X-Request-ID` (validado con regex), lo propaga al servicio destino, lo pone en la respuesta y escribe un log JSON por petición. |
| 2 | `CorsWebFilter` | CORS. Responde preflight `OPTIONS` sin exigir JWT; los 401/429 también llevan cabeceras CORS. |
| 3 | `RateLimitWebFilter` | Ventana fija en memoria por IP y por regla. `POST /v1/pedidos`: configurable con `RATE_LIMIT_PEDIDOS_MAX` (por defecto 20 por 30 s). Resto: 300 por 60 s. Excedido → `429` + `Retry-After`. |
| 4 | `JwtAuthWebFilter` | Valida el Bearer JWT salvo en rutas públicas. Falla → `401`. |
| 5 | `CacheHttpWebFilter` | Caché de `GET /v1/articulos` y `GET /v1/articulos/{codigo}`. |

Por qué CORS va antes que JWT: el navegador manda el preflight sin token; si JWT corriera primero, lo rechazaría.

### Rutas públicas (sin token)
`POST /v1/auth/registro`, `POST /v1/auth/login`, `POST /v1/auth/refresh`, `GET /v1/articulos`, `GET /v1/articulos/{codigo}` (y `/actuator/health` del propio Gateway). Todo lo demás exige JWT. Está centralizado en `RutasPublicas`.

---

## 5. JWT + JWKS + Circuit Breaker (ADR 1, 3, 4)

- `JwtValidador` verifica: algoritmo **solo RS256** (evita ataques con `none`/HS256), firma con la clave pública del `kid`, vencimiento (`exp`) y claims `sub`/`rol`.
- `JwksClienteService` descarga `http://servicio-identidad:3001/.well-known/jwks.json` y guarda las claves en un `ConcurrentHashMap` (TTL 300 s).
- **Circuit Breaker (Resilience4j):** ventana de 5 llamadas, mínimo 3, abre con 50 % de fallos, 30 s en OPEN.
  - Identidad cae y hay clave en caché → se sigue validando con la clave guardada (las compras continúan).
  - Identidad cae y no hay clave → `401`.
- La llamada JWKS es bloqueante, por eso se ejecuta en `Schedulers.boundedElastic()` para no bloquear el event loop de Netty.
- Ventas **vuelve a validar** el token y el rol (defensa en profundidad); el Gateway no autoriza por rol.

---

## 6. Caché HTTP liviana

- Solo `GET /v1/articulos` y `/{codigo}`. **Nunca** `/v1/pedidos` (el filtro ignora todo lo que no sea catálogo público).
- Respeta `Cache-Control` de la respuesta (`no-store`, `no-cache`, `private`, `max-age=0` → no se guarda; `max-age=N` → TTL N, tope 300 s; sin cabecera → 15 s) y de la petición (`no-cache`/`no-store` saltan la caché).
- Escrituras en `/v1/articulos/**` (POST/PUT/PATCH/DELETE) invalidan la caché.
- Cabecera `X-Cache: MISS|HIT` para demostrarlo. Es una capa más sobre el Cache-Aside de Ventas (ADR 5); el stock de los pedidos jamás se lee de caché.

---

## 7. Errores uniformes y trazabilidad

- Todo error generado por el Gateway (401, 429, 404, 503, 504, 500) sale como `application/problem+json` con `type`, `title`, `status`, `detail`, `instance` y `requestId` (`Problemas` + `ManejadorErroresGlobal`).
- `429` incluye `Retry-After` (segundos hasta que termina la ventana). `401` incluye `WWW-Authenticate: Bearer`.
- Los errores de los servicios destino pasan sin modificar.
- Logs en JSON (`logging.structured.format.console=logstash`) con `requestId`, `metodo`, `ruta`, `status`, `duracionMs`. El mismo `X-Request-ID` aparece en los logs de Gateway, Identidad y Ventas.

---

## 8. Verificación (todo por el Gateway)

Script: `scripts/probar-gateway.ps1`. Resultados obtenidos:

| Prueba | Resultado |
| :--- | :--- |
| `GET /v1/pedidos` sin token | `401` `application/problem+json` |
| `POST /v1/auth/login` con `X-Request-ID: demo-trazabilidad-001` | `200`, la misma cabecera vuelve en la respuesta |
| `GET /v1/articulos` dos veces | `X-Cache: MISS` y luego `HIT` |
| Token falso | `401` |
| `POST /v1/pedidos` con `Idempotency-Key` y su reintento | `201` y luego `200` (pedido original) |
| Ráfaga de 8 `POST /v1/pedidos` | 3 × `201` (más los 2 anteriores = cupo de 5), luego `429` con `Retry-After` |
| Preflight `OPTIONS` con `Origin` | `200` con cabeceras `Access-Control-*` |
| `localhost:3001` y `localhost:8081` desde el host | Sin respuesta (puertos no publicados) |

---

## 9. Preguntas probables de la defensa

1. **¿Por qué un Gateway?** Un único punto público concentra seguridad, límites, caché y trazabilidad sin tocar los servicios; los servicios internos quedan en red privada.
2. **¿Por qué el Gateway valida JWT si Ventas también lo hace?** El Gateway corta tráfico inválido temprano; Ventas re-verifica y controla el rol (defensa en profundidad).
3. **¿Qué pasa si Identidad se cae?** Se abre el Circuit Breaker y se usa la clave pública cacheada; con JWT vigente se sigue comprando. Sin clave en caché → 401.
4. **¿Por qué rate limit en memoria y no Redis?** Es una sola instancia y Redis fue descartado (sobreingeniería). Con varias instancias cada una tendría su propio contador: limitación conocida del MVP.
5. **¿Por qué reactivo?** Spring Cloud Gateway corre sobre Netty; pocos hilos atienden muchas conexiones. Lo bloqueante (JWKS) se aísla en `boundedElastic`.
6. **¿Por qué el puerto del host es 8088?** El 8080 estaba ocupado por Oracle; es configurable con `GATEWAY_PORT`.
