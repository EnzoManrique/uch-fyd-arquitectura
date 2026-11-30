# Imagen liviana de Nginx para servir el Frontend SPA estático (HTML5 + CSS3 + JS Vanilla)
FROM nginx:alpine

COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY index.html styles.css api.js app.js /usr/share/nginx/html/
COPY assets/ /usr/share/nginx/html/assets/

EXPOSE 80
