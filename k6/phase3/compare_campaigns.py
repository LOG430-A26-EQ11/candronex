"""Comparer les campagnes isolées A/B seulement lorsque la parité est documentée."""
import argparse
import json
import math
from pathlib import Path
from audit_resultats import audit_folder, audit_trial, finite_json


CONDITIONS=('same_host_and_effective_budget', 'broker_in_B_budget',
            'pdu_disabled_both', 'consumer_parallelism_aligned',
            'same_db_version_and_initial_data', 'same_mock_behaviour_and_cost',
            'same_network_identities_and_attempt_policy', 'same_workload_and_instrumentation',
            'reset_and_warmup_verified', 'clock_consistency')
OPTION_KEYS=('tailles','taux','repetitions','echauffement','concurrence','graine')
CONFIG_KEYS=('drone_id','type_service','sst','sd','dnn','five_qi','arp','ambr_montant','ambr_descendant')


def check_parity(a,b,proof):
    problems=[]
    for label,report in (('A',a),('B',b)):
        if report['issues'] or report['trials_with_issues']:
            problems.append(label+': audit des résultats incomplet')
        if report['environment']['options']['variante']!=label:
            problems.append(label+': mauvaise variante')
    ae,be=a['environment'],b['environment']
    if not ae.get('commit') or ae.get('commit')!=be.get('commit'):
        problems.append('Relance appariée : même commit A/B requis')
    if ae.get('commit')=='4a13407a26e703ab8eb444f51012270869d23e44':
        problems.append('Ancienne campagne A exploratoire, pas la référence approuvée')
    for k in OPTION_KEYS:
        if ae['options'].get(k)!=be['options'].get(k):
            problems.append('Paramètre différent : '+k)
    for k in ('NCPU','MemTotal','ServerVersion','OperatingSystem'):
        if ae['docker'].get(k)!=be['docker'].get(k):
            problems.append('Capacité/environnement Docker différent : '+k)
    if ae.get('mock')!=be.get('mock'):
        problems.append('Paramètres de mock différents')
    if not proof or not isinstance(proof,dict):
        problems.append('Justificatifs de parité absents')
        return problems
    for label,env in (('A',ae),('B',be)):
        if proof.get(label+'_commit')!=env.get('commit'):
            problems.append(label+': commit de preuve non concordant')
    if proof.get('reviewed') is not True or not proof.get('reviewed_by'):
        problems.append('Revue humaine non confirmée')
    conditions=proof.get('conditions') or {}
    for k in CONDITIONS:
        entry=conditions.get(k) or {}
        if entry.get('confirmed') is not True or not isinstance(entry.get('evidence'),str) or not entry['evidence'].strip():
            problems.append('Condition sans preuve : '+k)
    return problems


def config_roster(raw):
    return sorted(tuple(str(s.get(k)) for k in CONFIG_KEYS) for s in raw['services'])


def compare(a_path,b_path,proof):
    a=audit_folder(a_path);b=audit_folder(b_path)
    problems=check_parity(a,b,proof)
    b_files={p.name:p for p in b_path.glob('taux*.json')}
    pairs=[]
    for f in sorted(a_path.glob('taux*.json')):
        if f.name not in b_files:
            problems.append('B: fichier absent '+f.name);continue
        ar=json.loads(f.read_text(encoding='utf-8'))
        br=json.loads(b_files[f.name].read_text(encoding='utf-8'))
        if config_roster(ar)!=config_roster(br):
            problems.append('Configuration réseau différente : '+f.name)
        am,bm=audit_trial(ar)['metrics'],audit_trial(br)['metrics']
        def delta(k):
            x,y=am[k],bm[k]
            return y-x if math.isfinite(x) and math.isfinite(y) else None
        pairs.append({'file':f.name,'fleet_size':ar['k6']['taille'],'repeat':ar['k6']['repetition'],
            'failure_rate':ar['taux_echec'],'http_A_ms':am['http_ms'],'http_B_ms':bm['http_ms'],
            'http_status_A':am['http_statut'],'http_status_B':bm['http_statut'],
            'drone_p95_A_s':am['drone_p95_s'],'drone_p95_B_s':bm['drone_p95_s'],
            'configured_A':am['elements_configures'],'configured_B':bm['elements_configures'],
            'delta_http_B_minus_A_ms':delta('http_ms'),
            'delta_drone_p95_B_minus_A_s':delta('drone_p95_s')})
    # Aucun résultat comparatif officiel en cas de parité non démontrée.
    return {'comparison_ready':not problems,'problems':problems,'paired_trials':len(pairs),
            'interpretation':'Comparaison conditionnelle aux preuves examinées ; aucun résultat causal garanti par le script.',
            'pairs':pairs if not problems else [],'summary_A':a['summary'],
            'summary_B':b['summary'] if not problems else []}


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--a',type=Path,required=True);p.add_argument('--b',type=Path,required=True)
    p.add_argument('--proof',type=Path,required=True);p.add_argument('--output',type=Path,required=True)
    x=p.parse_args()
    if not x.b.is_dir():
        print('Campagne B absente : comparaison impossible, aucune mesure inventée.')
        return 2
    proof=json.loads(x.proof.read_text(encoding='utf-8'))
    result=compare(x.a,x.b,proof)
    with x.output.open('x',encoding='utf-8') as f:json.dump(finite_json(result),f,indent=2,ensure_ascii=False,allow_nan=False)
    return int(not result['comparison_ready'])


if __name__=='__main__':raise SystemExit(main())
