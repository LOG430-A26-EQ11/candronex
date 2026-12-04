"""Tests unitaires synthétiques; pas des résultats CanDroneX."""
import unittest
from analyze import analyze, percentile


def dataset():
    commands=[]; slices=[]
    for i in range(10):
        for kind in ('C2','IMAGERIE'):
            row={'ordre_id':'o','client_id':'c','flotte_id':'f','element_id':f'{i}-{kind}',
                 'drone_id':f'd{i}','type_service':kind,'accepted_at':'2026-12-02T10:00:00+00:00'}
            commands.append(row)
            slices.append({**row,'etat':'ACTIF','configured_at':f'2026-12-02T10:00:0{1 if kind=="C2" else 3}+00:00'})
    return commands,slices


class AnalysisTests(unittest.TestCase):
    def test_uses_last_confirmation(self):
        c,s=dataset(); r=analyze(c,s,10,'2026-12-02T09:59:59+00:00')
        self.assertEqual(r['p95_s'],3); self.assertEqual(r['configuration_complete_depuis_soumission_s'],4)
        self.assertEqual(r['premiere_confirmation_depuis_acceptation_s'],1)
        self.assertIsNone(r['completed_at_terminal'])

    def test_missing_row_is_not_excluded(self):
        c,s=dataset(); r=analyze(c,s[:-1],10)
        self.assertEqual(r['drones_attendus'],10); self.assertEqual(r['drones_incomplets'],1)
        self.assertEqual(r['drones_au_dela_5s'],1); self.assertEqual(r['p95_s'],'incomplet')
        self.assertFalse(r['configuration_complete']); self.assertIsNone(r['configuration_complete_depuis_acceptation_s'])

    def test_failure_is_not_success(self):
        c,s=dataset(); s[-1]['etat']='ECHEC'; s[-1]['configured_at']=''
        self.assertEqual(analyze(c,s,10)['drones_incomplets'],1)
    def test_terminal_includes_failure_but_not_success(self):
        c,s=dataset()
        for row in s: row['completed_at']=row['configured_at']
        s[-1].update(etat='ECHEC',configured_at='',completed_at='2026-12-02T10:00:04+00:00')
        r=analyze(c,s,10)
        self.assertEqual(r['achevement_terminal_depuis_acceptation_s'],4)
        self.assertEqual(r['elements_terminaux_horodates'],20)
        self.assertFalse(r['configuration_complete'])
        self.assertIsNone(analyze(c,s[:-1],10)['completed_at_terminal'])

    def test_wrong_roster(self):
        c,s=dataset()
        with self.assertRaises(ValueError): analyze(c[:-1],s,10)

    def test_duplicate(self):
        c,s=dataset()
        with self.assertRaises(ValueError): analyze(c,s+[s[0]],10)

    def test_wrong_client(self):
        c,s=dataset(); s[0]['client_id']='other'
        with self.assertRaises(ValueError): analyze(c,s,10)

    def test_wrong_timestamp(self):
        c,s=dataset(); s[0]['configured_at']='2026-12-02T09:59:59+00:00'
        with self.assertRaises(ValueError): analyze(c,s,10)

    def test_percentile(self):
        self.assertEqual(percentile(list(range(1,101)),.95),95)


if __name__=='__main__': unittest.main()
