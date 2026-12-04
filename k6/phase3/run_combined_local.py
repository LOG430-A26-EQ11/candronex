"""Local test runner, no Docker lifecycle changes; stores raw evidence under target."""
import argparse
import json
import os
import secrets
import subprocess
import sys
import threading
import time
from pathlib import Path
from urllib.request import Request, urlopen
from fixtures_combine import plan, execute

ROOT=Path(__file__).resolve().parents[2]


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--variant',choices=('A','B'),required=True)
    p.add_argument('--run',required=True)
    p.add_argument('--rate',type=int,required=True);p.add_argument('--seconds',type=int,required=True)
    p.add_argument('--vus',type=int,required=True)
    a=p.parse_args()
    if min(a.rate,a.seconds,a.vus)<1:raise ValueError('Valeurs positives requises')
    project='candronex-qualite-'+a.variant.lower()
    out=ROOT/'target'/'combined-local'/f'{a.run}-{a.variant}'
    out.mkdir(parents=True,exist_ok=False)
    e={**os.environ,'VARIANTE':a.variant,'RUN':a.run,'TEST_ENV':'true',
       'RESET_VERIFIED':'true','MOCK_RESTARTED':'true','SUPERVISION_CONFIRMED':'true',
       'BASE_URL':'http://127.0.0.1:8088','KEYCLOAK_URL':'http://127.0.0.1:8081',
       'CLIENT_ID':'inspectra-demo','TOKEN_RELAY_KEY':secrets.token_hex(32),
       'TOKEN_RELAY_URL':'http://127.0.0.1:8877','CONSULT_RATE':str(a.rate),
       'CONSULT_SECONDS':str(a.seconds),'CONSULT_VUS':str(a.vus),
       'POOL_FILE':str(out/'pool.json'),'SUMMARY_FILE':str(out/'summary.json')}
    if os.environ.get('LOCAL_TEST_CONFIRMED')!='true':raise ValueError('Confirmation du banc local requise')
    for line in (ROOT/'.env').read_text().splitlines():
        if line.startswith('INSPECTRA_DEMO_SECRET='):e['CLIENT_SECRET']=line.split('=',1)[1]
    # Verify the expected project and activation mode before mutation.
    mode=subprocess.check_output(['docker','inspect',project+'-commande-service-1','--format','{{range .Config.Env}}{{println .}}{{end}}'],text=True)
    expected='CANDRONEX_ACTIVATION_MODE='+('REST' if a.variant=='A' else 'KAFKA')
    if expected not in mode.splitlines():raise ValueError('Mode du banc inattendu')
    pool=execute(plan(a.run),e)
    (out/'pool.json').write_text(json.dumps(pool,indent=2),encoding='utf-8')
    stop=threading.Event()
    def sample():
        with (out/'resources.jsonl').open('x',encoding='utf-8') as f:
            while not stop.is_set():
                r=subprocess.run(['docker','stats','--no-stream','--format','{{json .}}'],capture_output=True,text=True)
                for line in r.stdout.splitlines():
                    row=json.loads(line)
                    if row['Name'].startswith(project+'-'):
                        f.write(json.dumps({'timestamp':time.time(),**row})+'\n')
                f.flush();stop.wait(5)
    with (out/'relay.log').open('x',encoding='utf-8') as relaylog:
        relay=subprocess.Popen([sys.executable,str(ROOT/'k6/soutenu/token_shared.py'),'--port','8877'],env=e,stdout=relaylog,stderr=subprocess.STDOUT)
        sampler=None
        try:
            for _ in range(30):
                try:
                    with urlopen(Request(e['TOKEN_RELAY_URL']+'/token',headers={'X-Relay-Key':e['TOKEN_RELAY_KEY']}),timeout=3) as r:
                        if r.status==200:break
                except Exception:time.sleep(1)
            else:raise RuntimeError('Relais indisponible')
            # Wait for the separate reference order to finish, outside measurement.
            ref=pool['consultations'][1]
            path=f"/api/drone-service/v1/flotte/{ref['flotteId']}/ordres/{ref['id']}/suivi"
            with urlopen(Request(e['TOKEN_RELAY_URL']+'/token',headers={'X-Relay-Key':e['TOKEN_RELAY_KEY']})) as r:t=json.load(r)['access_token']
            for _ in range(120):
                try:
                    with urlopen(Request(e['BASE_URL']+path,headers={'Authorization':'Bearer '+t}),timeout=5) as r:c=json.load(r)['compteursConfiguration']
                    if c.get('CONFIGURED',0)==20:break
                except Exception:pass
                time.sleep(1)
            else:raise RuntimeError('Ordre de référence non confirmé')
            exe=next((ROOT/'target/k6-local').rglob('k6.exe'))
            sampler=threading.Thread(target=sample,daemon=True);sampler.start()
            with (out/'k6.log').open('x',encoding='utf-8') as log:
                code=subprocess.run([str(exe),'run','--quiet','--out','json='+str(out/'raw.jsonl'),
                    str(ROOT/'k6/phase3/charge-combinee.js')],env=e,stdout=log,stderr=subprocess.STDOUT).returncode
            (out/'exit-code.txt').write_text(str(code))
            print(f'{a.variant} k6 terminé : {code} ; preuves {out}')
            return code
        finally:
            stop.set()
            if sampler:sampler.join(15)
            relay.terminate();relay.wait(timeout=10)


if __name__=='__main__':raise SystemExit(main())
