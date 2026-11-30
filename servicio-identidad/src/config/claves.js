/**
 * Gestión del par de claves RSA (RS256) y publicación en formato JWKS.
 *
 * - Usa el módulo nativo `crypto` de Node.js (sin dependencias externas).
 * - Si no existen claves en disco (KEYS_DIR), genera un par RSA de 2048 bits
 *   y un identificador único `kid` al iniciar el servicio.
 * - Expone la clave pública en formato JWK Set para `GET /.well-known/jwks.json`,
 *   que luego consumen el API Gateway y el Servicio de Ventas (ADR 1, ADR 3, ADR 4).
 */

const crypto = require('crypto');
const fs = require('fs');
const path = require('path');
const logger = require('../utils/logger');

const KEYS_DIR = process.env.KEYS_DIR || path.join(__dirname, '..', '..', 'keys');
const RUTA_PRIVADA = path.join(KEYS_DIR, 'private.pem');
const RUTA_PUBLICA = path.join(KEYS_DIR, 'public.pem');
const RUTA_KID = path.join(KEYS_DIR, 'kid.txt');

let clavePrivadaPem = null;
let clavePublicaPem = null;
let kidActual = null;
let jwksCache = null;

function inicializarClaves() {
  if (!fs.existsSync(KEYS_DIR)) {
    fs.mkdirSync(KEYS_DIR, { recursive: true });
  }

  if (fs.existsSync(RUTA_PRIVADA) && fs.existsSync(RUTA_PUBLICA) && fs.existsSync(RUTA_KID)) {
    clavePrivadaPem = fs.readFileSync(RUTA_PRIVADA, 'utf8');
    clavePublicaPem = fs.readFileSync(RUTA_PUBLICA, 'utf8');
    kidActual = fs.readFileSync(RUTA_KID, 'utf8').trim();
    logger.info('Claves RSA RS256 cargadas desde disco', { kid: kidActual });
  } else {
    // Generación de par RSA 2048 bits para firma asimétrica RS256
    const { privateKey, publicKey } = crypto.generateKeyPairSync('rsa', {
      modulusLength: 2048,
      publicKeyEncoding: { type: 'spki', format: 'pem' },
      privateKeyEncoding: { type: 'pkcs8', format: 'pem' },
    });

    clavePrivadaPem = privateKey;
    clavePublicaPem = publicKey;
    kidActual = `uch-fyd-rsa-${crypto.randomBytes(6).toString('hex')}`;

    fs.writeFileSync(RUTA_PRIVADA, clavePrivadaPem, { mode: 0o600 });
    fs.writeFileSync(RUTA_PUBLICA, clavePublicaPem, { mode: 0o644 });
    fs.writeFileSync(RUTA_KID, kidActual, { mode: 0o644 });
    logger.info('Par de claves RSA RS256 generado automáticamente', { kid: kidActual });
  }

  // Exportar clave pública a formato JWK estándar (incluye kty, n, e)
  const jwkPublico = crypto.createPublicKey(clavePublicaPem).export({ format: 'jwk' });
  jwksCache = {
    keys: [
      {
        kty: jwkPublico.kty,
        use: 'sig',
        alg: 'RS256',
        kid: kidActual,
        n: jwkPublico.n,
        e: jwkPublico.e,
      },
    ],
  };
}

function obtenerClavePrivada() {
  return clavePrivadaPem;
}

function obtenerClavePublica() {
  return clavePublicaPem;
}

function obtenerKid() {
  return kidActual;
}

function obtenerJwks() {
  return jwksCache;
}

module.exports = {
  inicializarClaves,
  obtenerClavePrivada,
  obtenerClavePublica,
  obtenerKid,
  obtenerJwks,
};
