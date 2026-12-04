"""Validate declared A/B experiment conditions; never launches or resets a stack."""
import argparse
import json
import re
from pathlib import Path

# Values below come from §6.5, not a choice of deployment strategy.
SHARED = ('scenario', 'fleet_size', 'data_fingerprint', 'mock_fingerprint',
          'postgres_version', 'seed', 'latency_min_ms', 'latency_max_ms',
          'failure_rate', 'network_concurrency', 'network_timeout_ms',
          'total_cpu', 'total_ram_bytes', 'otel_sampling', 'workload_fingerprint',
          'repeat', 'warmup', 'mock_adapter')


def validate(a, b):
    errors = []
    for name, m in [('A', a), ('B', b)]:
        if m.get('variant') != name:
            errors.append(f'{name}: variant incorrecte')
        for key in (*SHARED, 'commit', 'broker_in_budget', 'reset_verified', 'mock_restarted'):
            if key not in m or m[key] is None or m[key] == '':
                errors.append(f'{name}: {key} absent')
        if not re.fullmatch(r'[0-9a-f]{40}', str(m.get('commit', ''))):
            errors.append(f'{name}: commit Git complet requis')
        for key in ('reset_verified', 'mock_restarted'):
            if m.get(key) is not True:
                errors.append(f'{name}: {key} non confirmé')
        if m.get('mock_adapter') != 'mock':
            errors.append(f'{name}: NETWORK_ADAPTER doit être mock')
        if m.get('fleet_size') not in (10, 50, 100):
            errors.append(f'{name}: taille de flotte invalide')
        if m.get('scenario') not in ('nominal', 'degrade', 'ralenti', 'combine', 'caracterisation', 'soutenu'):
            errors.append(f'{name}: scénario inconnu')
        if m.get('scenario') != 'ralenti' and (m.get('latency_min_ms'), m.get('latency_max_ms')) != (300, 1500):
            errors.append(f'{name}: latence de référence non conforme')
        if m.get('scenario') == 'degrade' and m.get('failure_rate') != .05:
            errors.append(f'{name}: taux de panne dégradé différent de 5 %')
        if m.get('scenario') == 'nominal' and m.get('failure_rate') != 0:
            errors.append(f'{name}: pannes dans le scénario nominal')
        if m.get('network_timeout_ms') != 5000:
            errors.append(f'{name}: timeout réseau validé 5000 ms')
        if m.get('network_concurrency') not in (16,32,64):
            errors.append(f'{name}: concurrence hors niveaux approuvés')
        if m.get('scenario') == 'ralenti':
            if (m.get('latency_min_ms'),m.get('latency_max_ms')) not in ((600,3000),(900,4500)) or m.get('failure_rate')!=0:
                errors.append(f'{name}: profil ralentissement non conforme')
        if m.get('scenario') == 'soutenu':
            for key, val in {'ramp_s':60, 'hold_s':300, 'rate':1000, 'mix':[60,30,10], 'fleet_size':10,'read_mix':[30,30]}.items():
                if m.get(key) != val:
                    errors.append(f'{name}: {key} non conforme au protocole soutenu')
        if m.get('scenario') == 'caracterisation':
            if m.get('rate') not in (1,5,10,25,50,100,300,600):
                errors.append(f'{name}: palier non approuvé')
            for key,val in {'ramp_s':30,'hold_s':120,'mix':[60,30,10],'fleet_size':10,'read_mix':[30,30]}.items():
                if m.get(key)!=val:errors.append(f'{name}: {key} non conforme à la caractérisation')
        if m.get('scenario') in ('caracterisation','soutenu'):
            for key in ('pre_vus','max_vus'):
                if type(m.get(key)) is not int or m[key]<1:errors.append(f'{name}: {key} positif explicite requis')
            if m.get('pre_vus')!=m.get('max_vus'):errors.append(f'{name}: VU non préalloués')
            if m.get('fleet_policy') not in ('unique','cycle'):errors.append(f'{name}: politique de flotte requise')
        if m.get('scenario')=='combine':
            if m.get('fleet_size')!=50 or m.get('order_count')!=5:
                errors.append(f'{name}: profil combiné validé : 5 flottes de 50')
            for key in ('order_count','consult_rate','consult_seconds','consult_vus'):
                if type(m.get(key)) is not int or m[key]<1:errors.append(f'{name}: {key} explicite requis')
        for key in ('total_cpu', 'total_ram_bytes', 'network_concurrency', 'network_timeout_ms'):
            v=m.get(key)
            if not isinstance(v,(int,float)) or isinstance(v,bool) or v<=0:
                errors.append(f'{name}: {key} doit être positif')
        if not isinstance(m.get('seed'), int) or isinstance(m.get('seed'),bool):
            errors.append(f'{name}: graine entière requise')
        if m.get('warmup') is not True:
            errors.append(f'{name}: réchauffement non confirmé')
    for key in SHARED:
        if a.get(key) != b.get(key):
            errors.append(f'A/B: {key} différent')
    for key in ('ramp_s','hold_s','rate','mix','read_mix','pre_vus','max_vus','fleet_policy',
                'order_count','consult_rate','consult_seconds','consult_vus'):
        if a.get(key)!=b.get(key):errors.append(f'A/B: {key} différent')
    if a.get('broker_in_budget') is not False:
        errors.append('A: confirmer absence du broker dans la baseline REST')
    if b.get('broker_in_budget') is not True:
        errors.append('B: broker doit être inclus dans le budget')
    return errors


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('a', type=Path); p.add_argument('b', type=Path)
    args=p.parse_args()
    errors=validate(json.loads(args.a.read_text()),json.loads(args.b.read_text()))
    print(json.dumps({'declared_conditions_match':not errors,'errors':errors,
                      'note':'Validation déclarative uniquement; ne prouve ni les ressources effectives ni les mesures.'},ensure_ascii=False,indent=2))
    return int(bool(errors))

if __name__=='__main__':
    raise SystemExit(main())
