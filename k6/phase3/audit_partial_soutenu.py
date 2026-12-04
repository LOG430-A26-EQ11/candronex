"""Analyse des points réellement reçus lorsqu'un arrêt de sécurité prive k6 de résumé."""
import argparse
import collections
import csv
import json
from pathlib import Path


def partial(folder):
    counts=collections.defaultdict(float);times=[]
    for line in (folder/'raw.jsonl').open(encoding='utf-8'):
        try:d=json.loads(line)
        except json.JSONDecodeError:continue # dernière ligne potentiellement interrompue
        if d.get('type')!='Point' or d['metric'] not in ('b2b_operations','b2b_erreurs','dropped_iterations','ordres_acceptes'):
            continue
        x=d['data'];scenario=x.get('tags',{}).get('scenario','unknown')
        counts[(scenario,d['metric'])]+=x['value'];times.append(x['time'])
    c=[];s=[]
    if (folder/'commandes.csv').exists():
        with (folder/'commandes.csv').open(encoding='utf-8-sig',newline='') as f:c=list(csv.DictReader(f))
    if (folder/'slices.csv').exists():
        with (folder/'slices.csv').open(encoding='utf-8-sig',newline='') as f:s=list(csv.DictReader(f))
    ids={x['ordre_id'] for x in c}
    selected=[x for x in s if x['ordre_id'] in ids]
    reason=(folder/'safety-stop.txt').read_text(encoding='utf-8') if (folder/'safety-stop.txt').exists() else None
    return {'status':'interrupted' if reason else 'partial','safety_reason':reason,
        'first_observed_sample':min(times) if times else None,'last_observed_sample':max(times) if times else None,
        'counters':{f'{k[0]}:{k[1]}':int(v) for k,v in counts.items()},
        'persisted_orders_at_export':len(ids),'expected_elements_at_export':len(c),
        'configured_elements_at_export':sum(x['etat']=='ACTIF' for x in selected),
        'unreceived_elements_at_export':len(c)-len(selected),
        'note':'Compteurs partiels : absence de point ne prouve pas absence d’activité. Snapshot métier postérieur à l’arrêt.'}


def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('folder',type=Path);p.add_argument('--output',type=Path,required=True)
    a=p.parse_args();r=partial(a.folder)
    with a.output.open('x',encoding='utf-8') as f:json.dump(r,f,indent=2,ensure_ascii=False)


if __name__=='__main__':main()
