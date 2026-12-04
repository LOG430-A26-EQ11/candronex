"""Planifier les essais isolés UC-17; ne déploie, ne réinitialise et ne pousse rien."""
import argparse
import json
from pathlib import Path


def plan(first_run, repeats=5, scenario='nominal'):
    if type(first_run) is not int or first_run < 1 or type(repeats) is not int or repeats < 5:
        raise ValueError('Premier run positif et au moins 5 répétitions')
    if first_run + 3*repeats - 1 > 999999:
        raise ValueError('Identifiants de run hors limite (six chiffres)')
    if scenario not in ('nominal','degrade'):
        raise ValueError('Scénario isolé : nominal ou degrade')
    rows=[]
    for size in (10, 50, 100):
        for repeat in range(1,repeats+1):
            run=f'{first_run+len(rows)//2:06d}'
            # Graine déterministe d'une paire : unique par run réservé.
            # Les deux variantes partagent la même graine, sans tirage à l'exécution.
            seed=int(run)
            # Proposition de séquence, pas une randomisation ni une campagne exécutée.
            for variant in ('A','B'):
                rows.append(dict(run_id=run,variant=variant,fleet_size=size,repeat=repeat,
                                 scenario=scenario,seed=seed,failure_rate=0.05 if scenario=='degrade' else 0.0,
                                 status='planned',warmup_verified=False,
                                 reset_verified=False,manifest=None))
    return rows


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--first-run',type=int,required=True)
    p.add_argument('--repeats',type=int,default=5)
    p.add_argument('--scenario',choices=('nominal','degrade'),default='nominal')
    p.add_argument('--output',type=Path,required=True)
    a=p.parse_args()
    rows=plan(a.first_run,a.repeats,a.scenario)
    # Refuse d'écraser une campagne déjà remplie.
    with a.output.open('x',encoding='utf-8') as f:
        json.dump(rows,f,indent=2);f.write('\n')
    print(f'{len(rows)} essais planifiés, aucun exécuté')

if __name__=='__main__':
    main()
