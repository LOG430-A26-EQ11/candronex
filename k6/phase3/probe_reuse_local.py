"""Test local de deux nouveaux ordres chevauchants sur la flotte de référence."""
import argparse
import concurrent.futures
import json
import os
import subprocess
import time
import uuid
from pathlib import Path
from urllib.parse import urlencode
from urllib.request import Request,urlopen

ROOT=Path(__file__).resolve().parents[2]


def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--variant',choices=('A','B'),required=True)
    a=p.parse_args()
    if os.environ.get('LOCAL_TEST_CONFIRMED')!='true':raise ValueError('Banc local non confirmé')
    prefix='candronex-qualite-'+a.variant.lower()
    out=ROOT/'target'/'combined-local'/('92001-'+a.variant)
    result=out/'reuse-probe.json'
    if result.exists():raise FileExistsError('Preuve existante')
    mode=subprocess.check_output(['docker','inspect',prefix+'-commande-service-1','--format','{{range .Config.Env}}{{println .}}{{end}}'],text=True)
    if 'CANDRONEX_ACTIVATION_MODE='+('REST' if a.variant=='A' else 'KAFKA') not in mode.splitlines():raise ValueError('Mode inattendu')
    pool=json.loads((out/'pool.json').read_text())
    fid=pool['consultations'][1]['flotteId']
    secret=next(l.split('=',1)[1] for l in (ROOT/'.env').read_text().splitlines() if l.startswith('INSPECTRA_DEMO_SECRET='))
    form=urlencode({'grant_type':'client_credentials','client_id':'inspectra-demo','client_secret':secret}).encode()
    with urlopen(Request('http://127.0.0.1:8081/realms/candronex/protocol/openid-connect/token',data=form),timeout=10) as r:t=json.load(r)['access_token']
    def order(_):
        key=str(uuid.uuid4())
        req=Request('http://127.0.0.1:8088/api/commande-service/v1/commande/flotte',
            data=json.dumps({'flotteId':fid,'typesService':['C2','IMAGERIE']}).encode(),
            headers={'Authorization':'Bearer '+t,'Content-Type':'application/json','Idempotency-Key':key})
        with urlopen(req,timeout=10) as r:
            if r.status!=(201 if a.variant=='A' else 202):raise ValueError('Statut inattendu')
            return str(uuid.UUID(json.load(r)['commandeId']))
    with concurrent.futures.ThreadPoolExecutor(max_workers=2) as ex:ids=list(ex.map(order,range(2)))
    def query():
        sql="SELECT commande_id,count(*),count(*) FILTER(WHERE etat='ACTIF'),EXTRACT(EPOCH FROM min(accepted_at)),EXTRACT(EPOCH FROM max(completed_at)) FROM service WHERE commande_id IN ("+','.join("'"+i+"'" for i in ids)+") GROUP BY commande_id;"
        return subprocess.check_output(['docker','exec',prefix+'-slice-db-1','psql','-U','slice','-d','slice','-At','-c',sql],text=True)
    for _ in range(120):
        rows=[l.split('|') for l in query().splitlines() if l]
        if len(rows)==2 and all(r[1:3]==['20','20'] and r[4] for r in rows):break
        time.sleep(1)
    logs=subprocess.run(['docker','logs',prefix+'-slice-service-1'],capture_output=True,text=True,encoding='utf-8',errors='replace')
    lines=(logs.stdout+'\n'+logs.stderr).splitlines()
    evidence=[line for line in lines if 'configuration appliquée' in line and any('[commandeId='+i+']' in line for i in ids)]
    (out/'reuse-network.log').write_text('\n'.join(evidence),encoding='utf-8')
    orders=[{'id':r[0],'elements':int(r[1]),'configured':int(r[2]),'accepted':float(r[3]),
             'completed':float(r[4]) if r[4] else None,'networkCalls':sum('[commandeId='+r[0]+']' in l for l in evidence),
             'evidence':str(out/'reuse-network.log')} for r in rows]
    overlap=len(orders)==2 and all(o['completed'] is not None for o in orders) and max(o['accepted'] for o in orders)<min(o['completed'] for o in orders)
    verified=overlap and all(o['elements']==o['configured']==o['networkCalls']==20 for o in orders)
    result.write_text(json.dumps({'variant':a.variant,'overlap':overlap,'verified':verified,'orders':orders},indent=2),encoding='utf-8')
    print('Preuve de réutilisation',a.variant,verified)
    return int(not verified)


if __name__=='__main__':raise SystemExit(main())
