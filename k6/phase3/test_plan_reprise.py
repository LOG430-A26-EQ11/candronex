import unittest
from pathlib import Path
from plan_reprise import plan_reprise


class ReplayTests(unittest.TestCase):
    def test_plan_from_published_evidence(self):
        folder=Path(__file__).resolve().parent.parent/'resultats'/'uc17'/'A'
        p=plan_reprise(folder)
        self.assertEqual(len(p['trials']),30)
        self.assertFalse(p['executed'])
        self.assertFalse(p['parity_verified'])
        self.assertTrue(all(t['seed']==42 and t['network_concurrency']==64 and t['variant']=='B'
                            for t in p['trials']))
        self.assertEqual(len({(t['fleet_size'],t['repeat'],t['failure_rate']) for t in p['trials']}),30)
