"""Isolated N16/32/64 sensitivity and separate tracing diagnostics (Windows)."""
import argparse
import json
import os
import re
import shutil
import subprocess
import sys
import time
from pathlib import Path
from urllib.parse import urlencode
from urllib.request import urlopen
from run_soutenu_local import host_available_bytes
from analyze import analyze, load

ROOT = Path(__file__).resolve().parents[2]


def json_get(url, params=None):
    with urlopen(url + ('?' + urlencode(params) if params else ''), timeout=15) as response:
        return json.load(response)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--variant', choices=['A', 'B'], required=True)
    p.add_argument('--network', type=int, choices=[16, 32, 64], required=True)
    p.add_argument('--trace', action='store_true')
    p.add_argument('--retry', action='store_true', help='Nouvel environnement isolé après échec, sans écraser les preuves')
    a = p.parse_args()
    if os.environ.get('LOCAL_TEST_CONFIRMED') != 'true':
        raise ValueError('Banc local non confirmé')
    run = '910002' if a.trace else '910001'
    label = f'{a.variant}-N{a.network}' + ('-trace' if a.trace else '') + ('-retry' if a.retry else '')
    project = 'candronex-qualite-conc-' + label.lower()
    out = ROOT/'target'/'concurrency-local'/label
    out.mkdir(parents=True, exist_ok=False)
    size = 10 if a.trace else 100
    available = host_available_bytes()
    if available is not None and available < 3*1024**3:
        (out/'safety-stop.txt').write_text('RAM libre insuffisante avant démarrage (<3 Gio)',encoding='utf-8')
        return 1
    # Refuse existing data even if the local target directory was moved.
    volumes = subprocess.check_output(['docker','volume','ls','--filter',f'label=com.docker.compose.project={project}','--format','{{.Name}}'],text=True)
    if volumes.strip():
        raise ValueError('Volumes de test déjà présents ; ne pas réutiliser une base non vierge')
    e = dict(os.environ, CANDRONEX_ACTIVATION_MODE='REST' if a.variant=='A' else 'KAFKA',
             NETWORK_ADAPTER='mock', RESEAU_CONCURRENCE_MAX=str(a.network),
             SLICE_KAFKA_CONCURRENCY='16', SLICE_DB_POOL_SIZE='64', CANDRONEX_PDU_ENABLED='false',
             MOCK_GRAINE='42', MOCK_TAUX_ECHEC='0', MOCK_LATENCE_MIN_MS='300',
             MOCK_LATENCE_MAX_MS='1500', MOCK_DELAI_ATTENTE_MS='5000',
             OTEL_ECHANTILLONNAGE='1.0' if a.trace else '0.01',
             BASE_URL='http://127.0.0.1:8088', KEYCLOAK_URL='http://127.0.0.1:8081',
             CLIENT_ID='inspectra-demo', TEST_ENV='true', VARIANT=a.variant, RUN_ID=run,
             FLEET_SIZE=str(size), POLL_TIMEOUT_S='120', POLL_INTERVAL_S='1')
    e['CLIENT_SECRET'] = next(l.split('=',1)[1] for l in (ROOT/'.env').read_text().splitlines() if l.startswith('INSPECTRA_DEMO_SECRET='))
    compose = ['docker','compose','-p',project,'-f','docker-compose.yml','-f','k6/compose.banc.yml',
               '-f','k6/phase3/compose.local-bench.yml','-f','k6/phase3/compose.observability-local.yml']
    exe = next((ROOT/'target/k6-local').rglob('k6.exe'), None) or shutil.which('k6')
    if not exe:
        raise RuntimeError('k6 introuvable : installer k6 et le rendre accessible dans PATH')
    version = subprocess.check_output([str(exe),'version'],text=True).strip()
    commit = subprocess.check_output(['git','rev-parse','HEAD'],cwd=ROOT,text=True).strip()
    manifest = {'variant': a.variant,'network':a.network,'size':size,'run':run,'seed':42,
                'kafka_consumers':16,'sql_pool':64,'pdu':False,'mock_ms':[300,1500],
                'mock_timeout_ms':5000,'trace_fraction':float(e['OTEL_ECHANTILLONNAGE']),
                'checkout_commit':commit,'k6_version':version,'project':project}
    (out/'manifest.json').write_text(json.dumps(manifest,indent=2),encoding='utf-8')
    try:
        with (out/'compose.log').open('x',encoding='utf-8') as log:
            subprocess.run(compose+['up','-d','--build','api-gateway','drone-service','fleet-management-service',
                                     'commande-service','slice-service','jaeger','prometheus'],env=e,stdout=log,stderr=subprocess.STDOUT,check=True)
        # Allow readiness and at least one scrape, as in the slow network probes.
        time.sleep(30)
        start = time.time()
        with (out/'k6.log').open('x',encoding='utf-8') as log, (out/'resources.jsonl').open('x',encoding='utf-8') as resources:
            proc = subprocess.Popen([str(exe),'run','--quiet','--summary-export',str(out/'summary.json'),
                                     str(ROOT/'k6/phase3/fleet-smoke.js')],env=e,stdout=log,stderr=subprocess.STDOUT)
            pressure = 0
            while proc.poll() is None:
                stats=subprocess.run(['docker','stats','--no-stream','--format','{{json .}}'],capture_output=True,text=True)
                rows=[json.loads(l) for l in stats.stdout.splitlines() if l.strip()]
                selected=[r for r in rows if r['Name'].startswith(project+'-')]
                for r in selected: resources.write(json.dumps({'timestamp':time.time(),**r})+'\n')
                resources.flush()
                pressure = pressure+1 if sum(float(r['MemPerc'].rstrip('%')) for r in selected)>=95 else 0
                available=host_available_bytes()
                reason = ('Supervision indisponible' if stats.returncode or len(selected)<13 else
                          'RAM Docker >=95 %' if pressure>=2 else
                          'RAM Windows libre <1 Gio' if available is not None and available<1024**3 else
                          'Disque libre <5 Gio' if shutil.disk_usage(ROOT).free<5*1024**3 else None)
                if reason:
                    (out/'safety-stop.txt').write_text(reason,encoding='utf-8');proc.terminate();break
                try: proc.wait(timeout=3)
                except subprocess.TimeoutExpired: pass
            code=proc.wait()
        (out/'exit-code.txt').write_text(str(code),encoding='utf-8')
        # A final scrape after completion; retain raw time series even on failed k6.
        time.sleep(7); end=time.time()
        for filename,expression in {
            'up':'up', 'inflight':'candronex_reseau_appels_en_cours',
            'waiting':'candronex_reseau_appels_en_attente', 'limit':'candronex_reseau_concurrence_max',
            'network_count':'sum by (issue) (candronex_reseau_provisionnement_seconds_count)',
            'network_latency_p95':'histogram_quantile(0.95, sum by (le) (rate(candronex_reseau_provisionnement_seconds_bucket[1m])))',
            'wait_latency_p95':'histogram_quantile(0.95, sum by (le) (rate(candronex_reseau_attente_seconds_bucket[1m])))'
        }.items():
            try:
                result=json_get('http://127.0.0.1:9090/api/v1/query_range',{'query':expression,'start':start,'end':end,'step':5})
                (out/f'prom-{filename}.json').write_text(json.dumps(result),encoding='utf-8')
            except Exception as exc:
                (out/f'prom-{filename}-error.txt').write_text(str(exc),encoding='utf-8')
        records=[]
        for line in (out/'k6.log').read_text(encoding='utf-8',errors='replace').splitlines():
            # k6's text logger escapes the inner JSON string.
            m=re.search(r'msg=("P3_RECORD .*?") source=console',line)
            if m:
                records.append(json.loads(json.loads(m.group(1))[len('P3_RECORD '):]))
        (out/'records.json').write_text(json.dumps(records,indent=2),encoding='utf-8')
        orders=[r for r in records if r['kind']=='order']
        if orders:
            import uuid
            oid=str(uuid.UUID(orders[0]['orderId']))
            for db, sql, dest in [('commande','export-commandes.sql','commandes.csv'),('slice','export-slices.sql','slices.csv')]:
                with (ROOT/'k6/phase3'/sql).open('rb') as q, (out/dest).open('xb') as destfile:
                    subprocess.run(['docker','exec','-i',f'{project}-{db}-db-1','psql','-X','-q','-v','ON_ERROR_STOP=1',
                                    '-U',db,'-d',db,'-v','ordre_id='+oid],stdin=q,stdout=destfile,check=True)
            result=analyze(load(out/'commandes.csv'),load(out/'slices.csv'),size)
            (out/'analysis.json').write_text(json.dumps(result,indent=2,allow_nan=False),encoding='utf-8')
        if a.trace:
            for service in ('commande-service','slice-service','fleet-management-service'):
                try:
                    traces=json_get('http://127.0.0.1:16686/api/traces',{'service':service,'start':int(start*1e6),'end':int(end*1e6),'limit':100})
                    (out/f'traces-{service}.json').write_text(json.dumps(traces),encoding='utf-8')
                except Exception as exc:
                    (out/f'traces-{service}-error.txt').write_text(str(exc),encoding='utf-8')
        print(label,'code',code,'evidence',bool(orders),flush=True)
        return code
    finally:
        # Disposable containers/networks only; no volumes removed.
        with (out/'compose-stop.log').open('x',encoding='utf-8') as log:
            subprocess.run(compose+['down'],env=e,stdout=log,stderr=subprocess.STDOUT,check=False)


if __name__=='__main__':
    sys.exit(main())
