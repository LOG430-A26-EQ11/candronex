package ca.ets.log430.candronex.flotte.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.util.UUID;

@Entity
@Table(name = "flotte")
public class FlotteJpaEntity {
    @Id
    private UUID id;

    @Column(name = "client_id", nullable = false, length = 64)
    private String clientId;

    @Column(nullable = false, length = 100)
    private String nom;

    @Column(name = "version_composition", nullable = false)
    private long versionComposition;

    protected FlotteJpaEntity() {
    }

    public FlotteJpaEntity(UUID id, String clientId, String nom, long versionComposition) {
        this.id = id;
        this.clientId = clientId;
        this.nom = nom;
        this.versionComposition = versionComposition;
    }

    public String getNom() {
        return nom;
    }

    public long getVersionComposition() {
        return versionComposition;
    }
}
