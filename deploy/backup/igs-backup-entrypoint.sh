#!/bin/sh
# Service de sauvegarde : cron chaque jour à BACKUP_CRON (défaut 02:30 UTC, soit 02:30 à Dakar) ; igs-backup ne
# sauvegarde que tous les BACKUP_EVERY_DAYS jours. Au démarrage (chaque déploiement) : une sauvegarde immédiate.
set -eu

echo "${BACKUP_CRON:-30 2 * * *} /usr/local/bin/igs-backup >> /proc/1/fd/1 2>&1" > /etc/crontabs/root

if [ "${BACKUP_ON_START:-true}" = "true" ]; then
  until pg_isready -q; do
    sleep 2
  done
  /usr/local/bin/igs-backup --force || echo "[sauvegarde] la sauvegarde du démarrage a échoué (voir ci-dessus)"
fi

exec crond -f -l 8
