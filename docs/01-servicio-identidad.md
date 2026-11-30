# Guía de Estudio — Etapa 1: Servicio de Identidad (Node.js + Express + MongoDB)

Esta guía resume el diseño, la implementación y los fundamentos arquitectónicos del **Servicio de Identidad** del sistema **UCH-FyD (Ferretería Mayorista)** para su defensa en examen oral.

---

## 1. Rol en la Arquitectura y Restricciones

- **Rol SOA:** *Service Provider* responsable exclusivamente de la identidad, autenticación y gestión de estado de cuentas.
- **Restricción R1 (Identidad distribuida):** Implementado en **Node.js (Express)** con **MongoDB** como base de datos exclusiva, aislado en su propio contenedor dentro de la red `privada` de Docker Compose.
- **Aislamiento de datos:** El Servicio de Identidad **solo** accede a MongoDB (`uch_fyd_identidad`). Nunca accede a PostgreSQL (que es exclusivo del Servicio de Ventas, Restricción R3).
- **Exposición de red:** En la Etapa 1 el puerto `3001` se expone temporalmente en `docker-compose.yml` para pruebas directas. En la **Etapa 3** se eliminará el mapeo `ports` para que el **API Gateway (`8080`)** sea el único punto público (ADR 7).

---

## 2. Estructura Minimalista de Archivos

```text
servicio-identidad/
├── Dockerfile                    # Imagen node:20-alpine liviana
├── package.json                  # Solo 4 dependencias: express, mongoose, bcryptjs, jsonwebtoken
└── src/
    ├── index.js                  # Arranque: claves RSA -> MongoDB -> seed admin -> Express
    ├── seed.js                   # Crea admin@uchfyd.com / Admin123! activo si no existe
    ├── config/
    │   └── claves.js             # Generación RSA 2048 (RS256) con crypto nativo + exportación JWKS
    ├── middlewares/
    │   ├── requestId.js          # Propagación de X-Request-ID y log HTTP en JSON
    │   └── auth.js               # Validación local de JWT RS256 y control de rol (admin)
    ├── models/
    │   ├── Usuario.js            # Colección usuarios (rol, estado, passwordHash, toDto)
    │   └── RefreshToken.js       # Colección refresh_tokens con índice TTL automático
    ├── routes/
    │   ├── auth.routes.js        # /v1/auth/registro, login, refresh, logout
    │   └── usuarios.routes.js    # /v1/usuarios (GET) y /v1/usuarios/:id (PATCH)
    └── utils/
        ├── logger.js             # Logs estructurados en JSON con X-Request-ID
        └── problemas.js          # Errores RFC 9457 (application/problem+json)
```

---

## 3. Patrones Arquitectónicos Implementados

### 3.1 Doble Token + Firma Asimétrica RS256 + JWKS (ADR 1 y ADR 3)
- **Access Token (JWT `RS256`, 15 minutos):**
  - Firmado con la **clave privada RSA** que solo posee el Servicio de Identidad.
  - Contiene header `{ alg: "RS256", kid: "uch-fyd-rsa-..." }` y claims `{ sub, name, rol }`.
  - Al ser **asimétrico**, el API Gateway y el Servicio de Ventas solo necesitan la **clave pública** para verificarlo localmente, sin consultar a Identidad en cada petición.
- **JWKS (`GET /.well-known/jwks.json`):**
  - Publica la clave pública en formato estándar JWK Set (`kty`, `use`, `alg`, `kid`, `n`, `e`) con cabecera `Cache-Control: public, max-age=3600`.
  - Usa `crypto.generateKeyPairSync('rsa', { modulusLength: 2048 })` y `crypto.createPublicKey(...).export({ format: 'jwk' })` de Node.js nativo.
  - Las claves se guardan en el volumen `identidad_keys` (`/app/keys`) para no invalidar tokens vigentes al reiniciar el contenedor.
- **Refresh Token (7 días, persistido en MongoDB):**
  - Token opaco de 48 bytes aleatorios (`crypto.randomBytes(48).toString('hex')`).
  - Se guarda en la colección `refresh_tokens` con un **índice TTL** (`expireAfterSeconds: 0` sobre `expiraEn`) para limpieza automática.
  - Permite **revocación inmediata** en dos escenarios:
    1. `POST /v1/auth/logout` (elimina ese refresh token).
    2. `PATCH /v1/usuarios/{id}` con `estado: "inactivo"` (ejecuta `deleteMany({ usuarioId })` eliminando todas las sesiones del usuario).

### 3.2 Flujo de Alta Controlada (Mayorista)
1. Un nuevo cliente se registra en `POST /v1/auth/registro`. La cuenta se crea con `rol: "cliente"` y `estado: "inactivo"`.
2. Si intenta hacer `POST /v1/auth/login` mientras está inactivo, recibe `403 Forbidden`.
3. El administrador (creado automáticamente por `seed.js`) consulta `GET /v1/usuarios?estado=inactivo` y habilita la cuenta con `PATCH /v1/usuarios/{id}` (`{ "estado": "activo" }`).
4. Recién entonces el cliente puede iniciar sesión y operar.

### 3.3 Contratos Uniformes y Observabilidad (ADR 9)
- **Errores RFC 9457 (`application/problem+json`):** Todos los errores (400, 401, 403, 404, 409, 500) devuelven `type`, `title`, `status`, `detail`, `instance` y `requestId`.
- **Trazabilidad (`X-Request-ID`):** `requestIdMiddleware` lee el header entrante (o genera un UUID v4 si no viene), lo propaga en la cabecera de respuesta y lo incluye en cada línea de log JSON estructurado.

---

## 4. Endpoints Implementados (`/contratos/identidad-v1.yaml`)

| Método | Ruta | Acceso | Descripción |
| :--- | :--- | :--- | :--- |
| `GET` | `/health` | Público interno | Verifica estado del servicio y conexión a MongoDB. |
| `GET` | `/.well-known/jwks.json` | Público interno | Publica la clave pública RSA (`RS256`) con `Cache-Control`. |
| `POST` | `/v1/auth/registro` | Público | Registra usuario con rol `cliente` y estado `inactivo` (`201`). |
| `POST` | `/v1/auth/login` | Público | Valida credenciales y estado `activo`; emite Access (15m) + Refresh (7d). |
| `POST` | `/v1/auth/refresh` | Público (con refreshToken) | Valida refresh token en MongoDB y estado `activo`; emite nuevo Access Token. |
| `POST` | `/v1/auth/logout` | Autenticado (`Bearer`) | Revoca el refresh token en MongoDB y responde `204 No Content`. |
| `GET` | `/v1/usuarios` | Solo `admin` | Lista usuarios; admite filtro opcional `?estado=inactivo` o `activo`. |
| `PATCH` | `/v1/usuarios/{id}` | Solo `admin` | Activa/desactiva usuario; si desactiva, borra todos sus refresh tokens. |

---

## 5. Preguntas Típicas de Examen Oral (y Cómo Responderlas)

1. **¿Por qué usan RS256 (asimétrico) en lugar de HS256 (secreto compartido)?**
   Porque con `RS256` solo el Servicio de Identidad conoce la clave privada para firmar tokens, mientras que el Gateway y Ventas solo leen la clave pública por `/.well-known/jwks.json`. Si se compromete Ventas, nadie puede falsificar tokens; además permite rotar claves usando `kid` y desacoplar la validación cuando Identidad cae (Circuit Breaker + caché local de JWKS).
2. **Si el JWT es stateless, ¿cómo revocan una sesión cuando se desactiva un usuario?**
   Con el patrón de **Doble Token**: el Access Token dura solo 15 minutos, y el Refresh Token de 7 días sí tiene estado en MongoDB. Al desactivar una cuenta (`PATCH /v1/usuarios/{id}`), se ejecutan `RefreshToken.deleteMany({ usuarioId })`, impidiendo que el usuario renueve su sesión.
3. **¿Por qué no guardan los Refresh Tokens en Redis?**
   Para evitar sobreingeniería y respetar las decisiones de TP2/TP3: MongoDB ya forma parte del Servicio de Identidad (R1) y soporta índices TTL nativos para expiración automática sin agregar infraestructura innecesaria.
4. **¿Qué garantiza `X-Request-ID` en este servicio?**
   Permite correlacionar en los logs JSON una misma petición a través de Gateway, Identidad y Ventas, y devolver el mismo `requestId` dentro del cuerpo `application/problem+json` si ocurre un error.
