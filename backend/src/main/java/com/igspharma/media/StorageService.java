package com.igspharma.media;

import java.io.InputStream;

/** Stockage des fichiers binaires (S3 / MinIO en staging et production, disque local en développement). */
public interface StorageService {

    void put(String key, InputStream content, long size, String contentType);

    InputStream get(String key);

    void delete(String key);
}
