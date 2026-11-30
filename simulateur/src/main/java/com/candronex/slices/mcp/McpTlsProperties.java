package com.candronex.slices.mcp;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Port HTTPS ajouté au serveur MCP. Le port HTTP reste celui de {@code server.port}.
 *
 * @param httpsPort         port TLS, 8443 par défaut
 * @param keystore          magasin PKCS12, créé au premier démarrage s'il manque
 * @param keystorePassword  mot de passe du magasin
 */
@ConfigurationProperties(prefix = "candronex.mcp")
public record McpTlsProperties(Integer httpsPort, String keystore, String keystorePassword) {

    public McpTlsProperties {
        if (httpsPort == null) {
            httpsPort = 8443;
        }
        if (keystore == null || keystore.isBlank()) {
            keystore = "config/mcp-localhost.p12";
        }
        if (keystorePassword == null || keystorePassword.isBlank()) {
            keystorePassword = "candronex";
        }
    }
}
