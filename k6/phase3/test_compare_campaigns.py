import unittest
from copy import deepcopy
from compare_campaigns import check_parity, CONDITIONS, config_roster


def report(label):
    return {'issues':[],'trials_with_issues':0,'environment':{
        'options':dict(variante=label,tailles=[10,50,100],taux=[0,.05],repetitions=5,echauffement=3,concurrence=64,graine=42),
        'docker':dict(NCPU=8,MemTotal=8294338560,ServerVersion='test',OperatingSystem='test'),
        'mock':dict(latence_ms=[300,1500],delai_attente_ms=5000),
        'commit':label*40}}


class ParityTests(unittest.TestCase):
    def setUp(self):
        self.a,self.b=report('A'),report('B')
        self.b['environment']['commit']=self.a['environment']['commit']
        self.proof={'A_commit':'A'*40,'B_commit':'A'*40,'reviewed':True,'reviewed_by':'synthetic',
                    'conditions':{k:{'confirmed':True,'evidence':'synthetic only'} for k in CONDITIONS}}
    def test_parity_requires_all_proof(self):
        self.assertEqual(check_parity(self.a,self.b,self.proof),[])
        self.assertTrue(check_parity(self.a,self.b,None))
        self.proof['conditions']['same_mock_behaviour_and_cost']['confirmed']=False
        self.assertTrue(check_parity(self.a,self.b,self.proof))
    def test_different_cpu(self):
        self.b['environment']['docker']['NCPU']=16
        self.assertTrue(check_parity(self.a,self.b,self.proof))
    def test_wrong_seed(self):
        self.b['environment']['options']['graine']=43
        self.assertTrue(check_parity(self.a,self.b,self.proof))
    def test_wrong_commit(self):
        self.proof['B_commit']='C'*40
        self.assertTrue(check_parity(self.a,self.b,self.proof))
    def test_different_code(self):
        self.b['environment']['commit']='B'*40
        self.proof['B_commit']='B'*40
        self.assertTrue(check_parity(self.a,self.b,self.proof))
    def test_same_variant_not_pair(self):
        self.assertTrue(check_parity(self.a,self.a,self.proof))
    def test_roster_config(self):
        x={'services':[{'drone_id':'D','type_service':'C2','dnn':'c2','five_qi':7}]}
        y=deepcopy(x); y['services'][0]['five_qi']=8
        self.assertNotEqual(config_roster(x),config_roster(y))
