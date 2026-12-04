import unittest
from validate_pair import validate

class TestPair(unittest.TestCase):
    def setUp(self):
        self.a=dict(variant='A',scenario='nominal',fleet_size=10,data_fingerprint='synthetic-data',mock_fingerprint='synthetic-mock',postgres_version='16',seed=42,latency_min_ms=300,latency_max_ms=1500,failure_rate=0,network_concurrency=16,network_timeout_ms=5000,total_cpu=4,total_ram_bytes=8000000000,otel_sampling=.1,workload_fingerprint='synthetic-workload',repeat=1,warmup=True,mock_adapter='mock',commit='a'*40,broker_in_budget=False,reset_verified=True,mock_restarted=True)
        self.b=dict(self.a,variant='B',commit='b'*40,broker_in_budget=True)
    def test_equal(self): self.assertEqual(validate(self.a,self.b),[])
    def test_cpu(self): self.b['total_cpu']=8; self.assertTrue(validate(self.a,self.b))
    def test_seed(self): self.b['seed']=43; self.assertTrue(validate(self.a,self.b))
    def test_broker(self): self.b['broker_in_budget']=False; self.assertTrue(validate(self.a,self.b))
    def test_missing(self): del self.b['mock_fingerprint']; self.assertTrue(validate(self.a,self.b))
    def test_restart(self): self.b['mock_restarted']=False; self.assertTrue(validate(self.a,self.b))
    def test_degraded(self):
        for m in (self.a,self.b): m.update(scenario='degrade',failure_rate=.05)
        self.assertEqual(validate(self.a,self.b),[])
        self.b['failure_rate']=.1; self.assertTrue(validate(self.a,self.b))
    def test_sustained(self):
        for m in (self.a,self.b): m.update(scenario='soutenu',ramp_s=60,hold_s=300,rate=1000,mix=[60,30,10],read_mix=[30,30],pre_vus=2,max_vus=2,fleet_policy='unique')
        self.assertEqual(validate(self.a,self.b),[])
        self.b['rate']=600; self.assertTrue(validate(self.a,self.b))
    def test_characterisation(self):
        for m in (self.a,self.b):m.update(scenario='caracterisation',ramp_s=30,hold_s=120,rate=25,mix=[60,30,10],read_mix=[30,30],pre_vus=2,max_vus=2,fleet_policy='cycle')
        self.assertEqual(validate(self.a,self.b),[])
        self.b['rate']=50;self.assertTrue(validate(self.a,self.b))
    def test_combined(self):
        for m in (self.a,self.b):m.update(scenario='combine',fleet_size=50,order_count=5,consult_rate=10,consult_seconds=20,consult_vus=3)
        self.assertEqual(validate(self.a,self.b),[])
        self.b['consult_rate']=11;self.assertTrue(validate(self.a,self.b))
    def test_slow(self):
        for m in (self.a,self.b):m.update(scenario='ralenti',latency_min_ms=900,latency_max_ms=4500)
        self.assertEqual(validate(self.a,self.b),[])
        self.b['network_timeout_ms']=10000;self.assertTrue(validate(self.a,self.b))
    def test_reset(self): self.a['reset_verified']=False; self.assertTrue(validate(self.a,self.b))
if __name__=='__main__': unittest.main()
