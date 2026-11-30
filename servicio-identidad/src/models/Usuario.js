/**
 * Modelo de Usuario en MongoDB (colección: usuarios).
 * Por defecto todo usuario nuevo se crea con rol "cliente" y estado "inactivo"
 * hasta que un administrador lo habilite (flujo de negocio UCH-FyD).
 */

const mongoose = require('mongoose');

const usuarioSchema = new mongoose.Schema(
  {
    nombre: {
      type: String,
      required: true,
      trim: true,
      minlength: 2,
      maxlength: 100,
    },
    email: {
      type: String,
      required: true,
      unique: true,
      lowercase: true,
      trim: true,
    },
    passwordHash: {
      type: String,
      required: true,
    },
    rol: {
      type: String,
      enum: ['cliente', 'admin'],
      default: 'cliente',
    },
    estado: {
      type: String,
      enum: ['activo', 'inactivo'],
      default: 'inactivo',
    },
    creadoEn: {
      type: Date,
      default: Date.now,
    },
  },
  {
    collection: 'usuarios',
    versionKey: false,
  }
);

// Proyección DTO fiel al esquema UsuarioResponse del contrato identidad-v1.yaml
usuarioSchema.methods.toDto = function toDto() {
  return {
    id: this._id.toString(),
    nombre: this.nombre,
    email: this.email,
    rol: this.rol,
    estado: this.estado,
    creadoEn: this.creadoEn.toISOString(),
  };
};

module.exports = mongoose.model('Usuario', usuarioSchema);
