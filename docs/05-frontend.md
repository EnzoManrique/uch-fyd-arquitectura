# Guía de Estudio — Etapa 5: Frontend SPA Mínimo (HTML5 + CSS3 + JS Vanilla)

Guía didáctica para defender el diseño e implementación del **Frontend SPA** de **UCH-FyD (Ferretería Mayorista)** en examen oral.

---

## 1. Qué hace el módulo y archivos clave

El módulo `/frontend` implementa el **Service Consumer** de la arquitectura WOA/SOA: una aplicación web de página única (SPA) minimalista, **sin frameworks ni bundlers** (HTML5 + CSS3 + JavaScript Vanilla), servida por un contenedor liviano `nginx:alpine` en el puerto `3000` (`3000:80`, configurable con `FRONTEND_PORT`).

```text
frontend/
├── index.html   # Estructura semántica del Dashboard Dark Mode de 3 zonas + modal Auth
├── styles.css   # Paleta técnica oscura (#0F172A / #1E293B / #F59E0B / #22D3EE) y layout responsive
├── api.js       # ÚNICO archivo con fetch(): habla exclusivamente con el API Gateway (:8088)
├── app.js       # Manejo simple del DOM, estado en memoria/localStorage, carrito y vistas
├── assets/
│   └── productos/ # 6 SVGs Dark Mode por rubro (pvc, accesorio, valvula, griferia, termofusion, tanque)
├── nginx.conf   # Configuración Nginx en puerto 80 con fallback SPA (try_files)
└── Dockerfile   # Imagen final mínima basada en nginx:alpine (copia estáticos + assets/)
```

### Vistas y funcionalidades cubiertas
- **Barra lateral izquierda:** identidad visual `UCH-FyD Ferretería Mayorista`, navegación (`Catálogo`, `Mis Pedidos`, `Panel Admin` visible solo si `rol === "admin"`), estado de sesión y botones de Login / Registro / Logout.
- **Área central — Catálogo + Asistente IA:**
  - Bloque destacado superior **"Asistente de Compras IA"** (`POST /v1/asistente/recomendar`): consulta en lenguaje natural, presupuesto máximo opcional, explicación, badge de origen (`IA` o `FALLBACK`), ítems sugeridos y botón **"Cargar propuesta al pedido"** de 1 clic.
  - Debajo, **grilla de artículos** (`GET /v1/articulos`) con ilustración por rubro/URL (`object-fit: contain` + fallback `onerror`), buscador (`q`), paginación (`page`, `size`), indicador `X-Cache` del Gateway y badges de stock (verde `> 10`, ámbar `1..10`, rojo `0`).
- **Panel derecho fijo — Resumen del Pedido:** carrito persistido en `localStorage` con miniaturas por artículo, cantidades editables, cálculo de subtotal/total y botón **"Confirmar Pedido"** (`POST /v1/pedidos`).
- **Vista "Mis Pedidos":** historial paginado del usuario (`GET /v1/pedidos`) con líneas, importes y estado.
- **Vista "Panel Admin" (solo rol `admin`):**
  - Listado de usuarios inactivos (`GET /v1/usuarios?estado=inactivo`) con botón **"Activar"** (`PATCH /v1/usuarios/{id}`).
  - Formulario de alta (`POST /v1/articulos`) y edición de stock, precio y URL de imagen opcional (`PUT /v1/articulos/{codigo}`) seleccionando artículos existentes (ver `docs/07-imagenes-catalogo.md`).

---

## 2. Cómo se aplicaron los patrones y ADRs del proyecto

| Patrón / ADR | Cómo se ve en el código del Frontend |
| :--- | :--- |
| **ADR 7 — API Gateway único punto público** | `api.js` define `const GATEWAY_URL = 'http://localhost:8088';` y concentra el 100 % de los `fetch()`. En `docker-compose.yml`, `uch-fyd-frontend` solo pertenece a la red `publica` (no tiene visibilidad sobre la red `privada` de Identidad, Ventas, MongoDB ni PostgreSQL). |
| **CORS en el borde** | El Gateway (`CorsConfig.java` + `CORS_ORIGENES` en `docker-compose.yml`) permite `http://localhost:3000`, autoriza `Authorization`, `Content-Type`, `Idempotency-Key` y `X-Request-ID`, y expone `X-Request-ID`, `Retry-After` y `X-Cache` para que `api.js` pueda leerlos. |
| **ADR 1 — Doble Token (Access + Refresh)** | Al hacer login, `api.js` guarda `accessToken`, `refreshToken` y `usuario` en `localStorage`. Si una petición protegida recibe `401`, `intentarRefrescarToken()` llama una vez a `POST /v1/auth/refresh` y reintenta la petición. Al cerrar sesión, `POST /v1/auth/logout` revoca el Refresh Token en MongoDB y limpia `localStorage`. |
| **ADR 10 — Idempotencia en pedidos** | En `app.js` (`manejarConfirmarPedido`), cada intento de confirmación genera un UUID nuevo con `crypto.randomUUID()` y lo envía en la cabecera `Idempotency-Key` de `POST /v1/pedidos`. |
| **ADR 2 — Bloqueo optimista (0 % sobreventa)** | Ante `409 Conflict`, el panel del pedido muestra el `detail` de `Problem Details` ("Stock agotado") y recarga el catálogo. Además, al editar un artículo desde Panel Admin, se envía su `version` en el `PUT /v1/articulos/{codigo}` para control optimista explícito. |
| **ADR 9 — Errores uniformes (RFC 9457)** | `api.js` encapsula todo error HTTP en `ErrorApi`, leyendo `title`, `detail`, `status`, `instance` y `requestId` desde `application/problem+json`. Por ejemplo, un login con cuenta inactiva (`403`) muestra directamente el `detail` devuelto por Identidad. |
| **Degradación elegante (`429` / `503`)** | Cuando el Gateway responde `429 Too Many Requests` o `503 Service Unavailable`, `activarModoDegradado()` lee la cabecera `Retry-After`, mantiene el catálogo visible en modo lectura, deshabilita temporalmente **"Confirmar Pedido"** y muestra una cuenta regresiva hasta poder reintentar. |
| **Observabilidad (`X-Request-ID`)** | `api.js` captura la cabecera `X-Request-ID` en cada respuesta y `app.js` la muestra al confirmar un pedido y en notificaciones/errores, permitiendo correlacionar la acción del navegador con los logs JSON de Gateway, Identidad y Ventas. |

---

## 3. Flujo paso a paso de una petición real

### Ejemplo: Recomendación con Asistente IA y confirmación de pedido

1. **Navegación pública inicial:** El navegador carga `http://localhost:3000` (Nginx sirve `index.html`, `styles.css`, `api.js`, `app.js`). Al iniciar, `app.js` invoca `Api.listarArticulos()` → `GET http://localhost:8088/v1/articulos?page=0&size=12`. El Gateway aplica CORS, genera `X-Request-ID` y responde con `X-Cache: MISS` (o `HIT` en consultas siguientes dentro del TTL).
2. **Autenticación:** El cliente hace clic en **"Iniciar sesión"** → `Api.login()` ejecuta `POST http://localhost:8088/v1/auth/login`. El Gateway enruta hacia `servicio-identidad:3001`. Si la cuenta está inactiva devuelve `403 application/problem+json` y el modal muestra `detail`; si está activa devuelve `accessToken` (RS256, 15 min), `refreshToken` (7 días) y `usuario`.
3. **Asistente de Compras IA:** El cliente escribe su consulta y presiona **"Consultar"** → `Api.recomendarConIA()` envía `POST http://localhost:8088/v1/asistente/recomendar` con `Authorization: Bearer <accessToken>`. El Gateway valida el JWT localmente con JWKS en caché y deriva a `servicio-ventas:8081`. El frontend muestra la explicación, el badge `IA` o `FALLBACK` y los ítems validados contra PostgreSQL.
4. **Carga al pedido en 1 clic:** Al hacer clic en **"Cargar propuesta al pedido"**, `cargarPropuestaAlPedido()` agrega todos los artículos sugeridos al carrito local (sin reservar stock todavía).
5. **Confirmación de pedido:** Al presionar **"Confirmar Pedido"**:
   - `app.js` genera `Idempotency-Key` con `crypto.randomUUID()`.
   - `api.js` envía `POST http://localhost:8088/v1/pedidos` con `Authorization` e `Idempotency-Key`.
   - El navegador dispara primero un preflight `OPTIONS` que el Gateway responde `200` (porque `CorsWebFilter` corre antes que `JwtAuthWebFilter`).
   - El Gateway verifica rate limit y JWT, propaga `X-Request-ID` y enruta a `servicio-ventas:8081`.
   - Ventas ejecuta la transacción ACID con bloqueo optimista e idempotencia en PostgreSQL y responde `201 Created` con el `PedidoResponse`.
   - El frontend vacía el carrito, recarga el catálogo con el stock actualizado y muestra el **número de pedido** (`PED-2026-...`) junto al **`X-Request-ID`**.

---

## 4. Preguntas típicas de examen oral (con respuestas basadas en el código)

### 1. ¿Por qué el frontend tiene un único archivo `api.js` apuntando a `http://localhost:8088` y nunca llama a los puertos `3001` o `8081`?
Por el patrón **API Gateway como único punto público (ADR 7)**. En `docker-compose.yml`, `servicio-identidad` (`3001`) y `servicio-ventas` (`8081`) solo existen en la red `privada` sin puertos publicados al host, mientras que `uch-fyd-frontend` vive en la red `publica`. Centralizar todos los `fetch()` en `api.js` contra `GATEWAY_URL` garantiza que el navegador solo conozca un borde público, que todas las peticiones pasen por CORS, validación JWT, Rate Limiting y trazabilidad `X-Request-ID`, y que cambiar la URL del Gateway (por ejemplo al desplegar en la nube en Etapa 6) requiera editar una sola constante.

### 2. ¿Por qué se oculta "Panel Admin" en el frontend si el usuario no es `admin`, y eso alcanza para garantizar seguridad?
En `app.js` (`actualizarUISesion` y `cambiarVista`), ocultar el botón `#nav-admin` es **solo una mejora de experiencia de usuario (UX)**, jamás un control de seguridad real, porque cualquier persona puede modificar el DOM o `localStorage` en las DevTools. La seguridad real está del lado del servidor con **defensa en profundidad**: el API Gateway valida la firma RS256 del JWT (impidiendo falsificar el claim `rol`), y tanto `servicio-identidad` (`requerirRol('admin')` en `/v1/usuarios`) como `servicio-ventas` (`exigirAdmin()` en `POST/PUT /v1/articulos`) verifican explícitamente el rol `admin` antes de ejecutar la operación, respondiendo `403 Forbidden` si un `cliente` intenta llamarlos directamente.

### 3. ¿Qué sucede en el frontend si el Gateway aplica Rate Limiting (`429`) o un servicio responde `503`, y cómo interactúa esto con `Idempotency-Key`?
Cuando `api.js` recibe un `429` o `503`, lee la cabecera `Retry-After` (expuesta por `CorsConfig.java`) y lanza `ErrorApi` con `status` y `retryAfter`. En `app.js`, `activarModoDegradado()` muestra el banner superior con la cuenta regresiva en segundos, deshabilita temporalmente el botón **"Confirmar Pedido"** para evitar bombardear al servidor y **mantiene visible el catálogo en modo lectura**. Además, el carrito no se pierde (persiste en `localStorage`), y cuando termina la espera el cliente puede volver a confirmar generando una nueva `Idempotency-Key` con `crypto.randomUUID()` si fue un intento rechazado en el borde, mientras que ante errores de red tras haber llegado a Ventas el mecanismo de idempotencia del backend evita duplicar pedidos.
