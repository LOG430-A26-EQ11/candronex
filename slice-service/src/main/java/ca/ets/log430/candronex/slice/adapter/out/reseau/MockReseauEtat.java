package ca.ets.log430.candronex.slice.adapter.out.reseau;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class MockReseauEtat {
    private final JdbcTemplate jdbc;
    public MockReseauEtat(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void appliquer(String cle) {
        jdbc.update("INSERT INTO mock_profil_reseau(cle) VALUES (?) ON CONFLICT DO NOTHING", cle);
    }
    @Transactional(readOnly = true)
    public boolean existe(String cle) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM mock_profil_reseau WHERE cle=?", Integer.class, cle) > 0;
    }
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void retirer(String cle) { jdbc.update("DELETE FROM mock_profil_reseau WHERE cle=?", cle); }
}
