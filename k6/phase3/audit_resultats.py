"""Audit indépendant des résultats UC-17 existants (aucun appel externe)."""
import argparse
import csv
import json
import math
import statistics
from collections import defaultdict
from datetime import datetime
from pathlib import Path


def stamp(x):
    if x is None: return None
    d=datetime.fromisoformat(x.replace('Z','+00:00'))
    if d.tzinfo is None: raise ValueError('Horodatage sans fuseau')
    return d.timestamp()


def percentile(xs,p):
    return sorted(xs)[math.ceil(len(xs)*p)-1] if xs else math.nan


def same(x,y,tol=1e-6):
    return x==y or (math.isnan(x) and math.isnan(y)) or abs(x-y)<=tol


def audit_trial(raw):
    r=raw['k6']; n=r['taille']; rep=r['repetition']
    expected={(f'UC17-{n}-{rep}-{i}',s) for i in range(n) for s in ('C2','IMAGERIE')}
    rows=raw['services']; actual={(s['drone_id'],s['type_service']) for s in rows}
    issues=[]
    if actual!=expected or len(rows)!=len(actual):issues.append('roster absent, supplémentaire ou dupliqué')
    if len(raw['commande'])!=1:raise ValueError('Commande unique requise')
    c=raw['commande'][0]; accepted=stamp(c['accepted_at']); submitted=stamp(c['submitted_at'])
    if c['id']!=r['ordreId'] or c['flotte_id']!=r['flotteId'] or c['client_id']!='inspectra-demo':
        issues.append('identité ordre/flotte/client incohérente')
    if abs(submitted-r['submittedAt']/1000)>1e-6 or submitted>accepted:issues.append('submittedAt incohérent')
    if len({s['element_id'] for s in rows})!=len(rows):issues.append('element_id dupliqué')
    for s in rows:
        if s['commande_id']!=c['id'] or s['client_id']!=c['client_id'] or stamp(s['accepted_at'])!=accepted:
            issues.append('lien commande/client/accepted_at incohérent')
        activated,completed=stamp(s['activated_at']),stamp(s['completed_at'])
        if (activated is not None and activated<accepted) or (completed is not None and completed<accepted):
            issues.append('horodatage impossible')
        if s['etat']=='ACTIF' and (activated is None or completed is None or completed<activated):
            issues.append('confirmation active incomplète')
    by_drone=defaultdict(list)
    for s in rows:by_drone[s['drone_id']].append(s)
    delays=[]
    for i in range(n):
        ds=by_drone[f'UC17-{n}-{rep}-{i}']
        complete=len(ds)==2 and {s['type_service'] for s in ds}=={'C2','IMAGERIE'} and all(s['etat']=='ACTIF' and s['activated_at'] for s in ds)
        delays.append(max(stamp(s['activated_at']) for s in ds)-accepted if complete else math.inf)
    act=[stamp(s['activated_at']) for s in rows if s['etat']=='ACTIF' and s['activated_at']]
    fins=[stamp(s['completed_at']) for s in rows if s['completed_at']]
    complete=len(fins)==2*n
    fin=max(fins)-submitted if complete else math.inf
    suivi=r['suivi']
    if not suivi:issues.append('suivi absent')
    metrics={
        'http_statut':r['premiere']['statut'],'http_ms':r['premiere']['dureeMs'],'renvois':r['renvois'],
        'acceptation_depuis_envoi_s':accepted-submitted,'elements_configures':len(act),
        'elements_non_configures':2*n-len(act),'premier_configure_depuis_envoi_s':min(act)-submitted if act else math.inf,
        'fin_terminale_depuis_envoi_s':fin,'succes_complet_depuis_envoi_s':fin if len(act)==2*n else math.inf,
        'drone_p50_s':percentile(delays,.50),'drone_p95_s':percentile(delays,.95),'drone_p99_s':percentile(delays,.99),
        'drones_au_dela_de_5s':sum(d>5 for d in delays),'elements_par_s':len(act)/(max(act)-accepted) if act else 0,
        'fraicheur_suivi_s':suivi[-1]['ms']/1000-fin if complete and r['termine'] and suivi else math.nan,
        'suivi_p95_ms':percentile([s['dureeMs'] for s in suivi],.95),
        'suivi_erreurs':sum(s['statut']!=200 for s in suivi)}
    for key,value in metrics.items():
        if not same(value,raw['mesures'][key]):issues.append('mesure divergente : '+key)
    return {'key':(str(raw['variante']),float(raw['taux_echec']),n,rep),'issues':issues,'metrics':metrics,
            'delays':delays,'concurrency':raw['concurrence'],'seed':raw['graine'],
            'resource_samples':len(raw['ressources']),'terminal_observed':r['termine'],
            'expected_elements':2*n,'actual_elements':len(rows)}


def audit_folder(path):
    env=json.loads((path/'environnement.json').read_text(encoding='utf-8'))
    with (path/'resume.csv').open(encoding='utf-8',newline='') as f:
        csv_rows=list(csv.DictReader(f))
    index={(r['variante'],float(r['taux_echec']),int(r['drones']),int(r['repetition'])):r for r in csv_rows}
    if len(index)!=len(csv_rows):raise ValueError('Doublon dans le résumé CSV')
    results=[audit_trial(json.loads(p.read_text(encoding='utf-8'))) for p in sorted(path.glob('taux*.json'))]
    expected={(env['options']['variante'],r,n,i) for r in env['options']['taux'] for n in env['options']['tailles'] for i in range(1,env['options']['repetitions']+1)}
    keys={tuple(r['key']) for r in results}
    issues=[]
    if keys!=expected or keys!=set(index) or len(keys)!=len(results):issues.append('Plan, CSV et fichiers bruts différents')
    for r in results:
        row=index.get(tuple(r['key']))
        if row:
            for k,v in r['metrics'].items():
                if not same(v,float(row[k]),.000501):r['issues'].append('CSV divergent : '+k)
        if r['concurrency']!=env['options']['concurrence'] or r['seed']!=env['options']['graine']:
            r['issues'].append('Concurrence/graine différente du manifeste')
        if not r['resource_samples']:r['issues'].append('Aucun échantillon de ressources')
    grouped=defaultdict(list)
    for r in results:grouped[tuple(r['key'][1:3])].append(r)
    summary=[]
    for (failure,n),rs in sorted(grouped.items()):
        def med(k):return statistics.median(r['metrics'][k] for r in rs)
        def total(k):return sum(r['metrics'][k] for r in rs)
        pooled=[x for r in rs for x in r['delays']]
        summary.append({'failure_rate':failure,'drones':n,'repetitions':len(rs),
            'http_median_ms':med('http_ms'),'http_p95_ms':percentile([r['metrics']['http_ms'] for r in rs],.95),
            'drone_p95_median_s':med('drone_p95_s'),'drone_p95_pooled_s':percentile(pooled,.95),
            'drone_p95_min_s':min(r['metrics']['drone_p95_s'] for r in rs),
            'drone_p95_max_s':max(r['metrics']['drone_p95_s'] for r in rs),
            'terminal_median_s':med('fin_terminale_depuis_envoi_s'),
            'configured':total('elements_configures'),'not_configured':total('elements_non_configures'),
            'drones_over_5s':total('drones_au_dela_de_5s'),'resource_samples':sum(r['resource_samples'] for r in rs)})
    return {'environment':env,'issues':issues,'trials':len(results),'trials_with_issues':sum(bool(r['issues']) for r in results),
            'trial_issues':[{'key':r['key'],'issues':r['issues']} for r in results if r['issues']],
            'terminal_observed':sum(r['terminal_observed'] for r in results),
            'http_201':sum(r['metrics']['http_statut']==201 for r in results),'renvois':sum(r['metrics']['renvois'] for r in results),
            'summary':summary}


def finite_json(obj):
    if isinstance(obj,float) and not math.isfinite(obj):return 'incomplet' if math.isinf(obj) else None
    if isinstance(obj,dict):return {k:finite_json(v) for k,v in obj.items()}
    if isinstance(obj,(list,tuple)):return [finite_json(v) for v in obj]
    return obj


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('folder',type=Path);p.add_argument('--output',type=Path)
    a=p.parse_args();result=audit_folder(a.folder)
    out=json.dumps(finite_json(result),ensure_ascii=False,indent=2,allow_nan=False)
    if a.output:a.output.write_text(out+'\n',encoding='utf-8')
    else:print(out)
    return int(bool(result['issues'] or result['trials_with_issues']))


if __name__=='__main__':raise SystemExit(main())
