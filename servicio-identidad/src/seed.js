/**
 * Seed automático del usuario administrador inicial.
 * Si no existe ningún usuario con rol "admin" en MongoDB, crea uno activo
 * al iniciar el servicio y lo registra en consola.
 */

const bcrypt = require('bcryptjs');
const Usuario = require('./models/Usuario');
const logger = require('./utils/logger');

async function asegurarAdminInicial() {
  const adminExistente = await Usuario.findOne({ rol: 'admin' });
  if (adminExistente) {
    logger.info('Usuario administrador ya existente en MongoDB', {
      email: adminExistente.email,
      estado: adminExistente.estado,
    });
    return;
  }

  const email = (process.env.ADMIN_SEED_EMAIL || 'admin@uchfyd.com').trim().toLowerCase();
  const password = process.env.ADMIN_SEED_PASSWORD || 'Admin123!';
  const nombre = process.env.ADMIN_SEED_NOMBRE || 'Administrador UCH-FyD';

  const passwordHash = await bcrypt.hash(password, 10);
  const admin = await Usuario.create({
    nombre,
    email,
    passwordHash,
    rol: 'admin',
    estado: 'activo',
  });

  logger.info('Seed automático: usuario administrador inicial creado', {
    usuarioId: admin._id.toString(),
    email: admin.email,
    passwordInicial: password,
    rol: admin.rol,
    estado: admin.estado,
  });
}

module.exports = { asegurarAdminInicial };
