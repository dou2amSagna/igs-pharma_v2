#!/bin/sh
# Clés S3 lues dans l'environnement (S3_ACCESS_KEY / S3_SECRET_KEY, les mêmes que celles de l'API) :
# la production a ses propres clés, jamais celles du dépôt. Sans variable, valeurs de développement.
set -e
ACCESS="${S3_ACCESS_KEY:-igs-access-key}"
SECRET="${S3_SECRET_KEY:-igs-secret-key-change-me}"
case "$ACCESS$SECRET" in
  *\"*|*\\*) echo "S3_ACCESS_KEY / S3_SECRET_KEY : guillemets et barres obliques inverses interdits" >&2; exit 1 ;;
esac
mkdir -p /etc/seaweedfs
cat > /etc/seaweedfs/s3.json <<EOF
{
  "identities": [
    {
      "name": "igs-api",
      "credentials": [{ "accessKey": "$ACCESS", "secretKey": "$SECRET" }],
      "actions": ["Admin", "Read", "Write", "List", "Tagging"]
    }
  ]
}
EOF
exec /entrypoint.sh "$@"
