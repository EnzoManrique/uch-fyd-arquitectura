/**
 * Rutas de Autenticación (/v1/auth).
 * Implementa el patrón Doble Token (ADR 1, ADR 3):
 * - Access Token: JWT firmado con RS256, vigencia 15 minutos (900s), claims sub, name, rol y header kid.
 * - Refresh Token: token opaco de 7 días persistido en MongoDB para permitir revocación.
 */

const crypto = require('crypto');
const express = require('express');
const bcrypt = require('bcryptjs');
const jwt = require('jsonwebtoken');

const Usuario = require('../models/Usuario');
const RefreshToken = require('../models/RefreshToken');
const { obtenerClavePrivada, obtenerKid } = require('../config/claves');
const { autenticarJwt } = require('../middlewares/auth');
const { ErrorProblema } = require('../utils/problemas');
const logger = require('../utils/logger');

const router = express.Router();

const ACCESS_TOKEN_TTL_SEGUNDOS = 15 * 60; // 15 minutos
const REFRESH_TOKEN_TTL_MS = 7 * 24 * 60 * 60 * 1000; // 7 días
const EMAIL_REGEX = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

function firmarAccessToken(usuario) {
  return jwt.sign(
    {
      sub: usuario._id.toString(),
      name: usuario.nombre,
      rol: usuario.rol,
    },
    obtenerClavePrivada(),
    {
      algorithm: 'RS256',
      expiresIn: ACCESS_TOKEN_TTL_SEGUNDOS,
      keyid: obtenerKid(),
    }
  );
}

// POST /v1/auth/registro
router.post('/registro', async (req, res, next) => {
  try {
    const { nombre, email, password } = req.body || {};

    if (!nombre || typeof nombre !== 'string' || nombre.trim().length < 2 || nombre.trim().length > 100) {
      throw new ErrorProblema(
        400,
        'datos-invalidos',
        'Datos de registro inválidos',
        'El campo "nombre" es obligatorio y debe tener entre 2 y 100 caracteres.'
      );
    }

    if (!email || typeof email !== 'string' || !EMAIL_REGEX.test(email.trim())) {
      throw new ErrorProblema(
        400,
        'datos-invalidos',
        'Datos de registro inválidos',
        'El campo "email" es obligatorio y debe tener un formato válido.'
      );
    }

    if (!password || typeof password !== 'string' || password.length < 8 || password.length > 100) {
      throw new ErrorProblema(
        400,
        'datos-invalidos',
        'Datos de registro inválidos',
        'El campo "password" es obligatorio y debe tener entre 8 y 100 caracteres.'
      );
    }

    const emailNormalizado = email.trim().toLowerCase();
    const existente = await Usuario.findOne({ email: emailNormalizado });
    if (existente) {
      throw new ErrorProblema(
        409,
        'email-duplicado',
        'Correo electrónico ya registrado',
        `Ya existe una cuenta registrada con el correo ${emailNormalizado}.`
      );
    }

    const passwordHash = await bcrypt.hash(password, 10);
    const nuevoUsuario = await Usuario.create({
      nombre: nombre.trim(),
      email: emailNormalizado,
      passwordHash,
      rol: 'cliente',
      estado: 'inactivo',
    });

    logger.info('Nuevo usuario registrado en estado inactivo', {
      requestId: req.requestId,
      usuarioId: nuevoUsuario._id.toString(),
      email: nuevoUsuario.email,
    });

    return res.status(201).json(nuevoUsuario.toDto());
  } catch (err) {
    return next(err);
  }
});

// POST /v1/auth/login
router.post('/login', async (req, res, next) => {
  try {
    const { email, password } = req.body || {};

    if (!email || typeof email !== 'string' || !password || typeof password !== 'string') {
      throw new ErrorProblema(
        400,
        'datos-invalidos',
        'Datos de inicio de sesión inválidos',
        'Los campos "email" y "password" son obligatorios.'
      );
    }

    const usuario = await Usuario.findOne({ email: email.trim().toLowerCase() });
    if (!usuario) {
      throw new ErrorProblema(
        401,
        'credenciales-invalidas',
        'Credenciales inválidas',
        'El correo electrónico o la contraseña son incorrectos.'
      );
    }

    const passwordValida = await bcrypt.compare(password, usuario.passwordHash);
    if (!passwordValida) {
      throw new ErrorProblema(
        401,
        'credenciales-invalidas',
        'Credenciales inválidas',
        'El correo electrónico o la contraseña son incorrectos.'
      );
    }

    if (usuario.estado !== 'activo') {
      throw new ErrorProblema(
        403,
        'cuenta-inactiva',
        'Cuenta inactiva',
        'Tu cuenta aún no fue activada o fue desactivada por un administrador.'
      );
    }

    const accessToken = firmarAccessToken(usuario);
    const refreshToken = crypto.randomBytes(48).toString('hex');

    await RefreshToken.create({
      token: refreshToken,
      usuarioId: usuario._id,
      expiraEn: new Date(Date.now() + REFRESH_TOKEN_TTL_MS),
    });

    logger.info('Inicio de sesión exitoso', {
      requestId: req.requestId,
      usuarioId: usuario._id.toString(),
      rol: usuario.rol,
    });

    return res.status(200).json({
      accessToken,
      refreshToken,
      tokenType: 'Bearer',
      expiresIn: ACCESS_TOKEN_TTL_SEGUNDOS,
      usuario: usuario.toDto(),
    });
  } catch (err) {
    return next(err);
  }
});

// POST /v1/auth/refresh
router.post('/refresh', async (req, res, next) => {
  try {
    const { refreshToken } = req.body || {};

    if (!refreshToken || typeof refreshToken !== 'string') {
      throw new ErrorProblema(
        400,
        'datos-invalidos',
        'Refresh Token faltante',
        'El campo "refreshToken" es obligatorio.'
      );
    }

    const registroToken = await RefreshToken.findOne({ token: refreshToken });
    if (!registroToken) {
      throw new ErrorProblema(
        401,
        'refresh-token-invalido',
        'Refresh Token inválido o revocado',
        'El Refresh Token no existe o ya fue revocado.'
      );
    }

    if (registroToken.expiraEn < new Date()) {
      await RefreshToken.deleteOne({ _id: registroToken._id });
      throw new ErrorProblema(
        401,
        'refresh-token-expirado',
        'Refresh Token expirado',
        'La sesión expiró. Debe iniciar sesión nuevamente.'
      );
    }

    const usuario = await Usuario.findById(registroToken.usuarioId);
    if (!usuario) {
      await RefreshToken.deleteOne({ _id: registroToken._id });
      throw new ErrorProblema(
        401,
        'usuario-inexistente',
        'Usuario no encontrado',
        'El usuario asociado al token ya no existe.'
      );
    }

    if (usuario.estado !== 'activo') {
      await RefreshToken.deleteMany({ usuarioId: usuario._id });
      throw new ErrorProblema(
        403,
        'cuenta-inactiva',
        'Cuenta inactiva',
        'La cuenta se encuentra inactiva y no puede renovar sesiones.'
      );
    }

    const nuevoAccessToken = firmarAccessToken(usuario);

    logger.info('Access Token renovado mediante Refresh Token', {
      requestId: req.requestId,
      usuarioId: usuario._id.toString(),
    });

    return res.status(200).json({
      accessToken: nuevoAccessToken,
      refreshToken: registroToken.token,
      tokenType: 'Bearer',
      expiresIn: ACCESS_TOKEN_TTL_SEGUNDOS,
      usuario: usuario.toDto(),
    });
  } catch (err) {
    return next(err);
  }
});

// POST /v1/auth/logout
router.post('/logout', autenticarJwt, async (req, res, next) => {
  try {
    const { refreshToken } = req.body || {};

    if (!refreshToken || typeof refreshToken !== 'string') {
      throw new ErrorProblema(
        400,
        'datos-invalidos',
        'Refresh Token faltante',
        'El campo "refreshToken" es obligatorio para cerrar sesión.'
      );
    }

    await RefreshToken.deleteOne({
      token: refreshToken,
      usuarioId: req.usuario.id,
    });

    logger.info('Sesión cerrada y Refresh Token revocado', {
      requestId: req.requestId,
      usuarioId: req.usuario.id,
    });

    return res.status(204).send();
  } catch (err) {
    return next(err);
  }
});

module.exports = router;
