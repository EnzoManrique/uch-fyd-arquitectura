# Guía de Estudio — Etapa 7: Soporte de Imágenes en el Catálogo

Guía didáctica para explicar y defender en el examen oral la incorporación de imágenes por rubro y URLs opcionales en el catálogo de **UCH-FyD (Ferretería Mayorista)** sin agregar dependencias ni servicios externos.

---

## 1. Qué se cambió y archivos clave

La funcionalidad se integró de extremo a extremo respetando la separación estricta de responsabilidades entre el **Service Provider** (`servicio-ventas`), el **Service Broker** (`gateway`), el **Service Consumer** (`frontend`) y el contrato OpenAPI (`contratos/ventas-v1.yaml`).

```text
contratos/
└── ventas-v1.yaml                        # Campo opcional imagenUrl en ArticuloRequest y ArticuloResponse

servicio-ventas/
└── src/main/java/com/uchfyd/ventas/
    ├── domain/Articulo.java              # Columna imagen_url (nullable, 500 chars) + asignarImagenSiVacia()
    ├── controller/dto/
    │   ├── ArticuloRequest.java          # Campo opcional imagenUrl (@Size max 500)
    │   └── ArticuloResponse.java         # Expone imagenUrl al cliente
    ├── service/MantenerArticuloService.java # Guarda imagenUrl e invalida CatalogoCache en POST y PUT
    └── config/DataSeeder.java            # Asigna /assets/productos/<rubro>.svg de forma idempotente

frontend/
├── assets/productos/                     # 6 ilustraciones SVG vectoriales Dark Mode por rubro
│   ├── pvc.svg                           # Caños PVC
│   ├── accesorio.svg                     # Codos, tes, cuplas, adhesivos y flexibles
│   ├── valvula.svg                       # Llaves de paso y flotantes
│   ├── griferia.svg                      # Canillas y surtidores
│   ├── termofusion.svg                   # Cañerías y accesorios PPR termofusión
│   └── tanque.svg                        # Tanques de agua y bombas
├── index.html                            # Campo opcional "URL de imagen" en formulario Admin
├── styles.css                            # Contenedor fijo (object-fit: contain) en cards y miniaturas en carrito
├── api.js                                # Envía imagenUrl en crearArticulo() y actualizarArticulo()
├── app.js                                # Renderizado de imágenes, miniaturas y fallback onerror por rubro
└── Dockerfile                            # COPY assets/ /usr/share/nginx/html/assets/
```

---

## 2. Decisiones de Arquitectura y Patrones Aplicados

### 2.1 ¿Por qué SVGs locales en lugar de un servidor de archivos externo (S3 / MinIO / CDN)?
- **Sin sobreingeniería (regla de diseño del proyecto):** el MVP busca demostrar los patrones de la materia (WOA/REST, JWKS, Circuit Breaker, Cache-Aside, Bloqueo Optimista, Idempotencia). Levantar un servicio adicional de almacenamiento de objetos (como MinIO o Amazon S3) sumaría un nuevo contenedor, credenciales, CORS adicional y un nuevo punto único de falla sin aportar valor arquitectónico al dominio evaluado.
- **Rendimiento y coherencia visual:** los 6 archivos SVG pesan menos de 2 KB cada uno, escalan con nitidez perfecta en cualquier resolución (`object-fit: contain`), usan exactamente la paleta Dark Mode del dashboard (`#0F172A`, `#1E293B`, `#334155`, `#F59E0B`, `#22D3EE`) y los sirve directamente el mismo Nginx liviano del frontend (`uch-fyd-frontend`).
- **Extensibilidad real:** al guardar `imagenUrl` como `String` en PostgreSQL, el modelo queda listo para aceptar rutas relativas (`/assets/productos/...`) o URLs absolutas (`https://...`) cargadas desde el Panel Admin sin cambiar el esquema ni el contrato si en el futuro se migra a un CDN o bucket externo.

### 2.2 Cómo se resuelve el fallback si una imagen falla o viene vacía
La resiliencia visual se implementa en **dos niveles**:
1. **Nivel Backend (`DataSeeder` idempotente):** en cada arranque de `servicio-ventas`, Hibernate crea la columna `imagen_url` (`ddl-auto: update`) sin alterar datos ni pedidos existentes. `DataSeeder` recorre el catálogo y, únicamente cuando `imagenUrl` es `null` o vacía, asigna el SVG correspondiente al rubro (`imagenPorRubro()`). Nunca sobrescribe una URL personalizada por el admin ni modifica stock o precios.
2. **Nivel Frontend (`app.js` + `onerror`):**
   - `resolverImagenArticulo(art)` calcula siempre tanto `src` (la `imagenUrl` recibida o, si falta, el SVG del rubro) como `fallback` (`obtenerImagenPorRubro(categoria, codigo)`).
   - En cada `<img>` (tanto en las tarjetas del catálogo como en las miniaturas del Resumen del Pedido) se adjunta:
     ```html
     onerror="this.onerror=null; this.src='/assets/productos/<rubro>.svg';"
     ```
   - Si el administrador cargó una URL externa rota, caída o bloqueada, el navegador dispara `onerror`, anula el manejador (`this.onerror=null` para evitar bucles infinitos) y reemplaza instantáneamente la fuente por el SVG local del rubro. El usuario **nunca ve un ícono de imagen rota**.

### 2.3 Impacto en Caché (ADR 5) y Contratos OpenAPI (ADR 9)
- **Doble nivel de caché e invalidación inmediata:** el catálogo tiene caché HTTP en el API Gateway (`CacheHttpWebFilter`, TTL 15 s) y caché Cache-Aside en memoria en Ventas (`CatalogoCache`, TTL 15 s).
  - Cuando un administrador ejecuta `POST /v1/articulos` o `PUT /v1/articulos/{id}` para crear un artículo o cambiar su `imagenUrl`, `MantenerArticuloService` ejecuta `catalogoCache.invalidarTodo()` tras `saveAndFlush()`, y el API Gateway intercepta cualquier método de escritura sobre `/v1/articulos/**` ejecutando `cache.clear()` en `CacheHttpWebFilter`.
  - Así, la siguiente consulta `GET /v1/articulos` obtiene un `X-Cache: MISS`, lee el valor fresco desde PostgreSQL y refleja la nueva imagen al instante.
- **Evolución retrocompatible del contrato `/v1` (sin breaking changes):** `imagenUrl` se agregó como propiedad **opcional y nullable** en `ArticuloRequest` y `ArticuloResponse` de `contratos/ventas-v1.yaml` (no figura en `required`).
  - Los clientes existentes que envían `PUT /v1/articulos/{id}` sin `imagenUrl` (por ejemplo `scripts/demo-defensa.ps1` al restaurar stock) siguen funcionando exactamente igual: al llegar `imagenUrl == null`, `MantenerArticuloService.actualizar()` conserva la `imagenUrl` actual del artículo sin borrarla.
  - Si un admin limpia explícitamente el campo en el formulario del Panel Admin, se envía cadena vacía `""`, que el backend normaliza a `null` para volver al SVG por rubro.

---

## 3. Flujo paso a paso de una petición real

### Caso: Un administrador actualiza la imagen de un caño PVC desde el Panel Admin
1. **Edición en el Frontend:** el administrador abre **Panel Admin**, hace clic en **Editar** sobre `PVC-110-4M`. `cargarArticuloEnFormulario()` precarga el formulario, incluyendo `#art-imagen-url` con `/assets/productos/pvc.svg` y el campo oculto `version`.
2. **Envío al API Gateway:** el admin pega una URL externa (por ejemplo `https://ejemplo.invalid/foto.jpg`) y pulsa **Guardar cambios**. `api.js` dispara `PUT http://localhost:8088/v1/articulos/PVC-110-4M` con `Authorization: Bearer <JWT>` y `imagenUrl` en el cuerpo JSON.
3. **Borde y seguridad:** el Gateway valida el JWT RS256 contra su caché JWKS, propaga `X-Request-ID` y enruta la escritura a `servicio-ventas:8081`. Al finalizar la respuesta, `CacheHttpWebFilter` limpia la caché HTTP del catálogo.
4. **Persistencia e invalidación en Ventas:** `ArticuloController` verifica el rol `admin`; `MantenerArticuloService.actualizar()` valida la versión optimista, actualiza `imagen_url` en PostgreSQL (`saveAndFlush`) e invoca `catalogoCache.invalidarTodo()`.
5. **Renderizado y fallback en el navegador:** el usuario vuelve a **Catálogo** (`GET /v1/articulos` -> `X-Cache: MISS`). La tarjeta de `PVC-110-4M` intenta cargar `https://ejemplo.invalid/foto.jpg`; al fallar la descarga externa, `onerror` actúa automáticamente y muestra `/assets/productos/pvc.svg` dentro del contenedor fijo de `120px` con `object-fit: contain`. Al pulsar **+ Añadir**, el Resumen del Pedido muestra la miniatura de `44x44px` con la misma lógica de fallback.

---

## 4. Preguntas típicas de examen oral (con respuestas concretas)

### 1. ¿Este cambio rompió la versión `/v1` del contrato OpenAPI o obligó a crear `/v2`?
**No.** En APIs REST/OpenAPI, agregar un campo **opcional** (`nullable: true`, fuera de `required`) tanto en `ArticuloRequest` como en `ArticuloResponse` es un cambio **retrocompatible** (*backward-compatible*). Los consumidores existentes que no envían `imagenUrl` (como nuestro propio script `demo-defensa.ps1` al ajustar stock) siguen operando sin errores, y en `MantenerArticuloService.actualizar()` tratamos `imagenUrl == null` preservando el valor vigente para evitar borrados accidentales. Solo sería necesario versionar a `/v2` ante un *breaking change* (renombrar/eliminar campos o volver obligatorio uno nuevo).

### 2. Si el catálogo está cacheado en dos lugares (Gateway y Ventas), ¿por qué el usuario ve la nueva imagen inmediatamente después de editarla en el Panel Admin?
Porque ambos niveles de caché tienen **invalidación explícita en escrituras**, no solo expiración por TTL (15 s). En `servicio-ventas`, `MantenerArticuloService` llama a `catalogoCache.invalidarTodo()` inmediatamente después de persistir en PostgreSQL en `crear()` y `actualizar()`. En el API Gateway, `CacheHttpWebFilter` detecta cualquier petición distinta de `GET`/`OPTIONS`/`HEAD` sobre `/v1/articulos/**` y ejecuta `cache.clear()` al completarse. Así, el siguiente `GET /v1/articulos` provoca un `MISS` controlado y trae el artículo actualizado.

### 3. ¿Por qué decidieron usar SVGs locales en Nginx en lugar de subir imágenes a PostgreSQL (BLOB) o agregar un servidor de archivos externo?
Guardar binarios (BLOBs) en PostgreSQL infla la base relacional, degrada las consultas del catálogo y encarece la serialización JSON/caché en memoria; por otro lado, agregar un servidor de objetos externo (MinIO/S3) introduciría complejidad operativa innecesaria para un MVP académico. Servir 6 SVGs vectoriales livianos desde el mismo contenedor Nginx del frontend y guardar únicamente la referencia `imagen_url` (VARCHAR 500) en PostgreSQL mantiene la base liviana, cumple la regla de simplicidad, garantiza carga instantánea sin dependencias de internet y deja la arquitectura preparada para apuntar a URLs externas (con fallback `onerror` al SVG del rubro si una URL externa falla).
