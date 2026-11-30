# Guía de Defensa Oral y Despliegue — Etapa 6 (UCH-FyD MVP)

Guion práctico de **5 minutos** y banco de respuestas técnicas para defender el proyecto integrador **UCH-FyD (Ferretería Mayorista)** frente al tribunal de Arquitectura de Sistemas.

---

## 1. Qué hace la Etapa 6 y archivos clave

Esta etapa cierra el proyecto integrando la **demostración automatizada en vivo** de todos los atributos de calidad (concurrencia, idempotencia, resiliencia, trazabilidad e IA) y la **preparación para despliegue en la nube** sin romper Docker Compose local.

| Archivo | Propósito |
| :--- | :--- |
| [gateway/src/main/resources/application.yml](file:///c:/Users/enzo/Desktop/Proyectos/arquitectura_final/gateway/src/main/resources/application.yml) | Hace configurable `RATE_LIMIT_PEDIDOS_MAX` (por defecto `20` pedidos cada `30s`) para demostrar tanto concurrencia (15 simultáneos) como Rate Limiting (`>20` → `429` + `Retry-After`). |
| [docker-compose.yml](file:///c:/Users/enzo/Desktop/Proyectos/arquitectura_final/docker-compose.yml) | Expone `RATE_LIMIT_PEDIDOS_MAX` y `RATE_LIMIT_PEDIDOS_VENTANA` al contenedor `uch-fyd-gateway` conservando intactas las redes `publica` y `privada`. |
| [scripts/demo-defensa.ps1](file:///c:/Users/enzo/Desktop/Proyectos/arquitectura_final/scripts/demo-defensa.ps1) | Script PowerShell en 5 bloques con salida en colores contra `http://localhost:8088`, 100 % repetible (restaura stock de `PVC-40-3M` a `20` al terminar). |
| [docs/despliegue-nube.md](file:///c:/Users/enzo/Desktop/Proyectos/arquitectura_final/docs/despliegue-nube.md) | Guía paso a paso para publicar Frontend en Vercel, Backend en Railway/Render y bases en MongoDB Atlas + PostgreSQL gestionado (Neon/Render). |
| [docs/06-defensa-y-despliegue.md](file:///c:/Users/enzo/Desktop/Proyectos/arquitectura_final/docs/06-defensa-y-despliegue.md) | Este guion de 5 minutos y guía de preguntas difíciles del tribunal. |

---

## 2. Preparación previa (2 minutos antes de empezar)

Antes de compartir pantalla, verificá que los 6 contenedores estén sanos:

```powershell
docker compose up -d
docker ps --format "table {{.Names}}\t{{.Status}}\t{{.Ports}}"
```

Confirmá que veas:
- `uch-fyd-frontend` (`3000->80`), `uch-fyd-gateway` (`8088->8080`) como **únicos puertos publicados** al host.
- `uch-fyd-identidad`, `uch-fyd-ventas`, `uch-fyd-mongo`, `uch-fyd-postgres` en estado `(healthy)` y **sin puertos al host** (red `privada`).
- Abrí el navegador en `http://localhost:3000` (con DevTools `F12` → pestaña *Network* lista) y una terminal PowerShell posicionada en la raíz del proyecto.

---

## 3. Guion cronometrado de 5 minutos para el examen oral

### Minuto 0:00 – 0:45 · Panorama de Arquitectura y Restricciones
- **Qué mostrar:** salida de `docker ps` (ya abierta en terminal) y una mención breve de la topología.
- **Qué decir:**
  > *"Implementamos UCH-FyD como una arquitectura WOA/SOA liviana sobre REST/JSON (R2), dividida en 2 servicios de negocio y un API Gateway como único punto público (ADR 7). Identidad corre en Node.js + MongoDB (R1) y Ventas en Java 21 + Spring Boot + PostgreSQL (R3). Ningún servicio interno publica puertos al host: solo salen el Frontend (3000) y el API Gateway (8088). Descartamos Kafka, Redis y Eureka por ser sobreingeniería para este MVP."*

### Minuto 0:45 – 2:15 · Demostración en el Navegador (`http://localhost:3000`)
- **Paso A — Catálogo público + Caché HTTP:** recargar el catálogo y señalar en *Network* (o en la UI) que `GET http://localhost:8088/v1/articulos` responde `X-Cache: MISS` la 1ª vez y `X-Cache: HIT` la 2ª (ADR 5 + caché en Gateway). Remarcar que el navegador **jamás** llama a `:3001` ni `:8081`.
- **Paso B — Doble Token + Activación (o Login directo):** iniciar sesión como `admin@uchfyd.com` / `Admin123!` (o como cliente activo) y mostrar:
  - **Asistente de Compras IA:** escribir *"Necesito caños de PVC de 110mm y 2 surtidores"* con presupuesto `$150000`, mostrar la explicación, el badge (`IA` o `FALLBACK`) y hacer clic en **"Cargar propuesta al pedido"**.
  - **Confirmar Pedido:** hacer clic en **"Confirmar Pedido"** mostrando el número de pedido (`PED-2026-...`) y el **`X-Request-ID`** devuelto. Aclarar que el botón genera un `Idempotency-Key` con `crypto.randomUUID()` (ADR 10).
  - *(Si queda tiempo)* Mostrar brevemente **Panel Admin** (activación de usuarios inactivos + edición de stock).

### Minuto 2:15 – 4:15 · Demostración en Terminal (`.\scripts\demo-defensa.ps1`)
- **Qué correr:**
  ```powershell
  .\scripts\demo-defensa.ps1
  ```
- **Qué ir narrando mientras corren los 5 bloques en verde:**
  1. **Bloque 1 — Concurrencia (0 % sobreventa, ADR 2):** *"El admin fija `PVC-40-3M` en stock 5 y disparamos 15 pedidos simultáneos. Gracias a `@Version` en PostgreSQL y 1 reintento automático, pasan exactamente **5 pedidos (`201`)**, se rechazan **10 (`409 Conflict` en formato RFC 9457 'Stock agotado')** y el stock final es **0**."*
  2. **Bloque 2 — Idempotencia (ADR 10):** *"Enviamos el mismo pedido dos veces con la misma `Idempotency-Key`. El primero devuelve `201` y el segundo `200` con el **mismo número de pedido** y **un único descuento de stock**."*
  3. **Bloque 3 — Resiliencia (ADR 4):** *"Ejecutamos `docker stop uch-fyd-identidad` para simular la caída total de Identidad. A pesar de estar caído, un cliente con JWT vigente sigue comprando y recibe `201 Created`, porque Gateway y Ventas validan la firma `RS256` con la clave pública JWKS cacheada protegida por Resilience4j Circuit Breaker. Luego volvemos a levantar Identidad hasta `healthy`."*
  4. **Bloque 4 — Trazabilidad distribuida (ADR 9):** *"Tomamos el `X-Request-ID` del pedido del Bloque 3 y lo buscamos en los logs JSON de `uch-fyd-gateway` y `uch-fyd-ventas`: vemos la misma transacción correlacionada de punta a punta con tiempos en milisegundos."*
  5. **Bloque 5 — Asistente IA + Limpieza:** *"Mostramos la consulta en lenguaje natural a `POST /v1/asistente/recomendar`, validando que siempre devuelve artículos reales y precios recalculados desde PostgreSQL (con fallback controlado si Gemini no responde). Al final el script deja `PVC-40-3M` en 20 unidades."*

> [!TIP]
> **Si el tribunal pide ver Rate Limiting (`429 + Retry-After`) en vivo:**
> Podés explicar que está configurado por variable de entorno (`RATE_LIMIT_PEDIDOS_MAX=20` cada `30s`) para que quepan los 15 pedidos de concurrencia + los bloques 2 y 3 sin disparar `429`, y si querés demostrar `429` al instante corrés una ráfaga de 22 pedidos (o levantás el gateway con `RATE_LIMIT_PEDIDOS_MAX=5` y ejecutás `.\scripts\probar-gateway.ps1`).

### Minuto 4:15 – 5:00 · Despliegue en la Nube y Cierre
- **Qué decir:**
  > *"Todo el sistema está containerizado con Dockerfiles multi-stage y configurado por variables de entorno (`MONGO_URI`, `SPRING_DATASOURCE_URL`, `IDENTIDAD_URL`, `VENTAS_URL`, `JWKS_URI`, `CORS_ORIGENES`, `AI_API_KEY`). En `docs/despliegue-nube.md` tenemos documentado el paso a paso para publicarlo en Vercel (Frontend) + Railway/Render (Gateway público y servicios internos) + MongoDB Atlas y Neon/Render PostgreSQL sin cambiar lógica de negocio."*

---

## 4. Flujo real verificado (evidencia de trazabilidad)

Durante la ejecución real de `scripts/demo-defensa.ps1`, una compra ejecutada **mientras `uch-fyd-identidad` estaba detenido** generó el `X-Request-ID: f38e01c8-a891-4858-ad39-78da520592e7` y dejó esta traza correlacionada:

1. **API Gateway (`uch-fyd-gateway`, `RequestIdWebFilter`):**
   - Genera el `X-Request-ID`, verifica CORS, Rate Limit (`<= 20/30s`) y firma `RS256` del JWT usando la clave pública en caché local (`JwksClienteService` + Circuit Breaker).
   - Propaga la cabecera al servicio interno y registra:
     `{"message":"HTTP POST /v1/pedidos -> 201","requestId":"f38e01c8-a891-4858-ad39-78da520592e7","status":201,"duracionMs":47}`
2. **Servicio de Ventas (`uch-fyd-ventas`, `RequestIdFilter` + `ConfirmarPedidoService`):**
   - Carga el mismo `X-Request-ID` en el MDC, re-verifica localmente el JWT (defensa en profundidad), ejecuta la transacción ACID en PostgreSQL (bloqueo optimista `@Version` + registro `UNIQUE` de `Idempotency-Key`) e invalida `CatalogoCache`.
   - Registra el evento de negocio y el resumen HTTP con el mismo `requestId`:
     `{"message":"Pedido confirmado numero=PED-2026-00041 ... intento=1","requestId":"f38e01c8-a891-4858-ad39-78da520592e7"}`
     `{"message":"HTTP POST /v1/pedidos -> 201 (36 ms)","requestId":"f38e01c8-a891-4858-ad39-78da520592e7"}`

---

## 5. Preguntas más difíciles del tribunal (con respuestas concretas del código)

### 1. ¿Cómo garantizan 0 % de sobreventa con Bloqueo Optimista? ¿Por qué no usaron `SELECT FOR UPDATE` (pesimista)?
- En `Articulo.java` tenemos `@Version` gestionado por JPA/Hibernate. En `PedidoTransaccionalService`, cada transacción es muy corta (`REQUIRES_NEW`): lee stock directo de PostgreSQL (**jamás** de caché), ordena los artículos por código para evitar deadlocks, valida `stock >= cantidad` y ejecuta `UPDATE articulos SET stock = ?, version = version + 1 WHERE id = ? AND version = ?`.
- Si dos pedidos compiten sobre la misma fila, solo uno comitea; el otro lanza `ObjectOptimisticLockingFailureException`. `ConfirmarPedidoService` realiza exactamente **1 reintento automático** (`MAX_INTENTOS_BLOQUEO_OPTIMISTA = 2`); si vuelve a chocar o ya no queda stock, responde `409 Conflict` (`application/problem+json`).
- Elegimos optimista sobre pesimista (ADR 2) porque en un catálogo mayorista las lecturas superan ampliamente a los choques simultáneos sobre el mismo SKU; optimista evita retener bloqueos de fila en PostgreSQL y escala mejor manteniendo el 0 % de sobreventa.

### 2. Si `servicio-identidad` cae y un admin desactivó una cuenta hace 2 minutos, ¿ese usuario puede seguir comprando?
- **Sí, durante la ventana máxima de vida del Access Token (15 minutos).** Es el *trade-off* explícito y asumido del patrón **Doble Token + validación stateless por JWKS (ADR 1 y ADR 4)**.
- Cuando un admin desactiva un usuario (`PATCH /v1/usuarios/{id}`), Identidad borra todos sus Refresh Tokens en MongoDB para impedir renovaciones, pero el Access Token `RS256` ya emitido sigue siendo criptográficamente válido hasta que expire (`exp`, máx. 15 min). A cambio, ganamos **desacoplamiento y alta disponibilidad**: Ventas no consulta a Identidad en cada compra y el negocio sigue vendiendo aunque Identidad caiga (como demostramos en el Bloque 3).

### 3. ¿Qué pasa si dos peticiones idénticas llegan al mismo milisegundo con la misma `Idempotency-Key`, o si alguien reutiliza una clave con otro cuerpo?
- En `servicio-ventas`, la tabla `idempotencia_pedidos` tiene restricción `UNIQUE(idempotency_key)` y guarda el **hash SHA-256 canónico** de los ítems ordenados (`calcularHashSha256` en `ConfirmarPedidoService`). Todo se guarda dentro de la **misma transacción ACID** que el pedido.
- **Reintento legítimo (misma clave + mismo cuerpo):** devuelve `200 OK` con el pedido original sin volver a descontar stock.
- **Carrera concurrente simultánea con misma clave:** la segunda transacción falla por `DataIntegrityViolationException` en el `UNIQUE`, se captura en `ConfirmarPedidoService`, se verifica el hash y se devuelve `200 OK` con el pedido original.
- **Misma clave + distinto cuerpo:** el hash SHA-256 no coincide → rechaza con `422 Unprocessable Entity` (`application/problem+json`).

### 4. Su Rate Limiter y su Caché HTTP están en memoria local del Gateway. ¿Qué ocurre si mañana necesitan escalar a 3 instancias del Gateway?
- Lo tenemos identificado como **limitación consciente del MVP** (ADR 5 y ADR 7): con 1 instancia de Gateway, `ConcurrentHashMap` en memoria evita introducir Redis (descartado para no sobreingenierizar).
- Si se escalara horizontalmente a *N* instancias detrás de un balanceador:
  - Con `RateLimitWebFilter` en memoria, el límite efectivo por IP se multiplicaría por *N* (o requeriría sticky sessions).
  - La evolución limpia sin cambiar contratos ni servicios internos sería reemplazar el mapa local del filtro por un almacén compartido (por ejemplo Redis con `INCR`/`EXPIRE` o Spring Cloud Gateway RedisRateLimiter) únicamente en la capa del Gateway.

### 5. ¿Cómo evitan que el Asistente de Compras con IA "alucine" códigos inexistentes, precios falsos o venda stock que no existe?
- El LLM (Gemini) **nunca tiene acceso de escritura** ni puede crear pedidos directamente.
- `AsistenteComprasService` le inyecta solo artículos activos con stock > 0 de PostgreSQL y exige una salida JSON estricta. Luego **valida y sanea** la respuesta contra PostgreSQL: descarta códigos inexistentes, limita cada cantidad al stock real disponible y **recalcula todos los precios unitarios, subtotales e importe estimado desde la base de datos** (jamás confía en números del LLM).
- Además, si la API falla, demora o no hay `AI_API_KEY`, activa un **fallback controlado** por palabras clave (`origen: "FALLBACK"`). Y cuando el usuario hace clic en confirmar la propuesta, el pedido pasa por el flujo normal de `POST /v1/pedidos` (JWT, bloqueo optimista e idempotencia).
