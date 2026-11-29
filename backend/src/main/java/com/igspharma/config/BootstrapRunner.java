package com.igspharma.config;

import com.igspharma.common.tenant.TenantContext;
import com.igspharma.platform.user.PlatformAuthService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Initialisation au démarrage : premier super-administrateur de la console. */
@Slf4j
@Component
@Order(1)
@RequiredArgsConstructor
public class BootstrapRunner implements ApplicationRunner {

    private final PlatformAuthService platformAuth;
    private final AppProperties props;

    @Override
    public void run(ApplicationArguments args) {
        TenantContext.run(TenantContext.system(null, null), () -> platformAuth.bootstrapAdmin(
                props.platform().bootstrapAdminEmail(), props.platform().bootstrapAdminPassword()));
        if (props.platform().bootstrapAdminPassword() == null || props.platform().bootstrapAdminPassword().isBlank()) {
            log.info("Aucun mot de passe d'administrateur initial fourni (PLATFORM_ADMIN_PASSWORD) : création ignorée");
        }
    }
}
