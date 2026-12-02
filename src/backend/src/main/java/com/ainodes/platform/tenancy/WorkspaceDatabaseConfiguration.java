package com.ainodes.platform.tenancy;

import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.flyway.FlywayDataSource;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.boot.context.properties.ConfigurationProperties;
import com.zaxxer.hikari.HikariDataSource;

@Configuration
public class WorkspaceDatabaseConfiguration {
    @Bean @ConfigurationProperties("spring.datasource")
    public DataSourceProperties workspaceDatabaseProperties() { return new DataSourceProperties(); }

    @Bean(destroyMethod = "close")
    public HikariDataSource runtimePool(@Qualifier("workspaceDatabaseProperties") DataSourceProperties properties) {
        HikariDataSource pool = properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
        pool.setPoolName("workspace-runtime");
        return pool;
    }

    @Bean @Primary
    public DataSource dataSource(@Qualifier("runtimePool") HikariDataSource pool) {
        return new WorkspaceDataSource(pool);
    }

    @Bean(destroyMethod = "close") @FlywayDataSource
    public HikariDataSource migrationDataSource(
            @Qualifier("workspaceDatabaseProperties") DataSourceProperties properties,
            @Value("${migration.database-user:${spring.datasource.username}}") String user,
            @Value("${migration.database-password:${spring.datasource.password}}") String password) {
        HikariDataSource pool = properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
        pool.setUsername(user);
        pool.setPassword(password);
        pool.setMaximumPoolSize(3);
        pool.setPoolName("workspace-migrations");
        return pool;
    }
}
