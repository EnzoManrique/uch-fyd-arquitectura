/**
 * Middleware de trazabilidad X-Request-ID y logging HTTP en JSON.
 * - Si la petición llega con X-Request-ID (desde el API Gateway), lo conserva.
 * - Si no llega (pruebas directas), genera un UUID v4 nuevo.
 * - Siempre devuelve X-Request-ID en la respuesta y lo adjunta a los logs.
 */

const crypto = require('crypto');
const logger = require('../utils/logger');

function requestIdMiddleware(req, res, next) {
  const incomingId = req.header('X-Request-ID');
  const requestId = incomingId && incomingId.trim() ? incomingId.trim() : crypto.randomUUID();

  req.requestId = requestId;
  res.setHeader('X-Request-ID', requestId);

  const inicio = Date.now();
  res.on('finish', () => {
    logger.info('Petición HTTP procesada', {
      requestId,
      method: req.method,
      path: req.originalUrl,
      status: res.statusCode,
      durationMs: Date.now() - inicio,
    });
  });

  next();
}

module.exports = requestIdMiddleware;
