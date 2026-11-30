# Guía de Despliegue en la Nube — UCH-FyD (Ferretería Mayorista)

Esta guía explica paso a paso cómo desplegar exactamente la misma arquitectura de **UCH-FyD** en la nube para el examen final, **sin modificar ni romper** el entorno local de `docker-compose.yml`.

Se respetan intactas las restricciones y decisiones arquitectónicas del proyecto:
- **R1:** `servicio-identidad` (Node.js + Express) conectado exclusivamente a **MongoDB** (MongoDB Atlas).
- **R2:** Comunicación 100 % REST/JSON sobre HTTP(S).
- **R3:** `servicio-ventas` (Java 21 + Spring Boot) conectado exclusivamente a **PostgreSQL** gestionado (Neon / Supabase / Render PostgreSQL).
- **ADR 7:** El **API Gateway** sigue siendo el único punto de entrada público de la API; el Frontend solo habla con el Gateway.

---

## 1. Topología recomendada en la nube (plan gratuito / académico)

```mermaid
flowchart LR
    U["Navegador del Tribunal"] --> FE["Frontend SPA\n(Vercel - estático)"]
    FE -- "HTTPS REST/JSON\n(CORS + Bearer JWT)" --> GW["API Gateway\n(Render / Railway - Público)"]
    GW -- "Red privada interna\n/v1/auth/**, /v1/usuarios/**" --> ID["Servicio de Identidad\n(Render / Railway - Privado)"]
    GW -- "Red privada interna\n/v1/articulos/**, /v1/pedidos/**, /v1/asistente/**" --> VE["Servicio de Ventas + IA\n(Render / Railway - Privado)"]
    GW -. "GET /.well-known/jwks.json\n(Circuit Breaker + Caché)" .-> ID
    VE -. "GET /.well-known/jwks.json\n(Circuit Breaker + Caché)" .-> ID
    ID --> MONGO[("MongoDB Atlas\n(R1)")]
    VE --> PG[("PostgreSQL Gestionado\nNeon / Render (R3)")]
    VE -- "HTTPS" --> GEMINI["Google Gemini API\n(Asistente IA)"]
```

| Componente | Proveedor sugerido | Tipo de servicio | Acceso |
| :--- | :--- | :--- | :--- |
| **MongoDB (R1)** | **MongoDB Atlas** (tier gratuito `M0`) | Base gestionada | Solo desde `servicio-identidad` |
| **PostgreSQL (R3)** | **Neon** o **Render PostgreSQL** | Base gestionada | Solo desde `servicio-ventas` |
| **Servicio de Identidad** | **Railway** (privado) o **Render** (Private/Web Service) | Contenedor desde `./servicio-identidad/Dockerfile` | Interno (consumido por Gateway y Ventas) |
| **Servicio de Ventas** | **Railway** (privado) o **Render** (Private/Web Service) | Contenedor desde `./servicio-ventas/Dockerfile` | Interno (consumido por Gateway) |
| **API Gateway** | **Railway** o **Render** (Web Service) | Contenedor desde `./gateway/Dockerfile` | **Único punto público HTTPS** (ADR 7) |
| **Frontend SPA** | **Vercel** | Sitio estático (`./frontend`) | Público HTTPS |

> [!TIP]
> **¿Railway o Render?**
> - **Railway** ofrece red privada interna (`*.railway.internal`) directamente en sus proyectos sin necesidad de plan pago de Private Services, lo que replica casi 1:1 la red `privada` de Docker Compose.
> - **Render** tiene un plan gratuito muy simple para Web Services con Dockerfile; en el plan gratuito los servicios internos son Web Services con URL `https://*.onrender.com` (se aclara en la defensa que en producción se pasan a *Render Private Services* para cerrar el acceso externo, manteniendo la topología del ADR 7).

---

## 2. Paso 1 — Crear MongoDB en MongoDB Atlas (Restricción R1)

1. Crear una cuenta en [MongoDB Atlas](https://www.mongodb.com/atlas) y desplegar un cluster gratuito **M0**.
2. En **Database Access**, crear un usuario dedicado (ej. `uchfyd_identidad`) con contraseña fuerte y permisos `readWrite` sobre la base `uch_fyd_identidad`.
3. En **Network Access**, permitir el acceso desde la nube (`0.0.0.0/0` para pruebas académicas en Render/Railway, ya que sus IPs salientes son dinámicas).
4. En **Connect → Drivers (Node.js)** copiar la cadena de conexión:
   ```text
   mongodb+srv://uchfyd_identidad:<PASSWORD>@cluster0.xxxxx.mongodb.net/uch_fyd_identidad?retryWrites=true&w=majority
   ```
5. Guardar esta URL: será la variable **`MONGO_URI`** de `servicio-identidad`.

---

## 3. Paso 2 — Crear PostgreSQL gestionado (Restricción R3)

Opción A (**Neon**, recomendado por no vencer a los 30 días) u Opción B (**Render PostgreSQL** / **Supabase**):

1. Crear una base de datos llamada `uch_fyd_ventas`.
2. Obtener **host**, **puerto** (`5432`), **nombre de base**, **usuario** y **contraseña**.
3. Armar las tres variables JDBC para Spring Boot (`servicio-ventas`):
   - `SPRING_DATASOURCE_URL=jdbc:postgresql://<HOST>:5432/uch_fyd_ventas?sslmode=require`
   - `SPRING_DATASOURCE_USERNAME=<USUARIO>`
   - `SPRING_DATASOURCE_PASSWORD=<PASSWORD>`

> [!IMPORTANT]
> Spring Boot exige el prefijo `jdbc:postgresql://` (no `postgres://`). Si copiás una URL desde Neon o Render, convertila al formato JDBC y agregá `?sslmode=require` al final.

---

## 4. Paso 3 — Desplegar el Backend (Railway o Render)

Los 3 servicios backend ya tienen su propio `Dockerfile` multi-stage listo para producción dentro del mismo repositorio Git. Creá **3 servicios** apuntando al mismo repositorio y configurando el **Root Directory** de cada uno:

### 4.1 Servicio de Identidad (`servicio-identidad`)
- **Root Directory:** `servicio-identidad`
- **Dockerfile Path:** `Dockerfile`
- **Puerto interno:** `3001` (en Railway: sin dominio público; queda accesible en `http://servicio-identidad.railway.internal:3001`).
- **Variables de entorno:**

| Variable | Valor en la nube | Comentario |
| :--- | :--- | :--- |
| `PORT` | `3001` | Puerto que escucha Express (en Render Web Service usar el que inyecta la plataforma o `3001`). |
| `MONGO_URI` | `mongodb+srv://...` | Cadena de MongoDB Atlas (Paso 1). |
| `ADMIN_SEED_EMAIL` | `admin@uchfyd.com` | Correo del admin creado automáticamente si no existe. |
| `ADMIN_SEED_PASSWORD` | *(clave segura para la demo)* | Contraseña del admin inicial. |
| `KEYS_DIR` | `/app/keys` | Carpeta donde se guarda el par RSA (`private.pem`, `public.pem`, `kid.txt`). |

> [!WARNING]
> **Persistencia de claves RSA (`KEYS_DIR`):** Si la plataforma reinicia el contenedor con disco efímero, `servicio-identidad` generará un nuevo par RSA (`kid` nuevo). Para evitar que los Access Tokens emitidos antes del reinicio queden inválidos, adjuntar un **Volume** pequeño montado en `/app/keys` (Railway Volumes / Render Disk), o simplemente volver a iniciar sesión si ocurrió un reinicio en frío.

### 4.2 Servicio de Ventas + Asistente IA (`servicio-ventas`)
- **Root Directory:** `servicio-ventas`
- **Dockerfile Path:** `Dockerfile`
- **Puerto interno:** `8081` (en Railway: sin dominio público; accesible en `http://servicio-ventas.railway.internal:8081`).
- **Variables de entorno:**

| Variable | Valor en la nube | Comentario |
| :--- | :--- | :--- |
| `SERVER_PORT` | `8081` | Puerto HTTP de Spring Boot. |
| `SPRING_DATASOURCE_URL` | `jdbc:postgresql://<HOST>:5432/uch_fyd_ventas?sslmode=require` | Base PostgreSQL del Paso 2. |
| `SPRING_DATASOURCE_USERNAME` | `<USUARIO_PG>` | Usuario de PostgreSQL. |
| `SPRING_DATASOURCE_PASSWORD` | `<PASSWORD_PG>` | Contraseña de PostgreSQL. |
| `JWKS_URI` | `http://servicio-identidad.railway.internal:3001/.well-known/jwks.json` | *(En Render Free: `https://<identidad>.onrender.com/.well-known/jwks.json`)*. |
| `AI_API_KEY` | `<TU_GEMINI_API_KEY>` | Clave de Google AI Studio. Si se deja vacía, funciona el modo `FALLBACK`. |
| `AI_MODEL` | `gemini-2.5-flash` | Modelo configurado por defecto. |

### 4.3 API Gateway (`gateway`) — Único servicio público del backend
- **Root Directory:** `gateway`
- **Dockerfile Path:** `Dockerfile`
- **Dominio público:** **Sí** (ej. `https://uch-fyd-gateway.up.railway.app` o `https://uch-fyd-gateway.onrender.com`).
- **Variables de entorno:**

| Variable | Valor en la nube | Comentario |
| :--- | :--- | :--- |
| `IDENTIDAD_URL` | `http://servicio-identidad.railway.internal:3001` | URL interna de Identidad *(en Render Free: `https://<identidad>.onrender.com`)*. |
| `VENTAS_URL` | `http://servicio-ventas.railway.internal:8081` | URL interna de Ventas *(en Render Free: `https://<ventas>.onrender.com`)*. |
| `JWKS_URI` | `http://servicio-identidad.railway.internal:3001/.well-known/jwks.json` | Endpoint JWKS para validación local con Circuit Breaker. |
| `CORS_ORIGENES` | `https://uch-fyd-frontend.vercel.app` | **Obligatorio:** URL exacta de Vercel (sin barra final `/`). Si querés probar también desde local, separar por coma: `https://uch-fyd-frontend.vercel.app,http://localhost:3000`. |
| `RATE_LIMIT_PEDIDOS_MAX` | `20` | Límite configurable de `POST /v1/pedidos` por ventana. |
| `RATE_LIMIT_PEDIDOS_VENTANA` | `30` | Ventana en segundos del rate limit de pedidos. |

> [!NOTE]
> El Gateway escucha en el puerto `8080` (`server.port: 8080`). En Railway configurar el puerto objetivo del dominio público en `8080`. En Render, declarar la variable `PORT=8080` para que el proxy de Render enrute al puerto `8080` del contenedor.

---

## 5. Paso 4 — Desplegar el Frontend SPA en Vercel

Como el frontend es **HTML5 + CSS3 + JS Vanilla puro** (sin bundler ni `npm build`), el despliegue en Vercel toma menos de 2 minutos:

1. Antes de desplegar (o en una rama `deploy-nube` para no tocar tu entorno local), editar la única constante de URL en [frontend/api.js](file:///c:/Users/enzo/Desktop/Proyectos/arquitectura_final/frontend/api.js#L9):
   ```javascript
   // Local (Docker Compose):
   // const GATEWAY_URL = 'http://localhost:8088';

   // Nube (URL pública del API Gateway):
   const GATEWAY_URL = 'https://uch-fyd-gateway.up.railway.app';
   ```
2. En [Vercel](https://vercel.com), hacer clic en **Add New → Project** e importar el repositorio.
3. Configurar:
   - **Root Directory:** `frontend`
   - **Framework Preset:** `Other`
   - **Build Command:** *(vacío)*
   - **Output Directory:** `.`
4. Hacer clic en **Deploy**. Vercel asignará una URL HTTPS (ej. `https://uch-fyd-frontend.vercel.app`).
5. **Paso final indispensable:** volver a las variables de entorno del **API Gateway** (Paso 4.3) y actualizar `CORS_ORIGENES` con esa URL exacta de Vercel, luego reiniciar el Gateway.

---

## 6. Tabla comparativa: Docker Compose Local vs Nube

| Variable | Entorno Local (`docker-compose.yml`) | Entorno Nube (Railway/Render + Vercel) |
| :--- | :--- | :--- |
| `GATEWAY_URL` (`frontend/api.js`) | `http://localhost:8088` | `https://<gateway-publico>` |
| `CORS_ORIGENES` (Gateway) | `http://localhost:3000,http://127.0.0.1:3000` | `https://<frontend>.vercel.app` |
| `IDENTIDAD_URL` (Gateway) | `http://servicio-identidad:3001` | `http://servicio-identidad.railway.internal:3001` *(o URL Render)* |
| `VENTAS_URL` (Gateway) | `http://servicio-ventas:8081` | `http://servicio-ventas.railway.internal:8081` *(o URL Render)* |
| `JWKS_URI` (Gateway y Ventas) | `http://servicio-identidad:3001/.well-known/jwks.json` | `<IDENTIDAD_URL>/.well-known/jwks.json` |
| `MONGO_URI` (Identidad) | `mongodb://identidad_admin:...@mongo:27017/uch_fyd_identidad?authSource=admin` | `mongodb+srv://...@cluster0.mongodb.net/uch_fyd_identidad` |
| `SPRING_DATASOURCE_URL` (Ventas) | `jdbc:postgresql://postgres:5432/uch_fyd_ventas` | `jdbc:postgresql://<host>:5432/uch_fyd_ventas?sslmode=require` |
| `RATE_LIMIT_PEDIDOS_MAX` (Gateway) | `20` (por defecto) | `20` (o ajustar a `5` si querés mostrar `429` rápido) |
| `AI_API_KEY` (Ventas) | Desde `.env` local | Secret en Render/Railway (Google AI Studio) |

---

## 7. Verificación post-despliegue (antes de entrar al examen)

1. **Salud del Gateway:** abrir `https://<gateway-publico>/actuator/health` → debe responder `{"status":"UP"}`.
2. **Catálogo público y caché:** abrir `https://<gateway-publico>/v1/articulos` → debe listar los 11 artículos del seed y devolver `X-Cache: MISS` en la 1ª llamada y `X-Cache: HIT` en la 2ª.
3. **Frontend sin errores CORS:** abrir `https://<frontend>.vercel.app`, presionar `F12` → pestaña *Network* → comprobar que todas las llamadas van únicamente a `https://<gateway-publico>/v1/...` sin errores de CORS ni consola.
4. **Calentamiento (warm-up):** si usás el plan gratuito de Render (los servicios duermen tras 15 min sin tráfico), hacé un login y una consulta al catálogo **5 minutos antes de pasar a defender** para despertar los contenedores.
5. **Demo de caída de Identidad (`docker stop`):** la demostración con `scripts/demo-defensa.ps1` (incluyendo `docker stop uch-fyd-identidad` y lectura directa de `docker logs`) se corre en **Docker Compose local**, mientras que la instancia en la nube permite que el tribunal pruebe la app desde sus propios navegadores con HTTPS real.
