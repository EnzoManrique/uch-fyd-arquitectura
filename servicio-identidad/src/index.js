/**
 * Punto de entrada del Servicio de Identidad (Node.js + Express + MongoDB - Restricción R1).
 * Expone:
 *  - GET  /health
 *  - GET  /.well-known/jwks.json
 *  - POST /v1/auth/registro
 *  - POST /v1/auth/login
 *  - POST /v1/auth/refresh
 *  - POST /v1/auth/logout
 *  - GET  /v1/usuarios
 *  - PATCH /v1/usuarios/:id
 */

const express = require('express');
const mongoose = require('mongoose');

const { inicializarClaves, obtenerJwks } = require('./config/claves');
const { asegurarAdminInicial } = require('./seed');
const requestIdMiddleware = require('./middlewares/requestId');
const { middlewareNoEncontrado, middlewareErrores } = require('./utils/problemas');
const logger = require('./utils/logger');

const authRoutes = require('./routes/auth.routes');
const usuariosRoutes = require('./routes/usuarios.routes');

const PORT = Number(process.env.PORT || 3001);
const MONGO_URI =
  process.env.MONGO_URI ||
  'mongodb://identidad_admin:identidad_pass_dev@mongo:27017/uch_fyd_identidad?authSource=admin';

async function iniciar() {
  // 1. Generar o cargar par de claves RSA (RS256) y preparar JWKS
  inicializarClaves();

  // 2. Conectar a MongoDB (persistencia exclusiva de Identidad - R1)
  await mongoose.connect(MONGO_URI);
  logger.info('Conexión a MongoDB establecida correctamente');

  // 3. Ejecutar seed automático del administrador inicial
  await asegurarAdminInicial();

  // 4. Configurar servidor HTTP Express
  const app = express();
  app.disable('x-powered-by');
  app.use(requestIdMiddleware);
  app.use(express.json());

  // Health check simple
  app.get('/health', (_req, res) => {
    const mongoConectado = mongoose.connection.readyState === 1;
    return res.status(mongoConectado ? 200 : 503).json({
      status: mongoConectado ? 'ok' : 'degraded',
      service: 'servicio-identidad',
      mongo: mongoConectado ? 'connected' : 'disconnected',
      timestamp: new Date().toISOString(),
    });
  });

  // Publicación de clave pública en formato JWKS con Cache-Control (ADR 1, ADR 3, ADR 4)
  app.get('/.well-known/jwks.json', (_req, res) => {
    res.setHeader('Cache-Control', 'public, max-age=3600');
    return res.status(200).json(obtenerJwks());
  });

  // Rutas versionadas /v1
  app.use('/v1/auth', authRoutes);
  app.use('/v1/usuarios', usuariosRoutes);

  // Manejo uniforme de 404 y errores en formato RFC 9457 (application/problem+json)
  app.use(middlewareNoEncontrado);
  app.use(middlewareErrores);

  app.listen(PORT, () => {
    logger.info('Servicio de Identidad escuchando', { port: PORT });
  });
}

iniciar().catch((err) => {
  logger.error('Error fatal al iniciar el Servicio de Identidad', {
    error: err.message,
    stack: err.stack,
  });
  process.exit(1);
});
