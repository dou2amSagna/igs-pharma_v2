# Sauvegarde de la base (service `backup`)

Le service `backup` du `docker-compose.yml` fait :

1. un dump complet de PostgreSQL (`pg_dump`, format custom compressé), relu avec `pg_restore --list` ;
2. son chiffrement avec une **clé publique age** : le serveur ne peut pas relire ses propres sauvegardes, seul le
   détenteur de la clé privée le peut ;
3. sa copie sur **Google Drive**, dossier `IGS-Pharma-sauvegardes`, avec rclone ;
4. la rétention : 7 copies sur le serveur (volume `backups`), 90 jours sur le Drive (puis corbeille du Drive).

**Cadence.** La sauvegarde a lieu tous les 2 jours à 02:30 UTC (02:30 à Dakar), et aussi à chaque déploiement.
La cron passe chaque jour, mais le script ne sauvegarde que si la dernière réussite date de 2 jours.

**Sans configuration** (développement, CI, staging), la copie reste dans le volume du serveur. Si `GDRIVE_TOKEN` est
renseigné mais `BACKUP_AGE_RECIPIENT` est vide, l'envoi est **refusé** : des données de santé ne partent pas en clair.

**Surveillance.** Le conteneur passe à « unhealthy » si aucune sauvegarde n'a réussi depuis 3 jours. Coolify
l'affiche, et peut l'envoyer par mail ou Telegram si ses notifications sont activées. Le journal est dans les logs du
service `backup`.

## Mise en place en production (une seule fois)

Sur le poste de l'administrateur (Windows, PowerShell) :

```powershell
winget install FiloSottile.age
winget install Rclone.Rclone
# rouvrir PowerShell, puis :

# 1. Clé de chiffrement. Garder igs-sauvegardes.key dans le gestionnaire de mots de passe ET sur une clé USB :
#    sans elle, les sauvegardes sont illisibles.
age-keygen -o "$HOME\igs-sauvegardes.key"
#    -> affiche « Public key: age1... » : c'est BACKUP_AGE_RECIPIENT (pas secrète)

# 2. Accès au Drive (ouvre le navigateur ; accès limité aux fichiers créés par rclone : scope drive.file)
rclone config create gdrive drive scope=drive.file
rclone mkdir gdrive:IGS-Pharma-sauvegardes

# 3. Jeton pour Coolify, copié dans le presse-papiers sans l'afficher
[Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes((rclone config dump | ConvertFrom-Json).gdrive.token)) | Set-Clipboard
```

Dans Coolify, ressource de **production**, onglet *Environment Variables* :

| Variable | Valeur |
|---|---|
| `BACKUP_ENV_NAME` | `production` (préfixe des fichiers) |
| `BACKUP_AGE_RECIPIENT` | la clé publique `age1...` |
| `GDRIVE_TOKEN` | le contenu du presse-papiers (secret) |
| `BACKUP_EVERY_DAYS` | `2` (défaut) |

Ensuite, redéployer. La sauvegarde du démarrage doit apparaître sur le Drive :
`IGS-Pharma-sauvegardes/production-igs_pharma-AAAA-MM-JJ_HHMM.dump.age`.

Pour lancer une sauvegarde à la main, ouvrir le terminal Coolify du service `backup` et exécuter `igs-backup --force`.

## Restauration

```powershell
# sur le poste : déchiffrer la sauvegarde téléchargée du Drive
age -d -i "$HOME\igs-sauvegardes.key" -o restaure.dump production-igs_pharma-2026-12-08_0230.dump.age
```

**Contrôle sans risque.** Restaurer dans une base à part, sur le serveur ou sur un PostgreSQL 16 local :

```sh
createdb -U postgres igs_controle
pg_restore -U postgres -d igs_controle restaure.dump
psql -U postgres -d igs_controle -c "select count(*) from sales"
dropdb -U postgres igs_controle
```

**Remplacement de la base de production** (sinistre) :

1. Arrêter le service `api`.
2. `dropdb -U postgres igs_pharma`.
3. `pg_restore -U postgres --create -d postgres restaure.dump`. Les rôles `igs_owner` et `igs_app` existent déjà
   dans le conteneur postgres.
4. Redémarrer `api`.

La CI fait ce parcours à chaque exécution : dump chiffré, déchiffrement, restauration dans une base de contrôle, puis
lecture des ventes.

Les fichiers joints (S3, volume `s3data`) ne sont pas dans ce dump.
