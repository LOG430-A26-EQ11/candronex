package com.candronex.slices;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Point d'entrée. Trois façades sur le même service, {@code DroneOperations} :
 * <ul>
 *   <li>sans profil : la ligne de commande exécute une opération ({@code CANDRONEX_ACTION}) puis s'arrête ;</li>
 *   <li>profil {@code mcp} : les outils MCP en Streamable HTTP et HTTPS ;</li>
 *   <li>profil {@code api} : l'API REST sur le port 8091.</li>
 * </ul>
 * Les profils {@code mcp} et {@code api} tiennent dans un seul processus : MCP sur 8090, REST sur 8091.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class SliceProvisioningApplication {

    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(SliceProvisioningApplication.class);
        boolean web = web(args);
        app.setWebApplicationType(web ? WebApplicationType.SERVLET : WebApplicationType.NONE);
        ConfigurableApplicationContext context = app.run(args);
        if (!web) {
            System.exit(SpringApplication.exit(context));
        }
    }

    /** Les profils mcp et api laissent Tomcat ouvert. {@code SpringApplication.exit} le fermerait. */
    private static boolean web(String[] args) {
        String profiles = System.getProperty("spring.profiles.active", "");
        String env = System.getenv().getOrDefault("SPRING_PROFILES_ACTIVE", "");
        for (String arg : args) {
            if (arg.startsWith("--spring.profiles.active=")) {
                profiles = arg.substring("--spring.profiles.active=".length());
            }
        }
        for (String profile : (profiles + "," + env).split(",")) {
            String name = profile.trim();
            if (name.equals("mcp") || name.equals("api")) {
                return true;
            }
        }
        return false;
    }
}
