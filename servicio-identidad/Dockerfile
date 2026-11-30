FROM node:20-alpine

WORKDIR /app

# Instalar solo dependencias de producción
COPY package.json ./
RUN npm install --omit=dev

# Copiar código fuente
COPY src ./src

# Directorio para persistir las claves RSA generadas
RUN mkdir -p /app/keys

EXPOSE 3001

CMD ["node", "src/index.js"]
