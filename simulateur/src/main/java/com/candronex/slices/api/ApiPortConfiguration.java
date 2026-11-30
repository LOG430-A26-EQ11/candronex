package com.candronex.slices.api;

import org.apache.catalina.connector.Connector;
import org.apache.coyote.http11.Http11NioProtocol;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import java.net.InetAddress;
import java.net.UnknownHostException;

/**
 * Quand le profil {@code api} partage le processus avec {@code mcp}, le port
 * principal est 8090. Le REST reste joignable sur 8091.
 */
@Profile("api")
@Configuration
public class ApiPortConfiguration {

    private static final Logger log = LoggerFactory.getLogger(ApiPortConfiguration.class);
    private static final int API_PORT = 8091;

    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> apiPort(
            @Value("${server.port:8080}") int serverPort,
            @Value("${server.address:127.0.0.1}") String address) {
        return factory -> {
            if (serverPort == API_PORT) {
                return;
            }
            Connector connector = new Connector(Http11NioProtocol.class.getName());
            connector.setPort(API_PORT);
            connector.setScheme("http");
            Http11NioProtocol protocol = (Http11NioProtocol) connector.getProtocolHandler();
            protocol.setAddress(bind(address));
            factory.addAdditionalTomcatConnectors(connector);
            log.info("REST aussi en HTTP sur le port {}", API_PORT);
        };
    }

    private static InetAddress bind(String address) {
        try {
            return InetAddress.getByName(address);
        } catch (UnknownHostException e) {
            throw new IllegalStateException("Adresse d'écoute invalide : " + address, e);
        }
    }
}
