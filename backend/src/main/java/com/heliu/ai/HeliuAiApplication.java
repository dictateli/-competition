package com.heliu.ai;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class HeliuAiApplication {
    public static void main(String[] args) {
        if (java.util.Arrays.asList(args).contains("--heliu.desktop-login")) {
            com.heliu.desktop.DesktopStartup.start(args);
            return;
        }
        SpringApplication.run(HeliuAiApplication.class, args);
    }
}
