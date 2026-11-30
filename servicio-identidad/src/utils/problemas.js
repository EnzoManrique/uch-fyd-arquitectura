/**
 * Estandarización de errores según RFC 9457 (Problem Details).
 * Todos los errores del servicio devuelven Content-Type: application/problem+json
 * con los campos obligatorios: type, title, status, detail, instance y requestId.
 */

const logger = require('./logger');

const BASE_PROBLEMA = 'https://uch-fyd.local/problemas';

class ErrorProblema extends Error {
  constructor(status, slug, title, detail) {
    super(detail);
    this.status = status;
    this.type = `${BASE_PROBLEMA}/${slug}`;
    this.title = title;
    this.detail = detail;
  }
}

function enviarProblema(res, req, { status, type, title, detail }) {
  const requestId = req.requestId || 'sin-request-id';
  res
    .status(status)
    .type('application/problem+json')
    .json({
      type,
      title,
      status,
      detail,
      instance: req.originalUrl,
      requestId,
    });
}

function middlewareNoEncontrado(req, res) {
  return enviarProblema(res, req, {
    status: 404,
    type: `${BASE_PROBLEMA}/recurso-no-encontrado`,
    title: 'Recurso no encontrado',
    detail: `La ruta ${req.method} ${req.originalUrl} no existe en el Servicio de Identidad.`,
  });
}

function middlewareErrores(err, req, res, _next) {
  // Error controlado de negocio o validación
  if (err instanceof ErrorProblema) {
    return enviarProblema(res, req, err);
  }

  // JSON mal formado en el cuerpo de la petición
  if (err instanceof SyntaxError && err.status === 400 && 'body' in err) {
    return enviarProblema(res, req, {
      status: 400,
      type: `${BASE_PROBLEMA}/json-invalido`,
      title: 'Cuerpo JSON inválido',
      detail: 'El cuerpo de la petición no contiene un JSON válido.',
    });
  }

  // Clave duplicada en MongoDB (ej. email ya registrado)
  if (err && err.code === 11000) {
    return enviarProblema(res, req, {
      status: 409,
      type: `${BASE_PROBLEMA}/conflicto-recurso`,
      title: 'Conflicto de recurso',
      detail: 'Ya existe un registro con los datos únicos proporcionados.',
    });
  }

  // Error inesperado
  logger.error('Error interno no controlado', {
    requestId: req.requestId,
    error: err.message,
    stack: err.stack,
  });

  return enviarProblema(res, req, {
    status: 500,
    type: `${BASE_PROBLEMA}/error-interno`,
    title: 'Error interno del servidor',
    detail: 'Ocurrió un error inesperado al procesar la solicitud.',
  });
}

module.exports = {
  ErrorProblema,
  enviarProblema,
  middlewareNoEncontrado,
  middlewareErrores,
};
