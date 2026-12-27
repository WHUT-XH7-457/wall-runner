package com.wallrunner.client.config;

import com.wallrunner.client.settings.ClientSettings;
import com.wallrunner.client.settings.PreferencesSettingsRepository;
import com.wallrunner.client.settings.SettingsRepository;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;

/** 客户端 Spring 配置：本地设置仓储与单例 ClientSettings。 */
@Configuration
@ComponentScan(basePackages = "com.wallrunner.client")
@PropertySource("classpath:client.properties")
public class ClientSpringConfig {
    @Bean
    public SettingsRepository settingsRepository() {
        return new PreferencesSettingsRepository();
    }

    @Bean
    public ClientSettings clientSettings(SettingsRepository repository) {
        return repository.load();
    }
}
