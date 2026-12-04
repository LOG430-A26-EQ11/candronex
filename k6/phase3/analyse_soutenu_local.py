"""Synthèse reproductible des paliers locaux, avec cohortes séparées par identifiant."""
import argparse
import csv
import json
import math
from collections import defaultdict
from pathlib import Path
from analyze import analyze, percentile, safe_value


def evaluate(folder):
    s=json.loads((folder/'summary.json').read_text(encoding='utf-8'))
    cfg=s['configuration'];m=s['metrics']
    def val(name,key):return m.get(name,{}).get('values',{}).get(key)
    r={'configuration':cfg,'process_exit_code':int((folder/'exit-code.txt').read_text()),
       'palier_operations':val('b2b_operations{scenario:palier}','count'),
       'palier_orders':val('ordres_acceptes{scenario:palier}','count'),
       'palier_error_rate':val('b2b_erreurs{scenario:palier}','rate'),
       'dropped_iterations':val('dropped_iterations','count'),
       'boundary_skipped':val('boundary_iterations_skipped','count'),
       'order_http_p95_ms':val('b2b_latence_ms{scenario:palier,operation:commande}','p(95)'),
       'read_drone_p95_ms':val('b2b_latence_ms{scenario:palier,consultation:drone}','p(95)'),
       'read_follow_p95_ms':val('b2b_latence_ms{scenario:palier,consultation:suivi}','p(95)'),
       'business':None}
    cp=folder/'commandes.csv';sp=folder/'slices.csv'
    if cp.exists() and sp.exists():
        with cp.open(encoding='utf-8-sig',newline='') as f:c=list(csv.DictReader(f))
        with sp.open(encoding='utf-8-sig',newline='') as f:sl=list(csv.DictReader(f))
        orders=defaultdict(list);received=defaultdict(list)
        for x in c:orders[x['ordre_id']].append(x)
        for x in sl:received[x['ordre_id']].append(x)
        delays=[];expected=configured=0;count=0
        for oid,rows in orders.items():
            if int(rows[0]['cle_idempotence'][-7:])<cfg['offset']:continue
            a=analyze(rows,received[oid],10)
            count+=1;expected+=a['elements_attendus'];configured+=a['elements_configures']
            delays.extend(math.inf if d['delai_s']=='incomplet' else d['delai_s'] for d in a['details'])
        if delays:
            r['business']={'persisted_palier_orders':count,'expected_elements':expected,'configured_elements':configured,
                           'drone_p95_s':safe_value(percentile(delays,.95)),
                           'drones_over_5s':sum(d>5 for d in delays),
                           'note':'Cohorte durable du palier ; snapshot après observation, incomplets conservés.'}
    return r


def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('folder',type=Path);p.add_argument('--output',type=Path,required=True)
    a=p.parse_args();r=evaluate(a.folder)
    with a.output.open('x',encoding='utf-8') as f:json.dump(r,f,indent=2,ensure_ascii=False,allow_nan=False)


if __name__=='__main__':main()
