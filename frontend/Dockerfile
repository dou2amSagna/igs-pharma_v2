# syntax=docker/dockerfile:1.7
# =====================================================================
# IGS Pharma - front (Vue 3) : image multi-étapes
#   1. build   : npm ci + vite build (VITE_* lus au moment de la compilation)
#   2. runtime : nginx non root ; sert le front et relaie /api vers l'API (même origine :
#                pas de CORS, cookie de session SameSite=Strict valide)
# =====================================================================
FROM node:20-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .
# Front et API sur le même domaine : VITE_API_URL vide (appels relatifs /api/v1)
ARG VITE_API_URL=
ARG VITE_SUPPORT_NAME="Assistance IGS Pharma"
ARG VITE_SUPPORT_WHATSAPP=
ARG VITE_SUPPORT_PHONE=
ARG VITE_SUPPORT_EMAIL=
ARG VITE_SUPPORT_HOURS="Lundi au samedi, 8 h - 20 h"
ENV VITE_API_URL=$VITE_API_URL VITE_SUPPORT_NAME=$VITE_SUPPORT_NAME VITE_SUPPORT_WHATSAPP=$VITE_SUPPORT_WHATSAPP \
    VITE_SUPPORT_PHONE=$VITE_SUPPORT_PHONE VITE_SUPPORT_EMAIL=$VITE_SUPPORT_EMAIL VITE_SUPPORT_HOURS=$VITE_SUPPORT_HOURS
RUN npm run build

FROM nginxinc/nginx-unprivileged:1.27-alpine
# correctifs de sécurité des paquets système (OpenSSL, brotli…) publiés après l'image de base
USER root
RUN apk upgrade --no-cache
USER 101
COPY deploy/nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=5s --start-period=10s --retries=5 \
    CMD wget -qO- http://127.0.0.1:8080/healthz || exit 1
