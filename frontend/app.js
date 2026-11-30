/**
 * Lógica de interfaz y estado local del Frontend SPA — UCH-FyD.
 *
 * Mantiene el estado en memoria y localStorage (sesión y carrito) y delega
 * todas las llamadas de red a Api (api.js -> API Gateway).
 */

const CLAVE_CARRITO = 'uch_fyd_carrito_v1';

const estado = {
  vistaActual: 'catalogo',
  catalogo: {
    page: 0,
    size: 12,
    q: '',
    totalPaginas: 1,
    totalElementos: 0,
    articulos: [],
    cacheStatus: '',
  },
  pedidos: {
    page: 0,
    size: 10,
    totalPaginas: 1,
  },
  carrito: cargarCarrito(),
  ultimaPropuestaIA: null,
  degradadoHastaMs: 0,
  timerDegradado: null,
  confirmandoPedido: false,
};

/* ==========================================================================
 * Utilidades de formato y seguridad HTML
 * ========================================================================== */

function escaparHtml(valor) {
  return String(valor ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

function formatearMoneda(monto) {
  return new Intl.NumberFormat('es-AR', {
    style: 'currency',
    currency: 'ARS',
    minimumFractionDigits: 2,
  }).format(Number(monto || 0));
}

function formatearFecha(iso) {
  if (!iso) return '-';
  const fecha = new Date(iso);
  return fecha.toLocaleString('es-AR', {
    dateStyle: 'short',
    timeStyle: 'short',
  });
}

function generarIdempotencyKey() {
  if (window.crypto && typeof window.crypto.randomUUID === 'function') {
    return window.crypto.randomUUID();
  }
  // Respaldo simple en caso de entorno sin crypto.randomUUID
  return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, (c) => {
    const r = (Math.random() * 16) | 0;
    const v = c === 'x' ? r : (r & 0x3) | 0x8;
    return v.toString(16);
  });
}

function badgeStockHtml(stock) {
  if (stock <= 0) {
    return '<span class="badge badge-danger">Sin stock</span>';
  }
  if (stock <= 10) {
    return `<span class="badge badge-amber">Stock bajo: ${stock}</span>`;
  }
  return `<span class="badge badge-ok">Stock: ${stock}</span>`;
}

/**
 * Resuelve el SVG local por rubro de ferretería (coincide con DataSeeder.imagenPorRubro).
 * Se usa cuando el artículo no tiene imagenUrl o cuando falla la carga de una URL externa (onerror).
 */
function obtenerImagenPorRubro(categoria = '', codigo = '') {
  const cat = String(categoria || '').trim().toLowerCase();
  const cod = String(codigo || '').trim().toUpperCase();
  if (cat.includes('termofusi') || cat.includes('ppr') || cod.includes('PPR')) {
    return '/assets/productos/termofusion.svg';
  }
  if ((cat.includes('pvc') && !cat.includes('codo') && !cat.includes('accesorio') && !cat.includes('adhesiv'))
      || cod.startsWith('PVC-')) {
    return '/assets/productos/pvc.svg';
  }
  if (cat.includes('cañer') || cat.includes('caner')) {
    return '/assets/productos/termofusion.svg';
  }
  if (cat.includes('llave') || cat.includes('valvul') || cat.includes('válvul') || cat.includes('flotante')
      || cod.startsWith('LLAVE-') || cod.startsWith('FLOT-')) {
    return '/assets/productos/valvula.svg';
  }
  if (cat.includes('canilla') || cat.includes('surtidor') || cat.includes('grifer')
      || cod.startsWith('CANILLA-') || cod.startsWith('SURT-')) {
    return '/assets/productos/griferia.svg';
  }
  if (cat.includes('tanque') || cat.includes('bomba')
      || cod.startsWith('TANQUE-') || cod.startsWith('BOMBA-')) {
    return '/assets/productos/tanque.svg';
  }
  return '/assets/productos/accesorio.svg';
}

function resolverImagenArticulo(art) {
  const fallback = obtenerImagenPorRubro(art?.categoria, art?.codigo);
  const url = typeof art?.imagenUrl === 'string' ? art.imagenUrl.trim() : '';
  return {
    src: url || fallback,
    fallback,
  };
}

/* ==========================================================================
 * Persistencia de carrito y notificaciones
 * ========================================================================== */

function cargarCarrito() {
  try {
    const crudo = localStorage.getItem(CLAVE_CARRITO);
    const parsed = crudo ? JSON.parse(crudo) : [];
    return Array.isArray(parsed) ? parsed : [];
  } catch {
    return [];
  }
}

function guardarCarrito() {
  localStorage.setItem(CLAVE_CARRITO, JSON.stringify(estado.carrito));
}

function mostrarNotificacion(tipo, titulo, detalle = '', requestId = '') {
  const el = document.getElementById('notificacion-global');
  el.className = `alert alert-${tipo}`;
  el.innerHTML = `
    <div class="alert-header">
      <strong>${escaparHtml(titulo)}</strong>
      ${requestId ? `<span class="mono text-xs">X-Request-ID: ${escaparHtml(requestId)}</span>` : ''}
    </div>
    ${detalle ? `<p>${escaparHtml(detalle)}</p>` : ''}
  `;
  el.classList.remove('oculto');
}

function ocultarNotificacion() {
  document.getElementById('notificacion-global').classList.add('oculto');
}

function mostrarFeedbackPedido(tipo, htmlContenido) {
  const el = document.getElementById('pedido-feedback');
  el.className = `alert alert-${tipo}`;
  el.innerHTML = htmlContenido;
  el.classList.remove('oculto');
}

function ocultarFeedbackPedido() {
  document.getElementById('pedido-feedback').classList.add('oculto');
}

/* ==========================================================================
 * Modo degradado (429 Too Many Requests / 503 Service Unavailable + Retry-After)
 * ========================================================================== */

function estaEnModoDegradado() {
  return Date.now() < estado.degradadoHastaMs;
}

function activarModoDegradado(errorApi) {
  const segundos = Math.max(1, Number(errorApi.retryAfter) || 15);
  estado.degradadoHastaMs = Date.now() + segundos * 1000;

  const banner = document.getElementById('banner-degradado');
  const texto = document.getElementById('banner-degradado-texto');
  const timerEl = document.getElementById('banner-degradado-timer');

  const motivo = errorApi.status === 429
    ? 'Límite de peticiones alcanzado en el API Gateway (429).'
    : 'Servicio temporalmente no disponible (503).';

  texto.textContent =
    `${motivo} ${errorApi.detail} El catálogo sigue visible en modo lectura; podés reintentar confirmar en ${segundos}s.`;
  banner.classList.remove('oculto');

  if (estado.timerDegradado) {
    clearInterval(estado.timerDegradado);
  }

  const actualizarCuentaRegresiva = () => {
    const restantes = Math.ceil((estado.degradadoHastaMs - Date.now()) / 1000);
    if (restantes <= 0) {
      clearInterval(estado.timerDegradado);
      estado.timerDegradado = null;
      estado.degradadoHastaMs = 0;
      banner.classList.add('oculto');
      actualizarEstadoBotonConfirmar();
      return;
    }
    timerEl.textContent = `Retry-After: ${restantes}s`;
    actualizarEstadoBotonConfirmar();
  };

  actualizarCuentaRegresiva();
  estado.timerDegradado = setInterval(actualizarCuentaRegresiva, 1000);
}

/* ==========================================================================
 * Navegación y sesión
 * ========================================================================== */

function actualizarUISesion() {
  const sesion = Api.obtenerSesion();
  const bloqueInvitado = document.getElementById('sesion-invitado');
  const bloqueActivo = document.getElementById('sesion-activa');
  const navAdmin = document.getElementById('nav-admin');
  const avisoIA = document.getElementById('ia-auth-aviso');

  if (sesion && sesion.usuario) {
    bloqueInvitado.classList.add('oculto');
    bloqueActivo.classList.remove('oculto');
    document.getElementById('usuario-nombre').textContent = sesion.usuario.nombre;
    document.getElementById('usuario-email').textContent = sesion.usuario.email;

    const rolEl = document.getElementById('usuario-rol');
    rolEl.textContent = sesion.usuario.rol;
    rolEl.className = `badge ${sesion.usuario.rol === 'admin' ? 'badge-amber' : 'badge-cyan'}`;

    // Panel Admin visible únicamente para rol admin
    navAdmin.classList.toggle('oculto', sesion.usuario.rol !== 'admin');
    avisoIA.classList.add('oculto');
  } else {
    bloqueInvitado.classList.remove('oculto');
    bloqueActivo.classList.add('oculto');
    navAdmin.classList.add('oculto');
    avisoIA.classList.remove('oculto');

    // Si estaba en una vista protegida, volver al catálogo público
    if (estado.vistaActual === 'admin' || estado.vistaActual === 'pedidos') {
      cambiarVista('catalogo');
    }
  }
}

function cambiarVista(vista) {
  const sesion = Api.obtenerSesion();

  if (vista === 'pedidos' && !sesion) {
    abrirModalAuth('login', 'Iniciá sesión para consultar tus pedidos.');
    return;
  }

  if (vista === 'admin' && (!sesion || sesion.usuario?.rol !== 'admin')) {
    mostrarNotificacion('danger', 'Acceso restringido', 'El Panel Admin está reservado para usuarios con rol admin.');
    return;
  }

  estado.vistaActual = vista;
  ocultarNotificacion();
  cerrarPanelesMoviles();

  document.querySelectorAll('.vista').forEach((sec) => sec.classList.add('oculto'));
  document.getElementById(`vista-${vista}`).classList.remove('oculto');

  document.querySelectorAll('.nav-item').forEach((btn) => {
    btn.classList.toggle('active', btn.dataset.vista === vista);
  });

  if (vista === 'catalogo') {
    cargarCatalogo();
  } else if (vista === 'pedidos') {
    cargarPedidos();
  } else if (vista === 'admin') {
    cargarUsuariosAdmin();
    cargarArticulosAdmin();
  }
}

/* ==========================================================================
 * Modal Login / Registro + Logout
 * ========================================================================== */

function abrirModalAuth(tab = 'login', mensajeInformativo = '') {
  const modal = document.getElementById('modal-auth');
  modal.classList.remove('oculto');
  seleccionarTabAuth(tab);

  const feedback = document.getElementById('auth-feedback');
  if (mensajeInformativo) {
    feedback.className = 'alert alert-info';
    feedback.textContent = mensajeInformativo;
    feedback.classList.remove('oculto');
  } else {
    feedback.classList.add('oculto');
  }
}

function cerrarModalAuth() {
  document.getElementById('modal-auth').classList.add('oculto');
}

function seleccionarTabAuth(tab) {
  const esLogin = tab === 'login';
  document.getElementById('tab-login').classList.toggle('active', esLogin);
  document.getElementById('tab-registro').classList.toggle('active', !esLogin);
  document.getElementById('form-login').classList.toggle('oculto', !esLogin);
  document.getElementById('form-registro').classList.toggle('oculto', esLogin);
  document.getElementById('auth-feedback').classList.add('oculto');
}

function mostrarFeedbackAuth(tipo, texto) {
  const el = document.getElementById('auth-feedback');
  el.className = `alert alert-${tipo}`;
  el.textContent = texto;
  el.classList.remove('oculto');
}

async function manejarLogin(event) {
  event.preventDefault();
  const email = document.getElementById('login-email').value.trim();
  const password = document.getElementById('login-password').value;
  const btn = document.getElementById('btn-submit-login');

  btn.disabled = true;
  btn.textContent = 'Ingresando...';
  try {
    const res = await Api.login({ email, password });
    actualizarUISesion();
    cerrarModalAuth();
    document.getElementById('form-login').reset();
    mostrarNotificacion(
      'success',
      `Bienvenido, ${res.data.usuario.nombre}`,
      `Sesión iniciada con rol "${res.data.usuario.rol}".`,
      res.requestId
    );
  } catch (err) {
    // 403 cuenta inactiva o 401 credenciales inválidas: se muestra el detail de RFC 9457
    const tipo = err.status === 403 ? 'warning' : 'danger';
    mostrarFeedbackAuth(tipo, err.detail || err.message);
  } finally {
    btn.disabled = false;
    btn.textContent = 'Ingresar';
  }
}

async function manejarRegistro(event) {
  event.preventDefault();
  const nombre = document.getElementById('reg-nombre').value.trim();
  const email = document.getElementById('reg-email').value.trim();
  const password = document.getElementById('reg-password').value;
  const btn = document.getElementById('btn-submit-registro');

  btn.disabled = true;
  btn.textContent = 'Registrando...';
  try {
    const res = await Api.registrar({ nombre, email, password });
    document.getElementById('form-registro').reset();
    mostrarFeedbackAuth(
      'success',
      `Cuenta registrada para ${res.data.email}. Quedó en estado "inactivo" hasta que un administrador la apruebe.`
    );
  } catch (err) {
    mostrarFeedbackAuth('danger', err.detail || err.message);
  } finally {
    btn.disabled = false;
    btn.textContent = 'Crear cuenta';
  }
}

async function manejarLogout() {
  const btn = document.getElementById('btn-logout');
  btn.disabled = true;
  try {
    await Api.logout();
  } finally {
    btn.disabled = false;
    actualizarUISesion();
    document.getElementById('ia-resultado').classList.add('oculto');
    mostrarNotificacion('info', 'Sesión cerrada', 'Se revocó tu Refresh Token y se limpió la sesión local.');
  }
}

/* ==========================================================================
 * Vista Catálogo (GET /v1/articulos)
 * ========================================================================== */

async function cargarCatalogo() {
  const grid = document.getElementById('catalogo-grid');
  const meta = document.getElementById('catalogo-meta');
  grid.innerHTML = '<div class="empty-state">Cargando artículos...</div>';

  try {
    const res = await Api.listarArticulos({
      page: estado.catalogo.page,
      size: estado.catalogo.size,
      q: estado.catalogo.q,
    });

    const pagina = res.data;
    estado.catalogo.articulos = pagina.contenido || [];
    estado.catalogo.totalElementos = pagina.totalElementos ?? 0;
    estado.catalogo.totalPaginas = Math.max(1, pagina.totalPaginas ?? 1);
    estado.catalogo.cacheStatus = res.cacheStatus;

    const cacheInfo = res.cacheStatus ? ` · Caché Gateway: ${res.cacheStatus}` : '';
    meta.textContent = `${estado.catalogo.totalElementos} artículos disponibles${cacheInfo}`;

    renderizarCatalogo();
  } catch (err) {
    if (err.status === 429 || err.status === 503) {
      activarModoDegradado(err);
      // Si ya teníamos artículos cargados, los mantenemos visibles en modo lectura
      if (estado.catalogo.articulos.length > 0) {
        renderizarCatalogo();
        return;
      }
    }
    grid.innerHTML = `<div class="alert alert-danger">${escaparHtml(err.detail || err.message)}</div>`;
  }
}

function renderizarCatalogo() {
  const grid = document.getElementById('catalogo-grid');
  const pagBox = document.getElementById('catalogo-paginacion');
  const articulos = estado.catalogo.articulos;

  if (!articulos.length) {
    grid.innerHTML = '<div class="empty-state">No se encontraron artículos para tu búsqueda.</div>';
    pagBox.classList.add('oculto');
    return;
  }

  grid.innerHTML = articulos
    .map((art) => {
      const sinStock = art.stock <= 0;
      const img = resolverImagenArticulo(art);
      return `
        <article class="product-card">
          <div>
            <div class="product-media">
              <img
                class="product-img"
                src="${escaparHtml(img.src)}"
                alt="${escaparHtml(art.nombre)}"
                loading="lazy"
                onerror="this.onerror=null; this.src='${escaparHtml(img.fallback)}';"
              >
            </div>
            <div class="product-top">
              <span class="product-code mono">${escaparHtml(art.codigo)}</span>
              ${badgeStockHtml(art.stock)}
            </div>
            <p class="product-category">${escaparHtml(art.categoria)}</p>
            <h3 class="product-name">${escaparHtml(art.nombre)}</h3>
            <p class="product-desc">${escaparHtml(art.descripcion || 'Material de ferretería mayorista.')}</p>
          </div>
          <div class="product-footer">
            <span class="product-price mono">${formatearMoneda(art.precioUnitario)}</span>
            <button
              class="btn btn-amber btn-sm btn-add-cart"
              type="button"
              data-codigo="${escaparHtml(art.codigo)}"
              ${sinStock ? 'disabled' : ''}
            >
              + Añadir
            </button>
          </div>
        </article>
      `;
    })
    .join('');

  // Enlazar botones "+ Añadir"
  grid.querySelectorAll('.btn-add-cart').forEach((btn) => {
    btn.addEventListener('click', () => {
      const art = estado.catalogo.articulos.find((a) => a.codigo === btn.dataset.codigo);
      if (art) agregarAlCarrito(art, 1);
    });
  });

  // Paginación
  pagBox.classList.toggle('oculto', estado.catalogo.totalPaginas <= 1);
  document.getElementById('catalogo-pag-info').textContent =
    `Página ${estado.catalogo.page + 1} de ${estado.catalogo.totalPaginas}`;
  document.getElementById('btn-pag-anterior').disabled = estado.catalogo.page <= 0;
  document.getElementById('btn-pag-siguiente').disabled =
    estado.catalogo.page + 1 >= estado.catalogo.totalPaginas;
}

/* ==========================================================================
 * Asistente de Compras IA (POST /v1/asistente/recomendar)
 * ========================================================================== */

async function manejarConsultaIA(event) {
  event.preventDefault();

  if (!Api.obtenerSesion()) {
    abrirModalAuth('login', 'Iniciá sesión para usar el Asistente de Compras IA.');
    return;
  }

  const consulta = document.getElementById('ia-consulta').value.trim();
  const presupuestoMaximo = document.getElementById('ia-presupuesto').value.trim();
  const btn = document.getElementById('btn-consultar-ia');

  btn.disabled = true;
  btn.textContent = 'Consultando...';
  ocultarNotificacion();

  try {
    const res = await Api.recomendarConIA({ consulta, presupuestoMaximo });
    estado.ultimaPropuestaIA = res.data;
    renderizarPropuestaIA(res.data, res.requestId);
  } catch (err) {
    if (err.status === 429 || err.status === 503) {
      activarModoDegradado(err);
    } else {
      mostrarNotificacion('danger', err.title, err.detail, err.requestId);
    }
  } finally {
    btn.disabled = false;
    btn.textContent = 'Consultar';
  }
}

function renderizarPropuestaIA(propuesta, requestId) {
  const contenedor = document.getElementById('ia-resultado');
  const badge = document.getElementById('ia-origen-badge');
  const reqIdEl = document.getElementById('ia-request-id');
  const importeEl = document.getElementById('ia-importe');
  const explEl = document.getElementById('ia-explicacion');
  const itemsEl = document.getElementById('ia-items-lista');
  const btnCargar = document.getElementById('btn-cargar-propuesta');

  const esIA = propuesta.origen === 'IA';
  badge.textContent = propuesta.origen || 'FALLBACK';
  badge.className = `badge ${esIA ? 'badge-cyan' : 'badge-amber'}`;
  reqIdEl.textContent = requestId ? `Request-ID: ${requestId}` : '';
  importeEl.textContent = `Estimado: ${formatearMoneda(propuesta.importeEstimado)}`;
  explEl.textContent = propuesta.explicacion || '';

  const items = propuesta.itemsSugeridos || [];
  if (!items.length) {
    itemsEl.innerHTML = '<p class="text-sm text-muted">No se encontraron artículos sugeridos para esta consulta.</p>';
    btnCargar.disabled = true;
  } else {
    btnCargar.disabled = false;
    itemsEl.innerHTML = items
      .map(
        (item) => `
          <div class="ia-item-row">
            <div>
              <span class="mono text-xs text-muted">${escaparHtml(item.codigoArticulo)}</span>
              <strong>${escaparHtml(item.nombre)}</strong>
            </div>
            <div class="mono">
              ${item.cantidad} × ${formatearMoneda(item.precioUnitario)} = <strong>${formatearMoneda(item.subtotal)}</strong>
            </div>
          </div>
        `
      )
      .join('');
  }

  contenedor.classList.remove('oculto');
}

function cargarPropuestaAlPedido() {
  const propuesta = estado.ultimaPropuestaIA;
  if (!propuesta || !propuesta.itemsSugeridos || !propuesta.itemsSugeridos.length) {
    return;
  }

  propuesta.itemsSugeridos.forEach((item) => {
    const enCatalogo = estado.catalogo.articulos.find((a) => a.codigo === item.codigoArticulo);
    agregarAlCarrito(
      {
        codigo: item.codigoArticulo,
        nombre: item.nombre,
        precioUnitario: item.precioUnitario,
        categoria: enCatalogo?.categoria || '',
        imagenUrl: enCatalogo?.imagenUrl || '',
      },
      item.cantidad
    );
  });

  mostrarFeedbackPedido(
    'info',
    `<strong>Propuesta cargada</strong><p>Se agregaron ${propuesta.itemsSugeridos.length} artículos sugeridos (${escaparHtml(propuesta.origen)}) a tu pedido.</p>`
  );
}

/* ==========================================================================
 * Carrito y Confirmación de Pedido (POST /v1/pedidos + Idempotency-Key)
 * ========================================================================== */

function agregarAlCarrito(articulo, cantidad = 1) {
  ocultarFeedbackPedido();
  const existente = estado.carrito.find((i) => i.codigo === articulo.codigo);
  if (existente) {
    existente.cantidad += cantidad;
    existente.precioUnitario = Number(articulo.precioUnitario);
    existente.nombre = articulo.nombre;
    if (articulo.categoria) existente.categoria = articulo.categoria;
    if (articulo.imagenUrl !== undefined) existente.imagenUrl = articulo.imagenUrl || '';
  } else {
    estado.carrito.push({
      codigo: articulo.codigo,
      nombre: articulo.nombre,
      categoria: articulo.categoria || '',
      imagenUrl: articulo.imagenUrl || '',
      precioUnitario: Number(articulo.precioUnitario),
      cantidad: Math.max(1, cantidad),
    });
  }
  guardarCarrito();
  renderizarCarrito();
}

function actualizarCantidadCarrito(codigo, nuevaCantidad) {
  const qty = parseInt(nuevaCantidad, 10);
  if (!Number.isFinite(qty) || qty <= 0) {
    estado.carrito = estado.carrito.filter((i) => i.codigo !== codigo);
  } else {
    const item = estado.carrito.find((i) => i.codigo === codigo);
    if (item) item.cantidad = qty;
  }
  guardarCarrito();
  renderizarCarrito();
}

function vaciarCarrito() {
  estado.carrito = [];
  guardarCarrito();
  renderizarCarrito();
}

function actualizarEstadoBotonConfirmar() {
  const btn = document.getElementById('btn-confirmar-pedido');
  const sinItems = estado.carrito.length === 0;
  btn.disabled = sinItems || estado.confirmandoPedido || estaEnModoDegradado();

  if (estado.confirmandoPedido) {
    btn.textContent = 'Confirmando...';
  } else if (estaEnModoDegradado()) {
    const rest = Math.max(1, Math.ceil((estado.degradadoHastaMs - Date.now()) / 1000));
    btn.textContent = `Reintentar en ${rest}s`;
  } else {
    btn.textContent = 'Confirmar Pedido';
  }
}

function renderizarCarrito() {
  const listaEl = document.getElementById('cart-items');
  const countEl = document.getElementById('cart-items-count');
  const mobileCountEl = document.getElementById('mobile-cart-count');
  const btnVaciar = document.getElementById('btn-vaciar-carrito');

  const totalUnidades = estado.carrito.reduce((acc, i) => acc + i.cantidad, 0);
  const totalImporte = estado.carrito.reduce((acc, i) => acc + i.precioUnitario * i.cantidad, 0);

  countEl.textContent = String(totalUnidades);
  mobileCountEl.textContent = String(totalUnidades);
  document.getElementById('cart-subtotal').textContent = formatearMoneda(totalImporte);
  document.getElementById('cart-total').textContent = formatearMoneda(totalImporte);
  btnVaciar.classList.toggle('oculto', estado.carrito.length === 0);

  if (!estado.carrito.length) {
    listaEl.innerHTML = `
      <div class="empty-state">
        <p>Tu pedido está vacío.</p>
        <p class="text-xs text-muted">Añadí artículos del catálogo o cargá una propuesta del Asistente IA.</p>
      </div>
    `;
    actualizarEstadoBotonConfirmar();
    return;
  }

  listaEl.innerHTML = estado.carrito
    .map((item) => {
      const img = resolverImagenArticulo(item);
      return `
        <div class="cart-item" data-codigo="${escaparHtml(item.codigo)}">
          <div class="cart-item-top">
            <div class="cart-item-main">
              <div class="cart-thumb-box">
                <img
                  class="cart-thumb"
                  src="${escaparHtml(img.src)}"
                  alt="${escaparHtml(item.nombre)}"
                  onerror="this.onerror=null; this.src='${escaparHtml(img.fallback)}';"
                >
              </div>
              <div>
                <span class="mono text-xs text-muted">${escaparHtml(item.codigo)}</span>
                <div class="cart-item-title">${escaparHtml(item.nombre)}</div>
              </div>
            </div>
            <button class="btn btn-ghost btn-xs btn-quitar" type="button" title="Quitar">✕</button>
          </div>
          <div class="cart-item-bottom">
            <div class="qty-control">
              <button class="btn-qty-menos" type="button" aria-label="Restar">−</button>
              <input class="input-qty mono" type="number" min="1" value="${item.cantidad}" aria-label="Cantidad">
              <button class="btn-qty-mas" type="button" aria-label="Sumar">+</button>
            </div>
            <strong class="mono">${formatearMoneda(item.precioUnitario * item.cantidad)}</strong>
          </div>
        </div>
      `;
    })
    .join('');

  listaEl.querySelectorAll('.cart-item').forEach((row) => {
    const codigo = row.dataset.codigo;
    const item = estado.carrito.find((i) => i.codigo === codigo);
    row.querySelector('.btn-quitar').addEventListener('click', () => actualizarCantidadCarrito(codigo, 0));
    row.querySelector('.btn-qty-menos').addEventListener('click', () =>
      actualizarCantidadCarrito(codigo, (item?.cantidad || 1) - 1)
    );
    row.querySelector('.btn-qty-mas').addEventListener('click', () =>
      actualizarCantidadCarrito(codigo, (item?.cantidad || 1) + 1)
    );
    row.querySelector('.input-qty').addEventListener('change', (e) =>
      actualizarCantidadCarrito(codigo, e.target.value)
    );
  });

  actualizarEstadoBotonConfirmar();
}

async function manejarConfirmarPedido() {
  if (!estado.carrito.length || estaEnModoDegradado()) return;

  if (!Api.obtenerSesion()) {
    abrirModalAuth('login', 'Iniciá sesión para confirmar tu pedido.');
    return;
  }

  estado.confirmandoPedido = true;
  ocultarFeedbackPedido();
  actualizarEstadoBotonConfirmar();

  // ADR 10: Clave UUID única por intento lógico de creación de pedido
  const idempotencyKey = generarIdempotencyKey();
  const items = estado.carrito.map((i) => ({
    codigoArticulo: i.codigo,
    cantidad: i.cantidad,
  }));

  try {
    const res = await Api.confirmarPedido(items, idempotencyKey);
    const pedido = res.data;

    vaciarCarrito();
    mostrarFeedbackPedido(
      'success',
      `
        <strong>Pedido confirmado: <span class="mono">${escaparHtml(pedido.numero)}</span></strong>
        <p>Total: <strong class="mono">${formatearMoneda(pedido.total)}</strong></p>
        <p class="text-xs mono">X-Request-ID: ${escaparHtml(res.requestId || '-')}</p>
      `
    );

    // Refrescar catálogo para reflejar el stock descontado en PostgreSQL
    if (estado.vistaActual === 'catalogo') {
      cargarCatalogo();
    } else if (estado.vistaActual === 'pedidos') {
      cargarPedidos();
    }
  } catch (err) {
    if (err.status === 409) {
      // Conflicto de stock / bloqueo optimista (ADR 2)
      mostrarFeedbackPedido(
        'danger',
        `
          <strong>${escaparHtml(err.title || 'Stock agotado')}</strong>
          <p>${escaparHtml(err.detail)}</p>
          ${err.requestId ? `<p class="text-xs mono">X-Request-ID: ${escaparHtml(err.requestId)}</p>` : ''}
        `
      );
      if (estado.vistaActual === 'catalogo') cargarCatalogo();
    } else if (err.status === 429 || err.status === 503) {
      activarModoDegradado(err);
      const retryMsg = err.retryAfter ? ` Reintentá en ${err.retryAfter} segundos.` : '';
      mostrarFeedbackPedido(
        'warning',
        `
          <strong>Modo degradado (${err.status})</strong>
          <p>${escaparHtml(err.detail)}${escaparHtml(retryMsg)}</p>
        `
      );
    } else {
      mostrarFeedbackPedido(
        'danger',
        `
          <strong>${escaparHtml(err.title)}</strong>
          <p>${escaparHtml(err.detail)}</p>
        `
      );
    }
  } finally {
    estado.confirmandoPedido = false;
    actualizarEstadoBotonConfirmar();
  }
}

/* ==========================================================================
 * Vista Mis Pedidos (GET /v1/pedidos)
 * ========================================================================== */

async function cargarPedidos() {
  const contenedor = document.getElementById('pedidos-contenedor');
  const pagBox = document.getElementById('pedidos-paginacion');
  contenedor.innerHTML = '<div class="empty-state">Cargando pedidos...</div>';

  try {
    const res = await Api.listarPedidos({
      page: estado.pedidos.page,
      size: estado.pedidos.size,
    });

    const pagina = res.data;
    const pedidos = pagina.contenido || [];
    estado.pedidos.totalPaginas = Math.max(1, pagina.totalPaginas ?? 1);

    if (!pedidos.length) {
      contenedor.innerHTML = '<div class="card empty-state">Todavía no tenés pedidos confirmados.</div>';
      pagBox.classList.add('oculto');
      return;
    }

    contenedor.innerHTML = pedidos
      .map(
        (p) => `
          <article class="card order-card">
            <div class="order-header">
              <div class="order-meta">
                <strong class="mono">${escaparHtml(p.numero)}</strong>
                <span class="badge badge-ok">${escaparHtml(p.estado)}</span>
                <span class="text-xs text-muted">${escaparHtml(formatearFecha(p.fechaCreacion))}</span>
                <span class="text-xs text-muted">· ${escaparHtml(p.clienteNombre)}</span>
              </div>
              <strong class="mono order-total">${formatearMoneda(p.total)}</strong>
            </div>
            <div class="table-wrapper">
              <table class="data-table">
                <thead>
                  <tr>
                    <th>Código</th>
                    <th>Artículo</th>
                    <th class="num">Cant.</th>
                    <th class="num">P. Unit.</th>
                    <th class="num">Subtotal</th>
                  </tr>
                </thead>
                <tbody>
                  ${(p.lineas || [])
                    .map(
                      (l) => `
                        <tr>
                          <td class="mono">${escaparHtml(l.codigoArticulo)}</td>
                          <td>${escaparHtml(l.nombreArticulo)}</td>
                          <td class="num mono">${l.cantidad}</td>
                          <td class="num mono">${formatearMoneda(l.precioUnitario)}</td>
                          <td class="num mono">${formatearMoneda(l.subtotal)}</td>
                        </tr>
                      `
                    )
                    .join('')}
                </tbody>
              </table>
            </div>
          </article>
        `
      )
      .join('');

    pagBox.classList.toggle('oculto', estado.pedidos.totalPaginas <= 1);
    document.getElementById('pedidos-pag-info').textContent =
      `Página ${estado.pedidos.page + 1} de ${estado.pedidos.totalPaginas}`;
    document.getElementById('btn-ped-anterior').disabled = estado.pedidos.page <= 0;
    document.getElementById('btn-ped-siguiente').disabled =
      estado.pedidos.page + 1 >= estado.pedidos.totalPaginas;
  } catch (err) {
    if (err.status === 429 || err.status === 503) {
      activarModoDegradado(err);
    }
    contenedor.innerHTML = `<div class="alert alert-danger">${escaparHtml(err.detail || err.message)}</div>`;
  }
}

/* ==========================================================================
 * Vista Panel Admin (Usuarios inactivos + Alta/Edición de artículos)
 * ========================================================================== */

async function cargarUsuariosAdmin() {
  const contenedor = document.getElementById('admin-usuarios-lista');
  const filtro = document.getElementById('admin-filtro-usuarios').value;
  contenedor.innerHTML = '<div class="empty-state">Cargando usuarios...</div>';

  try {
    const res = await Api.listarUsuarios(filtro);
    const usuarios = res.data || [];

    if (!usuarios.length) {
      contenedor.innerHTML = '<div class="empty-state">No hay usuarios para el filtro seleccionado.</div>';
      return;
    }

    contenedor.innerHTML = `
      <table class="data-table">
        <thead>
          <tr>
            <th>Nombre</th>
            <th>Email</th>
            <th>Rol</th>
            <th>Estado</th>
            <th>Acción</th>
          </tr>
        </thead>
        <tbody>
          ${usuarios
            .map((u) => {
              const esInactivo = u.estado === 'inactivo';
              const esAdmin = u.rol === 'admin';
              const botonAccion = esInactivo
                ? `<button class="btn btn-amber btn-xs btn-estado-usuario" data-id="${escaparHtml(u.id)}" data-estado="activo" type="button">Activar</button>`
                : esAdmin
                  ? '<span class="text-xs text-muted">Admin</span>'
                  : `<button class="btn btn-outline btn-xs btn-estado-usuario" data-id="${escaparHtml(u.id)}" data-estado="inactivo" type="button">Desactivar</button>`;

              return `
                <tr>
                  <td>${escaparHtml(u.nombre)}</td>
                  <td class="mono text-xs">${escaparHtml(u.email)}</td>
                  <td><span class="badge ${esAdmin ? 'badge-amber' : 'badge-cyan'}">${escaparHtml(u.rol)}</span></td>
                  <td><span class="badge ${esInactivo ? 'badge-danger' : 'badge-ok'}">${escaparHtml(u.estado)}</span></td>
                  <td>${botonAccion}</td>
                </tr>
              `;
            })
            .join('')}
        </tbody>
      </table>
    `;

    contenedor.querySelectorAll('.btn-estado-usuario').forEach((btn) => {
      btn.addEventListener('click', async () => {
        btn.disabled = true;
        try {
          const resPatch = await Api.cambiarEstadoUsuario(btn.dataset.id, btn.dataset.estado);
          mostrarNotificacion(
            'success',
            'Estado actualizado',
            `El usuario ${resPatch.data.email} pasó a estado "${resPatch.data.estado}".`,
            resPatch.requestId
          );
          cargarUsuariosAdmin();
        } catch (err) {
          mostrarNotificacion('danger', err.title, err.detail, err.requestId);
          btn.disabled = false;
        }
      });
    });
  } catch (err) {
    contenedor.innerHTML = `<div class="alert alert-danger">${escaparHtml(err.detail || err.message)}</div>`;
  }
}

async function cargarArticulosAdmin() {
  const contenedor = document.getElementById('admin-articulos-lista');
  contenedor.innerHTML = '<div class="empty-state">Cargando artículos...</div>';

  try {
    const res = await Api.listarArticulos({ page: 0, size: 100 });
    const articulos = res.data.contenido || [];

    if (!articulos.length) {
      contenedor.innerHTML = '<div class="empty-state">No hay artículos registrados.</div>';
      return;
    }

    contenedor.innerHTML = `
      <table class="data-table">
        <thead>
          <tr>
            <th>Código</th>
            <th>Nombre</th>
            <th>Categoría</th>
            <th class="num">Precio</th>
            <th class="num">Stock</th>
            <th>Acción</th>
          </tr>
        </thead>
        <tbody>
          ${articulos
            .map(
              (a) => `
                <tr>
                  <td class="mono">${escaparHtml(a.codigo)}</td>
                  <td>${escaparHtml(a.nombre)}</td>
                  <td>${escaparHtml(a.categoria)}</td>
                  <td class="num mono">${formatearMoneda(a.precioUnitario)}</td>
                  <td class="num">${badgeStockHtml(a.stock)}</td>
                  <td>
                    <button class="btn btn-outline btn-xs btn-editar-art" data-codigo="${escaparHtml(a.codigo)}" type="button">
                      Editar
                    </button>
                  </td>
                </tr>
              `
            )
            .join('')}
        </tbody>
      </table>
    `;

    contenedor.querySelectorAll('.btn-editar-art').forEach((btn) => {
      btn.addEventListener('click', () => {
        const art = articulos.find((a) => a.codigo === btn.dataset.codigo);
        if (art) cargarArticuloEnFormulario(art);
      });
    });
  } catch (err) {
    contenedor.innerHTML = `<div class="alert alert-danger">${escaparHtml(err.detail || err.message)}</div>`;
  }
}

function cargarArticuloEnFormulario(art) {
  document.getElementById('art-modo-edicion').value = art.codigo;
  document.getElementById('art-version').value = art.version ?? '';
  document.getElementById('art-codigo').value = art.codigo;
  document.getElementById('art-codigo').readOnly = true;
  document.getElementById('art-nombre').value = art.nombre;
  document.getElementById('art-categoria').value = art.categoria;
  document.getElementById('art-precio').value = art.precioUnitario;
  document.getElementById('art-stock').value = art.stock;
  document.getElementById('art-activo').checked = art.activo !== false;
  document.getElementById('art-imagen-url').value = art.imagenUrl || '';
  document.getElementById('art-descripcion').value = art.descripcion || '';

  document.getElementById('admin-form-titulo').textContent = `Editando artículo: ${art.codigo}`;
  document.getElementById('btn-guardar-articulo').textContent = 'Guardar cambios';
  document.getElementById('btn-cancelar-edicion').classList.remove('oculto');
  document.getElementById('admin-art-mensaje').textContent = '';
  document.getElementById('form-admin-articulo').scrollIntoView({ behavior: 'smooth', block: 'center' });
}

function resetearFormularioArticulo() {
  document.getElementById('form-admin-articulo').reset();
  document.getElementById('art-modo-edicion').value = '';
  document.getElementById('art-version').value = '';
  document.getElementById('art-codigo').readOnly = false;
  document.getElementById('art-activo').checked = true;
  document.getElementById('admin-form-titulo').textContent = 'Alta de artículo';
  document.getElementById('btn-guardar-articulo').textContent = 'Crear artículo';
  document.getElementById('btn-cancelar-edicion').classList.add('oculto');
}

async function manejarGuardarArticulo(event) {
  event.preventDefault();
  const codigoEditando = document.getElementById('art-modo-edicion').value;
  const versionRaw = document.getElementById('art-version').value;
  const btn = document.getElementById('btn-guardar-articulo');
  const msg = document.getElementById('admin-art-mensaje');

  const payload = {
    codigo: document.getElementById('art-codigo').value.trim().toUpperCase(),
    nombre: document.getElementById('art-nombre').value.trim(),
    categoria: document.getElementById('art-categoria').value.trim(),
    imagenUrl: document.getElementById('art-imagen-url').value.trim(),
    descripcion: document.getElementById('art-descripcion').value.trim(),
    precioUnitario: Number(document.getElementById('art-precio').value),
    stock: parseInt(document.getElementById('art-stock').value, 10),
    activo: document.getElementById('art-activo').checked,
  };

  if (codigoEditando && versionRaw !== '') {
    payload.version = Number(versionRaw);
  }

  btn.disabled = true;
  msg.textContent = 'Guardando...';

  try {
    const res = codigoEditando
      ? await Api.actualizarArticulo(codigoEditando, payload)
      : await Api.crearArticulo(payload);

    mostrarNotificacion(
      'success',
      codigoEditando ? 'Artículo actualizado' : 'Artículo creado',
      `${res.data.codigo} — ${res.data.nombre} (Stock: ${res.data.stock}, Precio: ${formatearMoneda(res.data.precioUnitario)})`,
      res.requestId
    );
    resetearFormularioArticulo();
    msg.textContent = '';
    cargarArticulosAdmin();
  } catch (err) {
    msg.textContent = '';
    mostrarNotificacion('danger', err.title, err.detail, err.requestId);
  } finally {
    btn.disabled = false;
  }
}

/* ==========================================================================
 * Menú / Carrito móvil (responsive)
 * ========================================================================== */

function abrirPanelMovil(idPanel) {
  cerrarPanelesMoviles();
  document.getElementById(idPanel).classList.add('open');
  document.getElementById('mobile-backdrop').classList.remove('oculto');
}

function cerrarPanelesMoviles() {
  document.getElementById('sidebar').classList.remove('open');
  document.getElementById('cart-panel').classList.remove('open');
  document.getElementById('mobile-backdrop').classList.add('oculto');
}

/* ==========================================================================
 * Inicialización de eventos
 * ========================================================================== */

function inicializarEventos() {
  document.getElementById('gateway-url-label').textContent = `Gateway: ${Api.GATEWAY_URL.replace(/^https?:\/\//, '')}`;

  // Navegación sidebar
  document.querySelectorAll('.nav-item').forEach((btn) => {
    btn.addEventListener('click', () => cambiarVista(btn.dataset.vista));
  });

  // Sesión / Modal Auth
  document.getElementById('btn-abrir-login').addEventListener('click', () => abrirModalAuth('login'));
  document.getElementById('btn-abrir-registro').addEventListener('click', () => abrirModalAuth('registro'));
  document.getElementById('btn-cerrar-modal-auth').addEventListener('click', cerrarModalAuth);
  document.getElementById('tab-login').addEventListener('click', () => seleccionarTabAuth('login'));
  document.getElementById('tab-registro').addEventListener('click', () => seleccionarTabAuth('registro'));
  document.getElementById('form-login').addEventListener('submit', manejarLogin);
  document.getElementById('form-registro').addEventListener('submit', manejarRegistro);
  document.getElementById('btn-logout').addEventListener('click', manejarLogout);

  // Cerrar modal haciendo clic fuera
  document.getElementById('modal-auth').addEventListener('click', (e) => {
    if (e.target.id === 'modal-auth') cerrarModalAuth();
  });

  // Evento emitido por api.js si falla el refresh token
  window.addEventListener('uchfyd:sesion-expirada', () => {
    actualizarUISesion();
    mostrarNotificacion('warning', 'Sesión expirada', 'Tu sesión venció. Volvé a iniciar sesión para operar.');
  });

  // Asistente IA
  document.getElementById('form-asistente').addEventListener('submit', manejarConsultaIA);
  document.getElementById('btn-cargar-propuesta').addEventListener('click', cargarPropuestaAlPedido);

  // Buscador y paginación de catálogo
  document.getElementById('form-buscar-catalogo').addEventListener('submit', (e) => {
    e.preventDefault();
    estado.catalogo.q = document.getElementById('input-busqueda').value.trim();
    estado.catalogo.page = 0;
    document.getElementById('btn-limpiar-busqueda').classList.toggle('oculto', !estado.catalogo.q);
    cargarCatalogo();
  });

  document.getElementById('btn-limpiar-busqueda').addEventListener('click', () => {
    document.getElementById('input-busqueda').value = '';
    estado.catalogo.q = '';
    estado.catalogo.page = 0;
    document.getElementById('btn-limpiar-busqueda').classList.add('oculto');
    cargarCatalogo();
  });

  document.getElementById('btn-pag-anterior').addEventListener('click', () => {
    if (estado.catalogo.page > 0) {
      estado.catalogo.page -= 1;
      cargarCatalogo();
    }
  });

  document.getElementById('btn-pag-siguiente').addEventListener('click', () => {
    if (estado.catalogo.page + 1 < estado.catalogo.totalPaginas) {
      estado.catalogo.page += 1;
      cargarCatalogo();
    }
  });

  // Carrito y confirmación
  document.getElementById('btn-vaciar-carrito').addEventListener('click', vaciarCarrito);
  document.getElementById('btn-confirmar-pedido').addEventListener('click', manejarConfirmarPedido);

  // Mis Pedidos
  document.getElementById('btn-recargar-pedidos').addEventListener('click', cargarPedidos);
  document.getElementById('btn-ped-anterior').addEventListener('click', () => {
    if (estado.pedidos.page > 0) {
      estado.pedidos.page -= 1;
      cargarPedidos();
    }
  });
  document.getElementById('btn-ped-siguiente').addEventListener('click', () => {
    if (estado.pedidos.page + 1 < estado.pedidos.totalPaginas) {
      estado.pedidos.page += 1;
      cargarPedidos();
    }
  });

  // Panel Admin
  document.getElementById('admin-filtro-usuarios').addEventListener('change', cargarUsuariosAdmin);
  document.getElementById('btn-recargar-usuarios').addEventListener('click', cargarUsuariosAdmin);
  document.getElementById('form-admin-articulo').addEventListener('submit', manejarGuardarArticulo);
  document.getElementById('btn-cancelar-edicion').addEventListener('click', resetearFormularioArticulo);
  document.getElementById('btn-recargar-admin-articulos').addEventListener('click', cargarArticulosAdmin);

  // Responsive móvil
  document.getElementById('btn-toggle-sidebar').addEventListener('click', () => abrirPanelMovil('sidebar'));
  document.getElementById('btn-toggle-cart').addEventListener('click', () => abrirPanelMovil('cart-panel'));
  document.getElementById('btn-close-sidebar').addEventListener('click', cerrarPanelesMoviles);
  document.getElementById('btn-close-cart').addEventListener('click', cerrarPanelesMoviles);
  document.getElementById('mobile-backdrop').addEventListener('click', cerrarPanelesMoviles);
}

document.addEventListener('DOMContentLoaded', () => {
  inicializarEventos();
  actualizarUISesion();
  renderizarCarrito();
  cargarCatalogo();
});
