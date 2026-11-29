# Stockage S3 (SeaweedFS) : la configuration des clés est intégrée à l'image.
# Pas de montage depuis le dépôt : Coolify ne copie sur le serveur que le docker-compose.yml.
FROM chrislusf/seaweedfs:4.55
COPY s3.json /etc/seaweedfs/s3.json
