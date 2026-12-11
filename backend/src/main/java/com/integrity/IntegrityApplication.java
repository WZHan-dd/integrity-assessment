package com.integrity;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(excludeName = "org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration")
public class IntegrityApplication {
    public static void main(String[] args) {
        SpringApplication.run(IntegrityApplication.class, args);
    }
}
