package ca.ets.log430.candronex.slice.adapter.out.persistence;

import ca.ets.log430.candronex.slice.adapter.out.event.ActivationOutboxWriter;
import ca.ets.log430.candronex.commun.domaine.ClientId;
import ca.ets.log430.candronex.slice.domain.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Adaptateur de sortie : implémente le port ServiceRepository avec JPA et PostgreSQL. */
@Repository
public class JpaServiceRepository implements ServiceRepository, CycleVieActivationRepository {
    private static final Logger log = LoggerFactory.getLogger(JpaServiceRepository.class);

    private final ServiceJpaRepository jpa;
    private final ServiceMapper mapper;
    private final ActivationOutboxWriter outboxWriter;
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;
    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager entityManager;

    @Override
    public Service verrouiller(ServiceId id) {
        jdbc.queryForObject("SELECT id FROM service WHERE id=? FOR UPDATE", UUID.class, id.valeur());
        var entite = jpa.findById(id.valeur()).orElseThrow(() -> new ServiceIntrouvableException(id));
        entityManager.refresh(entite);
        return mapper.versDomaine(entite);
    }

    @Override
    public void associerIdentite(ServiceId service, IdentiteReseau identite) {
        jdbc.update("UPDATE service SET empreinte_reseau=encode(sha256(convert_to(?, 'UTF8')), 'hex') WHERE id=?",
                identite.imsi(), service.valeur());
    }

    @Override
    public void verrouillerDrone(Service service) {
        jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
                service.clientId().valeur() + "/" + service.droneId().valeur());
    }

    @Override
    public void incrementerTentative(ServiceId id) {
        jdbc.update("UPDATE service SET tentative = tentative + 1 WHERE id = ?", id.valeur());
    }

    @Override
    public boolean enregistrerEvenement(UUID eventId, UUID elementId) {
        return jdbc.update("INSERT INTO inbox_activation(event_id,element_id) VALUES (?,?) ON CONFLICT DO NOTHING", eventId, elementId) == 1;
    }

    @Override
    public boolean dejaTraite(UUID eventId, UUID elementId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM inbox_activation WHERE event_id=? AND element_id=?", Integer.class, eventId, elementId) > 0;
    }

    @Override
    public boolean activationExpiree(ServiceId id, java.time.Instant limite) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM service WHERE id=? AND etat='EN_ACTIVATION' AND (activation_started_at IS NULL OR activation_started_at < ?)",
                Integer.class, id.valeur(), java.sql.Timestamp.from(limite)) > 0;
    }

    @Override
    public List<ServiceId> activationsExpirees(java.time.Instant limite) {
        return jdbc.queryForList("SELECT id FROM service WHERE etat='EN_ACTIVATION' AND (activation_started_at IS NULL OR activation_started_at < ?) ORDER BY activation_started_at NULLS FIRST LIMIT 5", UUID.class,
                java.sql.Timestamp.from(limite)).stream().map(ServiceId::new).toList();
    }

    @Override
    public boolean autreAssociationPotentielle(Service s) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM service WHERE id<>? AND client_id=? AND drone_id=?
                AND sst=? AND sd=? AND dnn=? AND etat IN ('ACTIF','EN_ACTIVATION','ECHEC_INDETERMINE','ECHEC_COMPENSATION')
                """, Integer.class, s.id().valeur(), s.clientId().valeur(), s.droneId().valeur(),
                s.configuration().sst(), s.configuration().sd(), s.configuration().dnn()) > 0;
    }

    JpaServiceRepository(
            ServiceJpaRepository jpa,
            ServiceMapper mapper,
            ActivationOutboxWriter outboxWriter) {

        this.jpa = jpa;
        this.mapper = mapper;
        this.outboxWriter = outboxWriter;
    }

    @Override
    @Transactional
    public boolean prendreEnChargeSiEnAttente(ServiceId id) {
        if (jpa.prendreEnChargeSiEnAttente(id.valeur()) != 1) return false;
        Service service = jpa.findById(id.valeur()).map(mapper::versDomaine).orElseThrow(() -> new ServiceIntrouvableException(id));
        outboxWriter.enregistrer(service);
        return true;
    }

    /**
     * Volontairement SANS @Transactional : saveAndFlush s'exécute dans sa propre transaction.
     * Si deux demandes identiques arrivent en même temps, la contrainte unique (commande_id, element_id)
     * refuse la seconde ; on relit alors, dans une nouvelle transaction, le service gagnant.
     */
    @Override
    public Service enregistrerSiAbsent(Service service) {
        try {
            jpa.saveAndFlush(mapper.versEntite(service));
            log.info("[adapter.out] JpaServiceRepository.enregistrer serviceId={} etat={}",
                    service.id().valeur(), service.etat());
            return service;
        } catch (DataIntegrityViolationException e) {
            log.info("[adapter.out] demande concurrente pour le même élément : service existant conservé");
            return trouverParOrigine(service.origine()).orElseThrow(() -> e);
        }
    }

    @Override
    @Transactional
    public void sauvegarder(Service service) {
        jpa.save(mapper.versEntite(service));
    }

    @Override
    @Transactional
    public void sauvegarderAvecResultat(Service service) {

        jpa.saveAndFlush(mapper.versEntite(service));

        outboxWriter.enregistrer(service);

        log.info(
                "[adapter.out] Service et événement Outbox enregistrés : serviceId={} etat={}",
                service.id().valeur(),
                service.etat()
        );
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Service> trouver(ServiceId id) {
        return jpa.findById(id.valeur()).map(mapper::versDomaine);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Service> trouverParOrigine(OrigineCommande origine) {
        return jpa.findByCommandeIdAndElementId(origine.commandeId(), origine.elementId()).map(mapper::versDomaine);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Service> trouverPourClient(ClientId clientId, ServiceId id) {
        return jpa.findByIdAndClientId(id.valeur(), clientId.valeur()).map(mapper::versDomaine);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Service> trouverParCommande(ClientId clientId, UUID commandeId) {
        return jpa.findByClientIdAndCommandeIdOrderByAcceptedAtAsc(clientId.valeur(), commandeId).stream()
                .map(mapper::versDomaine)
                .toList();
    }
}
