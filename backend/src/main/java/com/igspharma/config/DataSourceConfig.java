package com.igspharma.config;

import com.igspharma.common.tenant.TenantAwareDataSource;
import com.igspharma.common.tenant.TenantContext;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.AuditorAware;

import javax.sql.DataSource;
import java.util.Optional;

@Configuration
public class DataSourceConfig {

    /** Enveloppe le pool de connexions applicatif pour appliquer le contexte RLS. */
    @Bean
    public static BeanPostProcessor tenantAwareDataSourcePostProcessor() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (bean instanceof DataSource ds && !(bean instanceof TenantAwareDataSource)
                        && "dataSource".equals(beanName)) {
                    return new TenantAwareDataSource(ds);
                }
                return bean;
            }
        };
    }

    /** Renseigne created_by / updated_by à partir de l'acteur courant. */
    @Bean
    public AuditorAware<String> auditorAware() {
        return () -> Optional.of(TenantContext.actorName());
    }
}
