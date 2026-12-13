package com.heliu.desktop;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.heliu.ai.HeliuAiApplication;
import com.heliu.ai.common.BusinessException;
import com.heliu.ai.config.AuthConfig;
import com.heliu.ai.identity.api.IdentityController;
import com.heliu.ai.identity.domain.UserEntity;
import com.heliu.ai.identity.domain.UserRepository;
import com.heliu.ai.identity.service.DemoAccounts;
import com.heliu.ai.identity.service.TokenStore;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration;
import org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.event.ApplicationPreparedEvent;
import org.springframework.boot.context.event.ApplicationStartedEvent;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.security.crypto.password.PasswordEncoder;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/** First opens only the identity store; no HTTP listener or business services until login succeeds. */
public final class DesktopStartup {
    private DesktopStartup() {}

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({DataSourceAutoConfiguration.class, HibernateJpaAutoConfiguration.class, TransactionAutoConfiguration.class})
    @EntityScan(basePackageClasses = UserEntity.class)
    @EnableJpaRepositories(basePackageClasses = UserRepository.class)
    @Import({IdentityController.class, TokenStore.class, AuthConfig.class})
    static class IdentityOnly {}

    record Credentials(String username, String password, boolean registering) {}
    private static void signal(String stage) { System.out.println("HELIU_DESKTOP " + stage); }

    public static void start(String[] args) {
        var control = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        try (var identity = new SpringApplicationBuilder(IdentityOnly.class).web(WebApplicationType.NONE).run(args)) {
            if (identity.getEnvironment().getProperty("heliu.seed-demo-data", Boolean.class, true))
                DemoAccounts.seed(identity.getBean(UserRepository.class), identity.getBean(PasswordEncoder.class));
            signal("CHECKING");
            Credentials credentials = new ObjectMapper().readValue(control.readLine(), Credentials.class);
            var auth = identity.getBean(IdentityController.class);
            if (credentials.registering()) {
                auth.register(new IdentityController.RegisterRequest(credentials.username(), credentials.password(), null, null, null));
            } else {
                auth.login(new IdentityController.LoginRequest(credentials.username(), credentials.password()));
            }
        } catch (BusinessException ex) {
            signal("REJECTED " + ex.getStatus());
            return;
        } catch (IOException ex) {
            throw new IllegalStateException("无法读取桌面登录请求", ex);
        }
        signal("VERIFIED");
        var app = new SpringApplication(HeliuAiApplication.class);
        app.addListeners((ApplicationListener<ApplicationPreparedEvent>) event -> signal("PREPARED"));
        app.addListeners((ApplicationListener<ApplicationStartedEvent>) event -> signal("STARTED"));
        try (var context = (ServletWebServerApplicationContext) app.run(args)) {
            signal("READY " + context.getWebServer().getPort());
            // EOF means the desktop closed or its process exited unexpectedly.
            control.readLine();
        } catch (IOException ex) {
            throw new IllegalStateException("桌面连接已关闭", ex);
        }
    }
}
