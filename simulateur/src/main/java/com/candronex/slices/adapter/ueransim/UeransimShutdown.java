package com.candronex.slices.adapter.ueransim;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * À l'arrêt du serveur (profils {@code mcp} ou {@code api}), éteint les drones qu'il a allumés : leurs
 * conteneurs UE ne font pas partie du compose, {@code docker compose down} ne les arrêterait pas.
 * La ligne de commande n'est pas concernée : un drone qu'elle allume doit rester allumé après elle.
 * {@code UERANSIM_RELEASE_ON_SHUTDOWN=false} garde les drones allumés.
 */
@Component
@Profile("mcp | api")
public class UeransimShutdown {

    private static final Logger log = LoggerFactory.getLogger(UeransimShutdown.class);

    private final UeransimActivator activator;
    private final UeransimProperties sim;
    private final boolean enabled;

    public UeransimShutdown(UeransimActivator activator, UeransimProperties sim,
                            @Value("${ueransim.release-on-shutdown:true}") boolean enabled) {
        this.activator = activator;
        this.sim = sim;
        this.enabled = enabled;
    }

    @PreDestroy
    void releaseDrones() {
        if (!enabled || !sim.docker()) {
            return;
        }
        try {
            activator.releaseAll();
        } catch (RuntimeException e) {
            log.warn("Drones non éteints à l'arrêt : {}", e.getMessage());
        }
    }
}
