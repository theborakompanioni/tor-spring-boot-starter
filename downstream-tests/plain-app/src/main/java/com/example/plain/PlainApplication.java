package com.example.plain;

import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

/**
 * No web server, no actuator.
 */
@SpringBootApplication
public class PlainApplication {

    public static void main(String[] args) {
        SpringApplication.run(PlainApplication.class, args);
    }

    /**
     * The http client of the application, which does not use Tor.
     */
    @Bean
    CloseableHttpClient httpClient() {
        return HttpClients.createDefault();
    }
}
