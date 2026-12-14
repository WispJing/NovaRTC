package io.github.xiaotang.novartc.server.config;

import io.github.xiaotang.novartc.common.util.JwtUtil;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import java.time.Duration;

@Configuration(proxyBeanMethods = false)
public class JwtConfig {
    @Bean
    public JwtUtil jwtUtil(Environment environment) {
        String secret = environment.getProperty("novartc.jwt.secret");
        Duration expiration = environment.getProperty("novartc.jwt.expiration", Duration.class, Duration.ofDays(7));
        return new JwtUtil(secret, expiration);
    }
}
