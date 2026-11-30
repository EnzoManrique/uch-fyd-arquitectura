/**
 * Logger estructurado en JSON.
 * Todos los logs incluyen marca de tiempo, nivel, nombre del servicio y X-Request-ID
 * para permitir trazabilidad distribuida entre Gateway, Identidad y Ventas.
 */

function escribirLog(level, message, meta = {}) {
  const entrada = {
    timestamp: new Date().toISOString(),
    level,
    service: 'servicio-identidad',
    requestId: meta.requestId || 'sistema',
    message,
    ...meta,
  };
  const linea = JSON.stringify(entrada);
  if (level === 'error') {
    console.error(linea);
  } else {
    console.log(linea);
  }
}

module.exports = {
  info: (message, meta) => escribirLog('info', message, meta),
  warn: (message, meta) => escribirLog('warn', message, meta),
  error: (message, meta) => escribirLog('error', message, meta),
};
