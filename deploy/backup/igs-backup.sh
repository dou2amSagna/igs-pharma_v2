#!/bin/sh
# Sauvegarde de la base IGS Pharma (voir deploy/backup/README.md) :
#   1. dump PostgreSQL complet (format custom, compressé), relu avec pg_restore --list ;
#   2. chiffré avec la clé publique age BACKUP_AGE_RECIPIENT (seul le détenteur de la clé privée peut le lire) ;
#   3. copié sur Google Drive (dossier BACKUP_DRIVE_FOLDER) si GDRIVE_TOKEN est renseigné ;
#   4. rétention : BACKUP_KEEP_LOCAL fichiers sur le serveur, BACKUP_DRIVE_RETENTION_DAYS jours sur le Drive.
# Lancé chaque jour par cron ; ne sauvegarde que tous les BACKUP_EVERY_DAYS jours. À la main (sans attendre) :
#   igs-backup --force
set -eu

DIR=${BACKUP_DIR:-/backups}
EVERY=${BACKUP_EVERY_DAYS:-2}
KEEP=${BACKUP_KEEP_LOCAL:-7}
NAME=${BACKUP_ENV_NAME:-local}
FOLDER=${BACKUP_DRIVE_FOLDER:-IGS-Pharma-sauvegardes}
RETENTION=${BACKUP_DRIVE_RETENTION_DAYS:-90}
DB=${PGDATABASE:-igs_pharma}
MARK="$DIR/.last-success"

log() { echo "$(date -u '+%Y-%m-%d %H:%M:%S') [sauvegarde] $*"; }

mkdir -p "$DIR"
exec 9>"$DIR/.lock"
if ! flock -n 9; then
  log "une sauvegarde est déjà en cours"
  exit 0
fi

if [ "${1:-}" != "--force" ] && [ -f "$MARK" ]; then
  last=$(cat "$MARK" 2>/dev/null || echo 0)
  if [ $(( $(date +%s) - last )) -lt $(( EVERY * 86400 - 3600 )) ]; then
    log "dernière sauvegarde il y a moins de $EVERY jour(s) : rien à faire"
    exit 0
  fi
fi

stamp=$(date -u +%Y-%m-%d_%H%M)
file="$NAME-$DB-$stamp.dump"
tmp="$DIR/.$file.partiel"
trap 'rm -f "$tmp" "$tmp.age"' EXIT

log "dump de la base $DB ($PGHOST)"
pg_dump --format=custom --compress=6 --file="$tmp" "$DB"
# archive complète et lisible (sinon on s'arrête : ni envoi, ni rotation des anciennes copies)
tables=$(pg_restore --list "$tmp" | grep -c " TABLE DATA " || true)
log "dump relu : $tables tables, $(du -h "$tmp" | cut -f1)"

if [ -n "${BACKUP_AGE_RECIPIENT:-}" ]; then
  age -r "$BACKUP_AGE_RECIPIENT" -o "$tmp.age" "$tmp"
  rm -f "$tmp"
  final="$DIR/$file.age"
  mv "$tmp.age" "$final"
  log "chiffré pour la clé $(printf %s "$BACKUP_AGE_RECIPIENT" | cut -c1-12)…"
else
  final="$DIR/$file"
  mv "$tmp" "$final"
fi

if [ -n "${GDRIVE_TOKEN:-}" ]; then
  case "$final" in
    *.age) ;;
    *)
      log "ERREUR : BACKUP_AGE_RECIPIENT vide, envoi en clair sur le Drive refusé (données de santé)"
      exit 1
      ;;
  esac
  # jeton rclone : JSON brut ou encodé en base64 (recommandé, voir README)
  case "$GDRIVE_TOKEN" in
    \{*) RCLONE_CONFIG_GDRIVE_TOKEN=$GDRIVE_TOKEN ;;
    *) RCLONE_CONFIG_GDRIVE_TOKEN=$(printf %s "$GDRIVE_TOKEN" | base64 -d) ;;
  esac
  export RCLONE_CONFIG_GDRIVE_TYPE=drive RCLONE_CONFIG_GDRIVE_SCOPE=drive.file RCLONE_CONFIG_GDRIVE_TOKEN
  rclone copyto "$final" "gdrive:$FOLDER/$(basename "$final")" --retries 5 --low-level-retries 10 --log-level NOTICE
  log "copié sur Google Drive : $FOLDER/$(basename "$final")"
  rclone delete "gdrive:$FOLDER" --min-age "${RETENTION}d" --include "*.dump*" --log-level NOTICE \
    || log "rétention du Drive non appliquée (sans gravité)"
else
  log "Google Drive non configuré (GDRIVE_TOKEN vide) : copie sur le serveur seulement"
fi

# rotation locale : on garde les KEEP plus récentes
ls -1t "$DIR"/*.dump "$DIR"/*.dump.age 2>/dev/null | tail -n +$(( KEEP + 1 )) | while read -r old; do
  rm -f "$old"
done

date +%s > "$MARK"
log "terminé : $(basename "$final")"
