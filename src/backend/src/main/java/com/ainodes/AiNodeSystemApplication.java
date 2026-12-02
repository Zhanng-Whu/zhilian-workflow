package com.ainodes;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class AiNodeSystemApplication {
    public static void main(String[] args) {
        SpringApplication.run(AiNodeSystemApplication.class, args);
    }
}
