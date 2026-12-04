"""Planifier la reprise de la campagne A publiée, sans exécuter ni déployer."""
import argparse
import json
from pathlib import Path
from audit_resultats import audit_folder


def plan_reprise(folder):
    audit=audit_folder(folder)
    env=audit['environment']; o=env['options']
    if audit['issues'] or audit['trials_with_issues'] or o['variante']!='A':
        raise ValueError('Campagne A non vérifiée')
    if o['concurrence']!=64 or o['graine']!=42 or o['tailles']!=[10,50,100] or o['taux']!=[0,.05] or o['repetitions']!=5:
        raise ValueError('Campagne différente de la reprise approuvée')
    trials=[]
    for f in sorted(folder.glob('taux*.json')):
        r=json.loads(f.read_text(encoding='utf-8')); k=r['k6']
        trials.append({'variant':'B','status':'planned','reference_A':f.name,
            'fleet_size':k['taille'],'repeat':k['repetition'],'failure_rate':r['taux_echec'],
            'seed':o['graine'],'network_concurrency':o['concurrence'],
            'network_timeout_ms':env['mock']['delai_attente_ms'],
            'latency_min_ms':env['mock']['latence_ms'][0],'latency_max_ms':env['mock']['latence_ms'][1],
            'identity_rule':'UC17-{taille}-{repetition}-{index}; mêmes IMSI et ICCID via flotte-uc17.js',
            'warmup_count':o['echauffement']})
    return {'decision':'B - réutilisation conditionnelle des résultats isolés A',
        'status':'blocked_pending_parity','reference_A_commit':env['commit'],
        'reference_A_docker_capacity':env['docker'],
        'workload':'k6/flotte-uc17.js (identique au script A)',
        'parity_requirements':['même matériel et ressources effectives totales, Kafka inclus',
            'mêmes versions PostgreSQL, données et configurations',
            'même comportement mesuré du mock, dont stockage/effets supplémentaires en B',
            'même graine, identités réseau, réinitialisation et échauffement',
            'même instrumentation, passerelle, temporisation et script de charge',
            'validation des preuves et commit B exact'],
        'parity_verified':False,'trials':trials,'executed':False}


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('folder',type=Path);p.add_argument('--output',type=Path,required=True)
    a=p.parse_args()
    with a.output.open('x',encoding='utf-8') as f:
        json.dump(plan_reprise(a.folder),f,indent=2,ensure_ascii=False);f.write('\n')


if __name__=='__main__':main()
