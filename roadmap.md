# Roadmap de Implementación — UCH-FyD MVP

## Etapa 0: Cimientos, Estructura y Contratos (Contract-First)
- [x] Crear estructura de carpetas del monorepo (`/gateway`, `/servicio-identidad`, `/servicio-ventas`, `/frontend`, `/contratos`).
- [x] Definir contratos OpenAPI 3 (`/contratos/identidad-v1.yaml` y `/contratos/ventas-v1.yaml`).
- [x] Crear `docker-compose.yml` base con redes (`publica` y `privada`), PostgreSQL y MongoDB.
- **Verificación:** `docker compose up -d postgres mongo` levanta ambas bases sanas.

## Etapa 1: Servicio de Identidad (Node.js + MongoDB — R1)
- [x] Generar par de claves RSA (`RS256`) con `kid` y exponer `GET /.well-known/jwks.json`.
- [x] Implementar `POST /v1/auth/registro` (crea usuario inactivo), `POST /v1/auth/login` (emite Access 15m + Refresh 7d), `POST /v1/auth/refresh` y `POST /v1/auth/logout`.
- [x] Implementar endpoints de admin: `GET /v1/usuarios?estado=inactivo` y `PATCH /v1/usuarios/{id}` (activar/desactivar + borrar refresh tokens).
- [x] Seed inicial: crear 1 usuario `admin` activo por defecto al iniciar.
- **Verificación:** Registrar usuario, activarlo como admin, hacer login y validar que `/.well-known/jwks.json` devuelve la clave pública.

## Etapa 2: Servicio de Ventas (Java 21 + Spring Boot + PostgreSQL — R3) ✅ COMPLETADA
- [x] Configurar Spring Boot con capas estrictas (`controller`, `service`, `domain`, `repository`), `GlobalExceptionHandler` con RFC 9457 (`application/problem+json`) y filtro de `X-Request-ID`.
- [x] Implementar validación local de JWT usando JWKS + **Resilience4j Circuit Breaker** + caché local de clave pública.
- [x] Implementar Catálogo (`/v1/articulos`) con paginación, roles (`admin` para crear/editar) y **Cache-Aside** en memoria.
- [x] Seed inicial de ferretería mayorista (caños PVC, codos, surtidores, llaves de paso, cañerías).
- [x] Implementar Pedidos (`POST /v1/pedidos`, `GET /v1/pedidos`, `GET /v1/pedidos/{numero}`) con **Bloqueo Optimista** (`@Version` + 1 reintento) e **Idempotency-Key** (`UNIQUE` + hash de body).
- **Verificación:** Test de concurrencia (0% sobreventa) y test de reintento con misma `Idempotency-Key` (un solo pedido).

## Etapa 3: API Gateway (Java 21 + Spring Cloud Gateway) ✅ COMPLETADA
- [x] Configurar ruteo hacia `servicio-identidad` y `servicio-ventas` por DNS interno de Docker.
- [x] Agregar filtro de validación JWT en el borde (JWKS + Circuit Breaker).
- [x] Configurar Rate Limiting (`429/503` + `Retry-After`), caché HTTP para `GET /v1/articulos`, CORS y generación de `X-Request-ID`.
- **Verificación:** Solo el Gateway queda expuesto al exterior (contenedor `8080`, publicado en el host como `8088` vía `GATEWAY_PORT` porque el `8080` local lo usa Oracle); Identidad y Ventas no son accesibles directamente desde el host.

## Etapa 4: Asistente de Compras con IA (Ferretería Mayorista) ✅ COMPLETADA
- [x] Implementar `POST /v1/asistente/recomendar` en el Servicio de Ventas conectando con API de LLM (ej. Gemini API vía variable de entorno `AI_API_KEY`).
- [x] Diseñar prompt estricto para devolver JSON con `{ "explicacion": "...", "itemsSugeridos": [{ "codigoArticulo": "...", "cantidad": 1 }] }` usando solo stock existente del catálogo.
- [x] Fallback controlado: si la API de IA falla o no hay clave configurada, devolver búsqueda básica por palabras clave sin romper el sistema.
- **Verificación:** Consultar en lenguaje natural por materiales de plomería/PVC y recibir una propuesta válida de artículos reales del catálogo.

## Etapa 5: Frontend Mínimo (HTML + CSS + JS Vanilla mínimo) ✅ COMPLETADA
- [x] Crear vistas simples y responsive servidas por Nginx en Docker:
  - Login y Registro.
  - Panel Admin: activar usuarios inactivos + alta/edición de artículos.
  - Catálogo + Carrito simple + botón "Confirmar Pedido" (genera `Idempotency-Key` con `crypto.randomUUID()`).
  - Caja de "Asistente IA" para pedir recomendaciones y cargarlas al pedido con 1 clic.
- **Verificación:** Flujo completo de punta a punta desde el navegador (`http://localhost:3000`) hablando únicamente con el API Gateway (`http://localhost:8088`) sin errores de CORS ni de consola.

## Etapa 6: Pruebas para la Defensa y Despliegue en la Nube ✅ COMPLETADA
- [x] Script de demostración para el final (`scripts/demo-defensa.ps1`, 5 bloques en verde + `RATE_LIMIT_PEDIDOS_MAX` configurable en Gateway y `docker-compose.yml`):
  1. Concurrencia masiva sobre un caño (`PVC-40-3M`) con stock=5 (exactamente 5 exitosos `201`, 10 `409`, stock final `0`).
  2. Idempotencia en pedidos (`201` -> `200` con mismo número y un único descuento de stock).
  3. Caída de `servicio-identidad` (`docker stop`) mientras un cliente con JWT vigente sigue comprando (`201`, Circuit Breaker + caché JWKS en acción) y recuperación a `healthy`.
  4. Trazabilidad de un pedido buscando su `X-Request-ID` en los logs JSON de Gateway y Ventas.
  5. Asistente de Compras con IA (`POST /v1/asistente/recomendar`) y restauración automática de stock para repetibilidad.
- [x] Preparar archivos de despliegue en la nube (`docs/despliegue-nube.md` para Vercel + Railway/Render + MongoDB Atlas + PostgreSQL gestionado) y guion de defensa oral de 5 minutos (`docs/06-defensa-y-despliegue.md`).

## Etapa 7: Soporte de Imágenes en el Catálogo (SVGs por Rubro + URL Opcional) ✅ COMPLETADA
- [x] Agregar campo opcional `imagenUrl` en `Articulo`, DTOs (`ArticuloRequest`/`ArticuloResponse`) y contrato OpenAPI (`/contratos/ventas-v1.yaml`), manteniendo retrocompatibilidad con clientes `/v1`.
- [x] Poblar rutas locales `/assets/productos/*.svg` por rubro de forma idempotente en `DataSeeder` (sin borrar pedidos ni modificar stock) y mantener invalidación de caché en `POST`/`PUT /v1/articulos`.
- [x] Crear 6 ilustraciones SVG Dark Mode en `/frontend/assets/productos/` (`pvc.svg`, `accesorio.svg`, `valvula.svg`, `griferia.svg`, `termofusion.svg`, `tanque.svg`), mostrarlas en tarjetas del catálogo y miniaturas del carrito con fallback `onerror`, y sumar el campo opcional "URL de imagen" en Panel Admin.
- [x] Documentar diseño, fallback, caché y preguntas de defensa oral en `docs/07-imagenes-catalogo.md`.
