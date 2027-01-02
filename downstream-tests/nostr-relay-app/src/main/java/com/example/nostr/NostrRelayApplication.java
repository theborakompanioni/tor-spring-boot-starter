package com.example.nostr;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * A guestbook that needs a login, and a relay for everyone.
 */
@SpringBootApplication
public class NostrRelayApplication {

    public static void main(String[] args) {
        SpringApplication.run(NostrRelayApplication.class, args);
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) {
        return http
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers("/relay").permitAll()
                        .anyRequest().authenticated())
                .csrf(csrf -> csrf.ignoringRequestMatchers("/guestbook"))
                .httpBasic(Customizer.withDefaults())
                .build();
    }
}
