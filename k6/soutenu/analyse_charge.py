"""Rapprochement des exports métier et métriques de cohorte, sans accès réseau."""
import argparse
import json
import math
import sys
from collections import defaultdict
from datetime import timedelta
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent/'phase3'))
from analyze import analyze, load, percentile, timestamp, safe_value, TERMINAL, SUCCESS


def analyse(commands, slices, size, start, end, sample_s, observed_until):
    start, end, observed_until = map(timestamp, (start,end,observed_until))
    if not start or not end or not observed_until or not start < end <= observed_until or type(sample_s) is not int or sample_s <= 0:
        raise ValueError('Fenêtre et pas explicites requis, fin observation >= fin charge')
    groups=defaultdict(list)
    for r in commands: groups[r['ordre_id']].append(r)
    if not groups: raise ValueError('Roster vide : aucune conclusion')
    sg=defaultdict(list)
    unrelated=0
    for row in slices:
        if row['ordre_id'] in groups: sg[row['ordre_id']].append(row)
        else: unrelated+=1
    results=[]
    events=defaultdict(int)
    confirmations=0; terminals=0; late=0
    for oid, rows in groups.items():
        accepted=timestamp(rows[0]['accepted_at'])
        if accepted>observed_until: raise ValueError('Acceptation après snapshot')
        received=sg[oid]
        result=analyze(rows,received,size)
        results.append(result)
        events[accepted]+=len(rows)
        for r in received:
            terminal=timestamp(r.get('completed_at'))
            configured=timestamp(r.get('configured_at'))
            if (terminal and terminal>observed_until) or (configured and configured>observed_until):
                raise ValueError('Horodatage après observation finale')
            if terminal and r['etat'] in TERMINAL:
                events[terminal]-=1
                if start<=terminal<end: terminals+=1
            if configured and r['etat'] in SUCCESS and start<=configured<end: confirmations+=1
        if accepted>=end: late+=1
    delays=[math.inf if d['delai_s']=='incomplet' else d['delai_s'] for r in results for d in r['details']]
    ordered=iter(sorted(events.items()))
    current=next(ordered,None); pending=0; series=[]; t=start
    while True:
        while current and current[0]<=t:
            pending+=current[1]; current=next(ordered,None)
        series.append({'at':t.isoformat(),'accepted_non_terminal':pending})
        if t==observed_until:break
        t=min(t+timedelta(seconds=sample_s),observed_until)
    duration=(end-start).total_seconds()
    return {'orders_persisted':len(results),'orders_accepted_in_window':sum(start<=timestamp(r[0]['accepted_at'])<end for r in groups.values()),
        'orders_accepted_after_window':late,'elements_expected':sum(r['elements_attendus'] for r in results),
        'elements_missing':sum(r['elements_jamais_recus'] for r in results),
        'incomplete_drones':sum(r['drones_incomplets'] for r in results),
        'cohort_drone_p50_s':safe_value(percentile(delays,.50)),
        'cohort_drone_p95_s':safe_value(percentile(delays,.95)),
        'cohort_drone_p99_s':safe_value(percentile(delays,.99)),
        'terminal_elements_in_window':terminals,'configured_elements_in_window':confirmations,
        'terminal_per_s':terminals/duration,'configured_per_s':confirmations/duration,
        'unrelated_slice_rows_ignored':unrelated,'backlog':series,
        'note':'Backlog métier du roster accepté, pas lag Kafka. Cohorte persistée seulement ; comparer aux requêtes HTTP, y compris refus et expirations.'}


def main():
    p=argparse.ArgumentParser(description=__doc__)
    for name in ('commandes','slices','start','end','observed-until','output'):p.add_argument('--'+name,required=True)
    p.add_argument('--size',type=int,required=True)
    p.add_argument('--sample-s',type=int,required=True)
    a=p.parse_args()
    result=analyse(load(a.commandes),load(a.slices),a.size,a.start,a.end,a.sample_s,a.observed_until)
    with Path(a.output).open('x',encoding='utf-8') as f:json.dump(result,f,indent=2,ensure_ascii=False,allow_nan=False)


if __name__=='__main__':main()
