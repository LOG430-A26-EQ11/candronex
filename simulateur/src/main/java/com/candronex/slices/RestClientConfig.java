package com.candronex.slices;

import org.springframework.boot.web.client.RestClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;

import java.net.http.HttpClient;

/**
 * Le login Open5GS répond 302 et pose le cookie de session sur cette réponse.
 * Le client HTTP ne doit pas suivre la redirection, sinon ce cookie est perdu.
 */
@Configuration
public class RestClientConfig {

    @Bean
    RestClientCustomizer noRedirects() {
        HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
        return builder -> builder.requestFactory(new JdkClientHttpRequestFactory(http));
    }
}
