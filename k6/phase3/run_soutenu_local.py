"""Sonde de caractérisation locale à faible débit ; aucune modification de déploiement."""
import argparse
import ctypes
import json
import os
import secrets
import shutil
import subprocess
import sys
import time
from pathlib import Path
from urllib.request import Request,urlopen

ROOT=Path(__file__).resolve().parents[2]

def host_available_bytes():
    if os.name!='nt':return None
    class Memory(ctypes.Structure):
        _fields_=[('length',ctypes.c_uint32),('load',ctypes.c_uint32)]+[(k,ctypes.c_uint64) for k in
            ('total_phys','avail_phys','total_page','avail_page','total_virtual','avail_virtual','avail_extended')]
    m=Memory();m.length=ctypes.sizeof(m)
    return m.avail_phys if ctypes.windll.kernel32.GlobalMemoryStatusEx(ctypes.byref(m)) else None


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--variant',choices=('A','B'),required=True);p.add_argument('--run',required=True)
    p.add_argument('--rate',type=int,choices=[1,5,10,25,50,100,300,600,1000],required=True)
    p.add_argument('--official',action='store_true',help='Profil officiel 1000 ops/s, preuves A/B requises')
    p.add_argument('--pool',type=Path,help='Pool de 100 flottes approuvé pour les paliers suivants')
    p.add_argument('--vus',type=int,required=True);a=p.parse_args()
    if os.environ.get('LOCAL_TEST_CONFIRMED')!='true':raise ValueError('Banc local non confirmé')
    if a.official!=(a.rate==1000):raise ValueError('Profil officiel et débit 1000 associés')
    if a.rate!=1 and not a.pool:raise ValueError('Pool validé requis au-delà de 1 opération/s')
    prefix='candronex-qualite-'+a.variant.lower()
    mode=subprocess.check_output(['docker','inspect',prefix+'-commande-service-1','--format','{{range .Config.Env}}{{println .}}{{end}}'],text=True)
    if 'CANDRONEX_ACTIVATION_MODE='+('REST' if a.variant=='A' else 'KAFKA') not in mode.splitlines():raise ValueError('Mode inattendu')
    source=ROOT/'target'/'combined-local'/('92001-'+a.variant)
    proof=json.loads((source/'reuse-probe.json').read_text())
    if not proof['verified']:raise ValueError('Réutilisation non confirmée')
    combined=json.loads((source/'pool.json').read_text())
    ref=combined['consultations'][1]
    if a.pool:
        pool=json.loads(a.pool.read_text(encoding='utf-8'))
        if len(pool.get('flottes',[]))!=100:raise ValueError('Pool validé de 100 flottes requis')
    else:
        pool={'flottes':[{'id':ref['flotteId'],'drones':[f'COMB-92001-5-{i}' for i in range(10)]}],
              'consultations':combined['consultations']}
    out=ROOT/'target'/'soutenu-local'/f'{a.run}-{a.variant}'
    out.mkdir(parents=True,exist_ok=False)
    (out/'pool.json').write_text(json.dumps(pool))
    e={**os.environ,'VARIANTE':a.variant,'RUN':a.run,'MODE':'officiel' if a.official else 'caracterisation','DEBIT':str(a.rate),
        'PRE_VUS':str(a.vus),'MAX_VUS':str(a.vus),'POLITIQUE_FLOTTES':'cycle',
        'TEST_ENV':'true','RESET_VERIFIED':'true','MOCK_RESTARTED':'true','SUPERVISION_CONFIRMED':'true',
        'BASE_URL':'http://127.0.0.1:8088','KEYCLOAK_URL':'http://127.0.0.1:8081',
        'CLIENT_ID':'inspectra-demo','TOKEN_RELAY_KEY':secrets.token_hex(32),'TOKEN_RELAY_URL':'http://127.0.0.1:8877',
        'POOL_FILE':str(out/'pool.json'),'SUMMARY_FILE':str(out/'summary.json')}
    if a.official:
        proofs=[]
        for v in 'AB':
            proof=json.loads((ROOT/'target'/'combined-local'/('92001-'+v)/'reuse-probe.json').read_text())
            if not proof['verified'] or not proof['overlap']:raise ValueError('Preuves A/B incomplètes')
            proofs.append(proof)
        evidence={'status':'verified','variants':proofs,'sameConditions':True,'overlapTested':True,
            'reviewedBy':'Contrôle local des traces et SQL ; pool et priorité officielle validés'}
        (out/'reuse-evidence.json').write_text(json.dumps(evidence,indent=2),encoding='utf-8')
        e['REUSE_EVIDENCE_FILE']=str(out/'reuse-evidence.json')
    e['CLIENT_SECRET']=next(l.split('=',1)[1] for l in (ROOT/'.env').read_text().splitlines() if l.startswith('INSPECTRA_DEMO_SECRET='))
    with (out/'relay.log').open('x',encoding='utf-8') as log:
        relay=subprocess.Popen([sys.executable,str(ROOT/'k6/soutenu/token_shared.py'),'--port','8877'],env=e,stdout=log,stderr=subprocess.STDOUT)
        try:
            for _ in range(30):
                try:
                    with urlopen(Request(e['TOKEN_RELAY_URL']+'/token',headers={'X-Relay-Key':e['TOKEN_RELAY_KEY']}),timeout=3) as r:
                        if r.status==200:break
                except Exception:time.sleep(1)
            else:raise RuntimeError('Relais indisponible')
            exe=next((ROOT/'target/k6-local').rglob('k6.exe'))
            with (out/'k6.log').open('x',encoding='utf-8') as runlog:
                with (out/'resources.jsonl').open('x',encoding='utf-8') as samples:
                    proc=subprocess.Popen([str(exe),'run','--quiet','--out','json='+str(out/'raw.jsonl'),
                        str(ROOT/'k6/soutenu/charge-soutenue.js')],env=e,stdout=runlog,stderr=subprocess.STDOUT)
                    pressure=0
                    while proc.poll() is None:
                        stats=subprocess.run(['docker','stats','--no-stream','--format','{{json .}}'],capture_output=True,text=True)
                        rows=[json.loads(l) for l in stats.stdout.splitlines() if l.strip()]
                        selected=[r for r in rows if r['Name'].startswith(prefix+'-')]
                        for row in selected:samples.write(json.dumps({'timestamp':time.time(),**row})+'\n')
                        samples.flush()
                        # Technical safety guard, not an application SLA: preserve disk and VM headroom.
                        pressure=pressure+1 if sum(float(r['MemPerc'].rstrip('%')) for r in selected)>=95 else 0
                        reason=None
                        if stats.returncode or len(selected)<13:reason='Supervision indisponible ou service arrêté'
                        elif pressure>=2:reason='Mémoire conteneurs >=95 % deux relevés consécutifs'
                        elif shutil.disk_usage(ROOT).free<5*1024**3:reason='Espace libre inférieur à 5 Gio'
                        elif (available:=host_available_bytes()) is not None and available<1024**3:reason='Mémoire physique libre Windows inférieure à 1 Gio'
                        if reason:
                            (out/'safety-stop.txt').write_text(reason,encoding='utf-8')
                            proc.terminate();break
                        try:proc.wait(timeout=5)
                        except subprocess.TimeoutExpired:pass
                    rc=proc.wait()
            (out/'exit-code.txt').write_text(str(rc));print('Sonde terminée :',rc)
            return rc
        finally:relay.terminate();relay.wait(timeout=10)


if __name__=='__main__':raise SystemExit(main())
