package com.igspharma.media;

import com.igspharma.config.AppProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class StorageConfig {

    @Bean
    public StorageService storageService(AppProperties props) {
        AppProperties.Storage cfg = props.storage();
        if ("s3".equalsIgnoreCase(cfg.type())) {
            return new S3StorageService(cfg);
        }
        return new FileSystemStorageService(cfg.fsPath());
    }
}
