/**
 * Cliente HTTP único del Frontend SPA — UCH-FyD (Ferretería Mayorista).
 *
 * REGLA DE ARQUITECTURA (ADR 7):
 * Este es el ÚNICO archivo que realiza llamadas fetch(), y SIEMPRE contra el API Gateway.
 * El frontend jamás se comunica directamente con servicio-identidad ni con servicio-ventas.
 */

const GATEWAY_URL = 'https://uch-fyd-gateway.onrender.com';
const CLAVE_SESION = 'uch_fyd_sesion_v1';

/**
 * Error normalizado a partir del formato RFC 9457 (application/problem+json)
 * devuelto por el API Gateway y los servicios internos.
 */
class ErrorApi extends Error {
  constructor({ status, title, detail, type, instance, requestId, retryAfter }) {
    super(detail || title || `Error HTTP ${status}`);
    this.name = 'ErrorApi';
    this.status = status;
    this.title = title || 'Error en la operación';
    this.detail = detail || this.message;
    this.type = type || '';
    this.instance = instance || '';
    this.requestId = requestId || '';
    this.retryAfter = retryAfter || null;
  }
}

const Api = (() => {
  /* ------------------------------------------------------------------------
   * Gestión de sesión en localStorage (Access Token + Refresh Token + Usuario)
   * ------------------------------------------------------------------------ */

  function obtenerSesion() {
    try {
      const crudo = localStorage.getItem(CLAVE_SESION);
      return crudo ? JSON.parse(crudo) : null;
    } catch {
      return null;
    }
  }

  function guardarSesion(datosAuth) {
    const sesion = {
      accessToken: datosAuth.accessToken,
      refreshToken: datosAuth.refreshToken,
      usuario: datosAuth.usuario,
    };
    localStorage.setItem(CLAVE_SESION, JSON.stringify(sesion));
    return sesion;
  }

  function limpiarSesion() {
    localStorage.removeItem(CLAVE_SESION);
  }

  /* ------------------------------------------------------------------------
   * Núcleo de peticiones HTTP hacia el API Gateway
   * ------------------------------------------------------------------------ */

  async function intentarRefrescarToken() {
    const sesion = obtenerSesion();
    if (!sesion || !sesion.refreshToken) {
      return false;
    }

    try {
      const res = await fetch(`${GATEWAY_URL}/v1/auth/refresh`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ refreshToken: sesion.refreshToken }),
      });

      if (!res.ok) {
        limpiarSesion();
        window.dispatchEvent(new CustomEvent('uchfyd:sesion-expirada'));
        return false;
      }

      const data = await res.json();
      guardarSesion(data);
      return true;
    } catch {
      return false;
    }
  }

  /**
   * Ejecuta una petición contra el API Gateway.
   * - Adjunta Authorization: Bearer <accessToken> si requiereAuth es true.
   * - Lee X-Request-ID y Retry-After expuestos por CORS del Gateway.
   * - Parsea errores RFC 9457 (application/problem+json).
   * - Ante 401 con Refresh Token disponible, intenta renovar 1 vez automáticamente.
   */
  async function peticion(ruta, opciones = {}, yaReintento = false) {
    const {
      method = 'GET',
      body = undefined,
      requiereAuth = false,
      headersExtra = {},
    } = opciones;

    const headers = { ...headersExtra };

    if (body !== undefined) {
      headers['Content-Type'] = 'application/json';
    }

    if (requiereAuth) {
      const sesion = obtenerSesion();
      if (sesion && sesion.accessToken) {
        headers['Authorization'] = `Bearer ${sesion.accessToken}`;
      }
    }

    let respuesta;
    try {
      respuesta = await fetch(`${GATEWAY_URL}${ruta}`, {
        method,
        headers,
        body: body !== undefined ? JSON.stringify(body) : undefined,
      });
    } catch {
      throw new ErrorApi({
        status: 503,
        title: 'Sin conexión con el API Gateway',
        detail: `No se pudo contactar al API Gateway en ${GATEWAY_URL}. Verificá que Docker esté levantado.`,
        retryAfter: 10,
      });
    }

    // Renovación transparente de Access Token (Doble Token - ADR 1)
    if (respuesta.status === 401 && requiereAuth && !yaReintento && ruta !== '/v1/auth/logout') {
      const renovado = await intentarRefrescarToken();
      if (renovado) {
        return peticion(ruta, opciones, true);
      }
    }

    const requestId = respuesta.headers.get('X-Request-ID') || '';
    const cacheStatus = respuesta.headers.get('X-Cache') || '';
    const retryAfterRaw = respuesta.headers.get('Retry-After');
    const retryAfter = retryAfterRaw ? parseInt(retryAfterRaw, 10) : null;

    if (respuesta.status === 204) {
      return { data: null, status: 204, requestId, cacheStatus };
    }

    const texto = await respuesta.text();
    let cuerpo = null;
    try {
      cuerpo = texto ? JSON.parse(texto) : null;
    } catch {
      cuerpo = null;
    }

    if (!respuesta.ok) {
      const problema = cuerpo && typeof cuerpo === 'object' ? cuerpo : {};
      throw new ErrorApi({
        status: problema.status || respuesta.status,
        title: problema.title || `Error HTTP ${respuesta.status}`,
        detail: problema.detail || 'No se pudo completar la operación solicitada.',
        type: problema.type || '',
        instance: problema.instance || ruta,
        requestId: problema.requestId || requestId,
        retryAfter: Number.isFinite(retryAfter) ? retryAfter : null,
      });
    }

    return { data: cuerpo, status: respuesta.status, requestId, cacheStatus };
  }

  /* ------------------------------------------------------------------------
   * Endpoints del contrato v1 (Identidad + Ventas + Asistente IA vía Gateway)
   * ------------------------------------------------------------------------ */

  return {
    GATEWAY_URL,
    ErrorApi,
    obtenerSesion,
    guardarSesion,
    limpiarSesion,

    // --- Autenticación (/v1/auth/**) ---
    registrar({ nombre, email, password }) {
      return peticion('/v1/auth/registro', {
        method: 'POST',
        body: { nombre, email, password },
      });
    },

    async login({ email, password }) {
      const res = await peticion('/v1/auth/login', {
        method: 'POST',
        body: { email, password },
      });
      guardarSesion(res.data);
      return res;
    },

    async logout() {
      const sesion = obtenerSesion();
      try {
        if (sesion && sesion.refreshToken) {
          await peticion('/v1/auth/logout', {
            method: 'POST',
            requiereAuth: true,
            body: { refreshToken: sesion.refreshToken },
          });
        }
      } finally {
        // Siempre limpiamos la sesión local incluso si el token ya venció
        limpiarSesion();
      }
    },

    // --- Catálogo (/v1/articulos/**) ---
    listarArticulos({ page = 0, size = 12, q = '', categoria = '' } = {}) {
      const params = new URLSearchParams({
        page: String(page),
        size: String(size),
      });
      if (q && q.trim()) params.set('q', q.trim());
      if (categoria && categoria.trim()) params.set('categoria', categoria.trim());
      return peticion(`/v1/articulos?${params.toString()}`);
    },

    crearArticulo(articulo) {
      return peticion('/v1/articulos', {
        method: 'POST',
        requiereAuth: true,
        body: {
          codigo: articulo.codigo,
          nombre: articulo.nombre,
          categoria: articulo.categoria,
          descripcion: articulo.descripcion ?? '',
          precioUnitario: Number(articulo.precioUnitario),
          stock: Number(articulo.stock),
          activo: articulo.activo !== false,
          imagenUrl: articulo.imagenUrl ? String(articulo.imagenUrl).trim() : null,
        },
      });
    },

    actualizarArticulo(codigo, articulo) {
      const body = {
        codigo: articulo.codigo,
        nombre: articulo.nombre,
        categoria: articulo.categoria,
        descripcion: articulo.descripcion ?? '',
        precioUnitario: Number(articulo.precioUnitario),
        stock: Number(articulo.stock),
        activo: articulo.activo !== false,
        // Cadena vacía ("") permite limpiar una URL externa y volver al SVG por rubro
        imagenUrl: articulo.imagenUrl !== undefined && articulo.imagenUrl !== null
          ? String(articulo.imagenUrl).trim()
          : null,
      };
      if (articulo.version !== undefined && articulo.version !== null && articulo.version !== '') {
        body.version = Number(articulo.version);
      }
      return peticion(`/v1/articulos/${encodeURIComponent(codigo)}`, {
        method: 'PUT',
        requiereAuth: true,
        body,
      });
    },

    // --- Pedidos (/v1/pedidos/**) ---
    confirmarPedido(items, idempotencyKey) {
      return peticion('/v1/pedidos', {
        method: 'POST',
        requiereAuth: true,
        headersExtra: { 'Idempotency-Key': idempotencyKey },
        body: { items },
      });
    },

    listarPedidos({ page = 0, size = 10 } = {}) {
      const params = new URLSearchParams({ page: String(page), size: String(size) });
      return peticion(`/v1/pedidos?${params.toString()}`, { requiereAuth: true });
    },

    // --- Asistente de Compras IA (/v1/asistente/**) ---
    recomendarConIA({ consulta, presupuestoMaximo }) {
      const body = { consulta };
      if (presupuestoMaximo !== null && presupuestoMaximo !== undefined && presupuestoMaximo !== '') {
        body.presupuestoMaximo = Number(presupuestoMaximo);
      }
      return peticion('/v1/asistente/recomendar', {
        method: 'POST',
        requiereAuth: true,
        body,
      });
    },

    // --- Administración de usuarios (/v1/usuarios/**) ---
    listarUsuarios(estado = 'inactivo') {
      const query = estado ? `?estado=${encodeURIComponent(estado)}` : '';
      return peticion(`/v1/usuarios${query}`, { requiereAuth: true });
    },

    cambiarEstadoUsuario(id, estado) {
      return peticion(`/v1/usuarios/${encodeURIComponent(id)}`, {
        method: 'PATCH',
        requiereAuth: true,
        body: { estado },
      });
    },
  };
})();
