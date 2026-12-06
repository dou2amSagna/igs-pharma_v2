# Stockage S3 (SeaweedFS). Les clés sont écrites au démarrage à partir de S3_ACCESS_KEY / S3_SECRET_KEY
# (igs-entrypoint.sh) : chaque environnement a les siennes. Pas de montage depuis le dépôt : Coolify ne copie
# sur le serveur que le docker-compose.yml.
FROM chrislusf/seaweedfs:4.55
COPY s3.json /etc/seaweedfs/s3.json
COPY igs-entrypoint.sh /igs-entrypoint.sh
RUN chmod +x /igs-entrypoint.sh
ENTRYPOINT ["/igs-entrypoint.sh"]
