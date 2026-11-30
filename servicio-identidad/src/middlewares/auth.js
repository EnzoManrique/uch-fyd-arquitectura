/**
 * Middlewares de autenticación JWT (RS256) y autorización por rol.
 * Valida localmente la firma del Access Token usando la clave pública RSA
 * del propio Servicio de Identidad.
 */

const jwt = require('jsonwebtoken');
const { obtenerClavePublica } = require('../config/claves');
const { ErrorProblema } = require('../utils/problemas');

function autenticarJwt(req, _res, next) {
  const authHeader = req.header('Authorization');
  if (!authHeader || !authHeader.startsWith('Bearer ')) {
    return next(
      new ErrorProblema(
        401,
        'no-autenticado',
        'No autenticado',
        'Se requiere un token Bearer válido en la cabecera Authorization.'
      )
    );
  }

  const token = authHeader.slice('Bearer '.length).trim();
  try {
    // Verificación estricta con algoritmo RS256 (evita ataques de cambio de algoritmo)
    const payload = jwt.verify(token, obtenerClavePublica(), {
      algorithms: ['RS256'],
    });

    req.usuario = {
      id: payload.sub,
      nombre: payload.name,
      rol: payload.rol,
    };
    return next();
  } catch (_err) {
    return next(
      new ErrorProblema(
        401,
        'token-invalido',
        'Token inválido o expirado',
        'El Access Token proporcionado no es válido o ha expirado.'
      )
    );
  }
}

function requerirRol(rolRequerido) {
  return (req, _res, next) => {
    if (!req.usuario || req.usuario.rol !== rolRequerido) {
      return next(
        new ErrorProblema(
          403,
          'acceso-denegado',
          'Acceso denegado',
          `Esta operación requiere el rol '${rolRequerido}'.`
        )
      );
    }
    return next();
  };
}

module.exports = {
  autenticarJwt,
  requerirRol,
};
