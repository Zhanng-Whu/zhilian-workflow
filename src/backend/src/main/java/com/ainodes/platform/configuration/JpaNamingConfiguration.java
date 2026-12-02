package com.ainodes.platform.configuration;

import org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy;
import org.hibernate.cfg.AvailableSettings;
import org.springframework.boot.autoconfigure.orm.jpa.HibernatePropertiesCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class JpaNamingConfiguration {

    @Bean
    HibernatePropertiesCustomizer physicalNamingStrategyCustomizer() {
        return properties -> properties.put(
            AvailableSettings.PHYSICAL_NAMING_STRATEGY,
            new CamelCaseToUnderscoresNamingStrategy()
        );
    }
}
