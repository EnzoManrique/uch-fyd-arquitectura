/**
 * Rutas de administración de usuarios (/v1/usuarios).
 * Accesibles únicamente por usuarios autenticados con rol "admin".
 */

const express = require('express');
const mongoose = require('mongoose');

const Usuario = require('../models/Usuario');
const RefreshToken = require('../models/RefreshToken');
const { autenticarJwt, requerirRol } = require('../middlewares/auth');
const { ErrorProblema } = require('../utils/problemas');
const logger = require('../utils/logger');

const router = express.Router();

// Todas las rutas de /v1/usuarios requieren JWT válido y rol admin
router.use(autenticarJwt, requerirRol('admin'));

// GET /v1/usuarios?estado=inactivo
router.get('/', async (req, res, next) => {
  try {
    const { estado } = req.query;
    const filtro = {};

    if (estado !== undefined) {
      if (estado !== 'activo' && estado !== 'inactivo') {
        throw new ErrorProblema(
          400,
          'filtro-invalido',
          'Parámetro de consulta inválido',
          'El parámetro "estado" debe ser "activo" o "inactivo".'
        );
      }
      filtro.estado = estado;
    }

    const usuarios = await Usuario.find(filtro).sort({ creadoEn: -1 });
    return res.status(200).json(usuarios.map((u) => u.toDto()));
  } catch (err) {
    return next(err);
  }
});

// PATCH /v1/usuarios/:id
router.patch('/:id', async (req, res, next) => {
  try {
    const { id } = req.params;
    const { estado } = req.body || {};

    if (!mongoose.Types.ObjectId.isValid(id)) {
      throw new ErrorProblema(
        400,
        'id-invalido',
        'Identificador de usuario inválido',
        `El identificador "${id}" no tiene un formato válido.`
      );
    }

    if (estado !== 'activo' && estado !== 'inactivo') {
      throw new ErrorProblema(
        400,
        'estado-invalido',
        'Estado inválido',
        'El campo "estado" es obligatorio y debe ser "activo" o "inactivo".'
      );
    }

    const usuario = await Usuario.findById(id);
    if (!usuario) {
      throw new ErrorProblema(
        404,
        'usuario-no-encontrado',
        'Usuario no encontrado',
        `No existe ningún usuario con el identificador ${id}.`
      );
    }

    usuario.estado = estado;
    await usuario.save();

    // Regla crítica de revocación: al desactivar una cuenta se borran todos sus Refresh Tokens
    let tokensEliminados = 0;
    if (estado === 'inactivo') {
      const resultado = await RefreshToken.deleteMany({ usuarioId: usuario._id });
      tokensEliminados = resultado.deletedCount || 0;
    }

    logger.info('Estado de usuario actualizado por administrador', {
      requestId: req.requestId,
      adminId: req.usuario.id,
      usuarioId: usuario._id.toString(),
      nuevoEstado: estado,
      refreshTokensRevocados: tokensEliminados,
    });

    return res.status(200).json(usuario.toDto());
  } catch (err) {
    return next(err);
  }
});

module.exports = router;
