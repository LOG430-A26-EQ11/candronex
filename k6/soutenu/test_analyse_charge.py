import unittest
from analyse_charge import analyse
from test_analyze import dataset

class ChargeTests(unittest.TestCase):
    def test_missing_and_backlog(self):
        c,s=dataset()
        for row in s:row['completed_at']=row['configured_at']
        r=analyse(c,s[:-1],10,'2026-12-02T10:00:00+00:00','2026-12-02T10:00:04+00:00',1,'2026-12-02T10:00:05+00:00')
        self.assertEqual(r['elements_missing'],1)
        self.assertEqual(r['configured_elements_in_window'],19)
        self.assertEqual(r['backlog'][0]['accepted_non_terminal'],20)
        self.assertEqual(r['backlog'][-1]['accepted_non_terminal'],1)
        self.assertEqual(r['cohort_drone_p95_s'],'incomplet')
