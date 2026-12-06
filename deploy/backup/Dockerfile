# Sauvegarde de la base IGS Pharma : pg_dump (même version majeure que le serveur), chiffrement age, envoi sur
# Google Drive avec rclone. Scripts intégrés à l'image : Coolify ne copie sur le serveur que le docker-compose.yml.
FROM postgres:16-alpine
RUN apk add --no-cache age rclone tzdata
COPY --chmod=755 igs-backup.sh /usr/local/bin/igs-backup
COPY --chmod=755 igs-backup-health.sh /usr/local/bin/igs-backup-health
COPY --chmod=755 igs-backup-entrypoint.sh /usr/local/bin/igs-backup-entrypoint
VOLUME /backups
ENTRYPOINT ["/usr/local/bin/igs-backup-entrypoint"]
