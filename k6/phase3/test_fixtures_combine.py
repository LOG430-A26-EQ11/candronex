import unittest
from fixtures_combine import plan,plan_sustained,execute

class FixturesTests(unittest.TestCase):
    def test_plan(self):
        f=plan('12345')
        self.assertEqual([len(x['drones']) for x in f],[50]*5+[10])
        d=[x for fleet in f for x in fleet['drones']]
        self.assertEqual(len({x['imsi'] for x in d}),260)
        self.assertTrue(all(len(x['imsi'])==15 and len(x['iccid'])==19 for x in d))
        self.assertEqual(f,plan('12345'))
    def test_no_execution_without_confirmation(self):
        with self.assertRaises(ValueError):execute(plan('12345'),{})
    def test_run(self):
        with self.assertRaises(ValueError):plan('123456')
    def test_sustained_pool_is_explicit(self):
        f=plan_sustained('23456',100)
        self.assertEqual(len(f),101)
        self.assertEqual(sum(len(x['drones']) for x in f),1010)
        self.assertTrue(f[-1]['reference'])
        self.assertEqual(len({d['imsi'] for x in f for d in x['drones']}),1010)
        with self.assertRaises(ValueError):plan_sustained('23456',0)
