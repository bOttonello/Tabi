package com.tabi;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@EnableScheduling
@SpringBootApplication
public class TabiApplication {
    public static void main(String[] args) {
        SpringApplication.run(TabiApplication.class, args);
    }
}
