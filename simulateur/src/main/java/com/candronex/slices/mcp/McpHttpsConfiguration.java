package com.candronex.slices.mcp;

import org.apache.catalina.connector.Connector;
import org.apache.coyote.http11.Http11NioProtocol;
import org.apache.tomcat.util.net.SSLHostConfig;
import org.apache.tomcat.util.net.SSLHostConfigCertificate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Le profil mcp écoute en HTTP sur {@code server.port} et en HTTPS sur {@code candronex.mcp.https-port}.
 * Le certificat est un auto-signé localhost, créé dans {@code config/} s'il n'existe pas.
 */
@Configuration
@Profile("mcp")
public class McpHttpsConfiguration {

    private static final Logger log = LoggerFactory.getLogger(McpHttpsConfiguration.class);
    private static final String ALIAS = "candronex";

    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> mcpHttps(
            McpTlsProperties tls,
            @Value("${server.address:127.0.0.1}") String address) {
        return factory -> factory.addAdditionalTomcatConnectors(https(tls, address));
    }

    private static Connector https(McpTlsProperties tls, String address) {
        Path keystore = ensureKeystore(Path.of(tls.keystore()).toAbsolutePath(), tls.keystorePassword());
        Connector connector = new Connector(Http11NioProtocol.class.getName());
        connector.setScheme("https");
        connector.setSecure(true);
        connector.setPort(tls.httpsPort());
        Http11NioProtocol protocol = (Http11NioProtocol) connector.getProtocolHandler();
        protocol.setSSLEnabled(true);
        protocol.setAddress(bind(address));
        SSLHostConfig host = new SSLHostConfig();
        SSLHostConfigCertificate certificate = new SSLHostConfigCertificate(host, SSLHostConfigCertificate.Type.RSA);
        certificate.setCertificateKeystoreFile(keystore.toString());
        certificate.setCertificateKeystorePassword(tls.keystorePassword());
        certificate.setCertificateKeystoreType("PKCS12");
        certificate.setCertificateKeyAlias(ALIAS);
        host.addCertificate(certificate);
        protocol.addSslHostConfig(host);
        log.info("MCP Streamable aussi en HTTPS sur https://{}:{}/mcp", address, tls.httpsPort());
        return connector;
    }

    private static InetAddress bind(String address) {
        try {
            return InetAddress.getByName(address);
        } catch (UnknownHostException e) {
            throw new IllegalStateException("Adresse d'écoute invalide : " + address, e);
        }
    }

    static Path ensureKeystore(Path keystore, String password) {
        if (Files.isRegularFile(keystore)) {
            return keystore;
        }
        try {
            if (keystore.getParent() != null) {
                Files.createDirectories(keystore.getParent());
            }
            Path keytool = keytool();
            Process process = new ProcessBuilder(
                    keytool.toString(),
                    "-genkeypair", "-alias", ALIAS,
                    "-keyalg", "RSA", "-keysize", "2048",
                    "-storetype", "PKCS12",
                    "-keystore", keystore.toString(),
                    "-storepass", password,
                    "-validity", "3650",
                    "-dname", "CN=localhost",
                    "-ext", "SAN=dns:localhost,ip:127.0.0.1")
                    .redirectErrorStream(true)
                    .start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (process.waitFor() != 0) {
                throw new IllegalStateException("Création du certificat MCP impossible : " + output);
            }
            log.info("Certificat MCP localhost créé : {}", keystore);
            return keystore;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Création du certificat MCP interrompue : " + keystore, e);
        } catch (IOException e) {
            throw new IllegalStateException("Création du certificat MCP impossible : " + keystore, e);
        }
    }

    private static Path keytool() {
        Path home = Path.of(System.getProperty("java.home"));
        Path direct = home.resolve("bin").resolve("keytool");
        if (Files.isExecutable(direct)) {
            return direct;
        }
        Path sibling = home.getParent() == null ? direct : home.getParent().resolve("bin").resolve("keytool");
        if (Files.isExecutable(sibling)) {
            return sibling;
        }
        throw new IllegalStateException("keytool introuvable à partir de " + home);
    }
}
