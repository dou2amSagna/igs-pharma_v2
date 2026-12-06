#!/bin/sh
# Santé du conteneur : la dernière sauvegarde réussie date de moins de BACKUP_EVERY_DAYS + 1 jours.
# Un envoi sur le Drive en échec laisse ce repère vieillir : Coolify affiche alors le service « unhealthy ».
m=${BACKUP_DIR:-/backups}/.last-success
[ -f "$m" ] || exit 1
[ $(( $(date +%s) - $(cat "$m") )) -lt $(( (${BACKUP_EVERY_DAYS:-2} + 1) * 86400 )) ]
