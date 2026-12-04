import unittest
from copy import deepcopy
from audit_resultats import audit_trial, same, finite_json


def fixture():
    s='2026-12-03T00:00:00+00:00'
    a='2026-12-03T00:00:01+00:00'
    f='2026-12-03T00:00:03+00:00'
    rows=[dict(drone_id='UC17-1-1-0',type_service=typ,element_id=str(i),
        commande_id='o',client_id='inspectra-demo',etat='ACTIF',accepted_at=a,activated_at=f,completed_at=f)
        for i,typ in enumerate(('C2','IMAGERIE'))]
    return dict(variante='A',taux_echec=0,concurrence=64,graine=42,
        k6=dict(taille=1,repetition=1,ordreId='o',flotteId='f',submittedAt=1796256000000,
                premiere={'statut':201,'dureeMs':100},renvois=0,termine=True,
                suivi=[{'ms':3500,'statut':200,'dureeMs':20}]),
        commande=[dict(id='o',flotte_id='f',client_id='inspectra-demo',submitted_at=s,accepted_at=a)],
        services=rows,ressources=[{}],
        mesures=dict(http_statut=201,http_ms=100,renvois=0,acceptation_depuis_envoi_s=1,
            elements_configures=2,elements_non_configures=0,premier_configure_depuis_envoi_s=3,
            fin_terminale_depuis_envoi_s=3,succes_complet_depuis_envoi_s=3,
            drone_p50_s=2,drone_p95_s=2,drone_p99_s=2,drones_au_dela_de_5s=0,
            elements_par_s=1,fraicheur_suivi_s=.5,suivi_p95_ms=20,suivi_erreurs=0))


class AuditTests(unittest.TestCase):
    def test_recalcul(self):
        self.assertEqual(audit_trial(fixture())['issues'],[])
    def test_roster_missing(self):
        x=fixture();x['services'].pop()
        self.assertTrue(audit_trial(x)['issues'])
    def test_divergent_metric(self):
        x=fixture();x['mesures']['drone_p95_s']=0
        self.assertIn('mesure divergente : drone_p95_s',audit_trial(x)['issues'])
    def test_nonfinite(self):
        self.assertTrue(same(float('inf'),float('inf')))
        self.assertFalse(same(float('inf'),1))
        self.assertEqual(finite_json(float('inf')),'incomplet')
