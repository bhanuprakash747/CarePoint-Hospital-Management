package com.hospital.management;

import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.Profiles;

import java.util.LinkedHashMap;
import java.util.Map;

/** Pins schema management settings before auto-configuration creates the datasource or JPA. */
public class SafeStartupInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {
    @Override
    public void initialize(ConfigurableApplicationContext context) {
        var environment = context.getEnvironment();
        if (!environment.acceptsProfiles(Profiles.of("safe-startup"))) return;
        Map<String, String> jpa = Binder.get(environment).bind("spring.jpa.properties",
                Bindable.mapOf(String.class, String.class)).orElse(Map.of());
        if (jpa.keySet().stream().anyMatch(key -> key.contains("schema-generation") || key.contains("hbm2ddl")
                && !key.equals("hibernate.hbm2ddl.auto"))) {
            throw new IllegalStateException("Safe startup does not allow custom schema-generation settings.");
        }
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("spring.jpa.hibernate.ddl-auto", "validate");
        settings.put("spring.jpa.properties.hibernate.hbm2ddl.auto", "validate");
        settings.put("spring.jpa.generate-ddl", false);
        settings.put("spring.sql.init.mode", "never");
        settings.put("spring.flyway.enabled", false);
        settings.put("spring.liquibase.enabled", false);
        environment.getPropertySources().addFirst(new MapPropertySource("carepointSafeStartup", settings));
    }
}
