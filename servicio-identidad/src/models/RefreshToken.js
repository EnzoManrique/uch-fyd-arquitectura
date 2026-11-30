/**
 * Modelo de RefreshToken en MongoDB (colección: refresh_tokens).
 * Persistir los refresh tokens permite revocar sesiones de inmediato al hacer
 * logout o cuando un administrador desactiva una cuenta (ADR 1 / ADR 3).
 */

const mongoose = require('mongoose');

const refreshTokenSchema = new mongoose.Schema(
  {
    token: {
      type: String,
      required: true,
      unique: true,
      index: true,
    },
    usuarioId: {
      type: mongoose.Schema.Types.ObjectId,
      ref: 'Usuario',
      required: true,
      index: true,
    },
    expiraEn: {
      type: Date,
      required: true,
    },
    creadoEn: {
      type: Date,
      default: Date.now,
    },
  },
  {
    collection: 'refresh_tokens',
    versionKey: false,
  }
);

// Índice TTL: MongoDB elimina automáticamente los documentos cuando llega expiraEn
refreshTokenSchema.index({ expiraEn: 1 }, { expireAfterSeconds: 0 });

module.exports = mongoose.model('RefreshToken', refreshTokenSchema);
