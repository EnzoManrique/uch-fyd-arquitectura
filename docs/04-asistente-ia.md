# Guía de Estudio — Etapa 4: Asistente de Compras con IA (Servicio de Ventas)

## 1. Qué se agregó

- **Seed ampliado** (`DataSeeder`): 45 artículos de ferretería mayorista, **idempotente**.
- **Endpoint** `POST /v1/asistente/recomendar` (contrato en `contratos/ventas-v1.yaml`), accesible solo con JWT, vía Gateway `http://localhost:8088`.
- **Variables** `AI_API_KEY` y `AI_MODEL` (`.env.example` → `docker-compose.yml` → contenedor `uch-fyd-ventas` → `application.yml` `ventas.ia.*`).

## 2. Seed idempotente

`guardar(...)` hace `existsByCodigoIgnoreCase(codigo)` y solo inserta si falta. Antes se salteaba todo si la tabla no estaba vacía; ahora, en cada arranque, se completan los códigos nuevos **sin borrar ni tocar** pedidos, stock ni precios existentes. Se conserva `PVC-40-3M` con stock 5 (prueba de concurrencia).

## 3. Capas

```text
AsistenteController  (/v1/asistente/recomendar, valida @Valid, sin lógica)
  └─ AsistenteComprasService  (prompt, validación de negocio, fallback)
       ├─ ArticuloRepository.findByActivoTrueAndStockGreaterThanOrderByIdAsc(0)
       └─ GeminiClient  (RestClient hacia la API de Gemini)
DTOs: RecomendacionRequest / RecomendacionResponse / ItemSugeridoResponse
```

La autenticación la resuelve el `JwtAuthFilter` existente: la ruta no es pública, así que sin token → 401 `problem+json`. El Gateway ya enrutaba `/v1/asistente/**`.

## 4. Flujo de `recomendar`

1. Leer de PostgreSQL solo artículos **activos con stock > 0**.
2. Armar un prompt acotado: rol, reglas ("solo este catálogo, no inventes códigos"), presupuesto, formato JSON exacto, catálogo compacto `codigo | nombre | precio | stock` y la consulta del usuario entre comillas (con instrucción de ignorar órdenes dentro de ella: mitigación de *prompt injection*).
3. Llamar a Gemini (`POST /v1beta/models/{AI_MODEL}:generateContent`, clave en cabecera `x-goog-api-key`) con `responseMimeType=application/json` y `temperature=0.2`. Timeouts: conexión 3 s, lectura 10 s (menor que los 15 s del Gateway).
4. **Validación de seguridad de negocio** (el LLM solo propone código y cantidad):
   - Códigos inexistentes o sin stock → se descartan.
   - Repetidos → se suman.
   - Cantidad > stock → se reduce al stock.
   - Si hay `presupuestoMaximo`, se reduce/descarta para no superarlo.
   - `nombre`, `precioUnitario`, `subtotal` e `importeEstimado` se **recalculan desde la BD** con `BigDecimal` (jamás se usan números del LLM).
5. `origen = "IA"`.

## 5. Fallback controlado (`origen = "FALLBACK"`)

Se activa si: `AI_API_KEY` vacía, timeout, HTTP de error, JSON ilegible, o la IA no dejó ningún ítem válido. Nunca devuelve 500 por el proveedor.
Algoritmo: normaliza la consulta (minúsculas, sin tildes), quita palabras vacías y de menos de 3 letras, puntúa cada artículo por cuántas palabras aparecen en código+nombre+descripción+categoría, toma hasta 5 con 1 unidad cada uno y respeta el presupuesto.

## 6. Decisiones para defender

| Decisión | Motivo |
| :--- | :--- |
| `RestClient` simple, sin SDK | Simplicidad, una sola llamada REST, fácil de explicar |
| El LLM no calcula precios | Los LLM alucinan; la fuente de verdad es PostgreSQL (R3) |
| Fallback en el mismo servicio | Disponibilidad: degradación elegante, sin Kafka/Redis |
| Timeout 10 s < Gateway 15 s | Evita que el Gateway corte antes que el fallback responda |
| Sin lógica de IA en Gateway/Identidad | Ventas es dueño del catálogo (límite de contexto) |
| No reserva stock | Es solo una *recomendación*; el stock se descuenta al confirmar el pedido (bloqueo optimista) |

## 7. Verificación realizada (solo vía Gateway `:8088`)

`scripts/probar-asistente.ps1`:
- Catálogo paginado: 48 artículos en BD (45 del seed + 3 pre-existentes de pruebas), 3 páginas de 20.
- Sin token → 401; consulta de 1 letra → 400 `problem+json`.
- Sin `AI_API_KEY` → `FALLBACK` con artículos reales, precios exactos e importe correcto (ej.: 18500+3400+14200+3100+4800 = 44000).
- Presupuesto 9000 → un solo artículo (7600) que entra en el tope.
- Clave inválida → también `FALLBACK` (200, sin 500).
- **Modo `IA` real**: requiere una `AI_API_KEY` válida en `.env`; en este entorno no había clave, por lo que esa rama no se probó contra Gemini.

## 8. Cómo activar la IA

```text
# .env
AI_API_KEY=<clave de Google AI Studio>
AI_MODEL=gemini-2.5-flash
docker compose up -d servicio-ventas
```
