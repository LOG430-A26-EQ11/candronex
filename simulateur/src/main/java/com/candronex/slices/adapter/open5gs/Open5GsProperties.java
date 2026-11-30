package com.candronex.slices.adapter.open5gs;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Connexion à la WebUI Open5GS déjà déployée.
 *
 * @param baseUrl  URL de la WebUI (port 9999 par défaut)
 * @param username compte administrateur
 * @param password mot de passe (1423 sur une WebUI de développement)
 * @param plmnId   PLMN de service, MCC+MNC concaténés (ex. « 20893 »)
 */
@Validated
@ConfigurationProperties(prefix = "open5gs")
public record Open5GsProperties(
        @NotBlank String baseUrl,
        @NotBlank String username,
        @NotBlank String password,
        @NotBlank @Pattern(regexp = "\\d{5,6}") String plmnId) {
}
