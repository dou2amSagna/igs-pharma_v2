# PostgreSQL d'IGS Pharma : le script de création des rôles est intégré à l'image.
# Pas de montage depuis le dépôt : Coolify ne copie sur le serveur que le docker-compose.yml.
FROM postgres:16-alpine
COPY --chmod=755 01-init-roles.sh /docker-entrypoint-initdb.d/01-init-roles.sh
