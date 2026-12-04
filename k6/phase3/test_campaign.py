import unittest
from campaign import plan
from run_isolated import validate,environment

class CampaignTests(unittest.TestCase):
    def test_count(self):
        self.assertEqual(len(plan(1)),30)
    def test_pairs(self):
        rows=plan(1)
        for a,b in zip(rows[::2],rows[1::2]):
            self.assertEqual((a['variant'],b['variant']),('A','B'))
            for key in ('run_id','fleet_size','repeat','seed','failure_rate'): self.assertEqual(a[key],b[key])
        self.assertEqual(len({r['run_id'] for r in rows}),15)
    def test_sizes(self):
        for size in (10,50,100):
            self.assertEqual(sum(x['fleet_size']==size for x in plan(10)),10)
    def test_reject_fewer(self):
        with self.assertRaises(ValueError): plan(1,4)
    def test_overflow(self):
        with self.assertRaises(ValueError): plan(999999)
    def test_paired_distinct_seeds_reproducible(self):
        rows=plan(101,scenario='degrade')
        self.assertEqual(rows,plan(101,scenario='degrade'))
        self.assertEqual(len({r['seed'] for r in rows}),15)
        self.assertTrue(all(r['failure_rate']==.05 for r in rows))
        for a,b in zip(rows[::2],rows[1::2]):
            self.assertEqual(a['seed'],b['seed'])
        self.assertTrue(all(r['failure_rate']==0 for r in plan(101)))

class LauncherTests(unittest.TestCase):
    def config(self):
        return dict(variant='A',fleet_size=10,run_id='000001',commit='a'*40,base_url='http://localhost:8088',keycloak_url='http://localhost:8081',client_id='inspectra-demo',poll_timeout_s=120,poll_interval_s=1,test_environment_confirmed=True,reset_verified=True,mock_restarted=True)
    def test_env(self):
        e=environment(self.config(),{'CLIENT_SECRET':'synthetic'})
        self.assertEqual(e['VARIANT'],'A');self.assertEqual(e['RUN_ID'],'000001')
    def test_unsafe(self):
        c=self.config();c['test_environment_confirmed']=False
        with self.assertRaises(ValueError): validate(c)
    def test_secret(self):
        with self.assertRaises(ValueError): environment(self.config(),{})
    def test_url(self):
        c=self.config();c['base_url']='http://user:secret@localhost'
        with self.assertRaises(ValueError): validate(c)
    def test_unreset(self):
        c=self.config();c['reset_verified']=False
        with self.assertRaises(ValueError): validate(c)
    def test_client_unique(self):
        c=self.config();c['client_id']='aerotech-demo'
        with self.assertRaises(ValueError): validate(c)

if __name__=='__main__': unittest.main()
