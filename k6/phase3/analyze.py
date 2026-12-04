"""Analyse locale, sans dépendance externe. Ne crée aucune mesure fictive."""
import argparse
import csv
import json
import math
from collections import defaultdict
from datetime import datetime
from pathlib import Path

REQUIRED = {"C2", "IMAGERIE"}
SUCCESS = {"ACTIF", "CONFIGURED"}
TERMINAL = SUCCESS | {"ECHEC", "ECHEC_INDETERMINE", "ANNULE", "COMPENSE", "ECHEC_COMPENSATION", "FAILED", "CANCELLED"}


def timestamp(value):
    if not value:
        return None
    parsed = datetime.fromisoformat(value.replace("Z", "+00:00"))
    if parsed.tzinfo is None:
        raise ValueError("Horodatage sans fuseau : " + value)
    return parsed


def percentile(values, p):
    """Percentile empirique nearest-rank (à confirmer pour le protocole final)."""
    if not values:
        return None
    return sorted(values)[math.ceil(p * len(values)) - 1]


def safe_value(value):
    return "incomplet" if value == math.inf else value


def analyze(commands, slices, expected, submitted_at=None):
    if expected not in (10, 50, 100):
        raise ValueError("Taille attendue : 10, 50 ou 100")
    if not commands:
        raise ValueError("Aucun élément attendu trouvé dans la base commande")
    order_ids = {r['ordre_id'] for r in commands}
    clients = {r['client_id'] for r in commands}
    fleets = {r['flotte_id'] for r in commands}
    accepted_set = {timestamp(r['accepted_at']) for r in commands}
    if len(order_ids)!=1 or len(clients)!=1 or len(fleets)!=1 or '' in fleets or len(accepted_set)!=1 or None in accepted_set:
        raise ValueError("Ordre, client, flotte ou acceptedAt incohérent/absent")
    accepted = next(iter(accepted_set))
    roster = defaultdict(dict)
    elements = {}
    for r in commands:
        eid, drone, kind = r['element_id'], r['drone_id'], r['type_service']
        if eid in elements or kind in roster[drone]:
            raise ValueError("Élément attendu dupliqué")
        elements[eid] = r
        roster[drone][kind] = eid
    if len(roster)!=expected or any(set(x)!=REQUIRED for x in roster.values()):
        raise ValueError("Roster attendu incorrect : chaque drone doit avoir C2 et IMAGERIE")
    received = {}
    for s in slices:
        eid = s['element_id']
        if eid not in elements or eid in received:
            raise ValueError("Élément réseau inattendu ou dupliqué : " + eid)
        e = elements[eid]
        for key in ('ordre_id','client_id','drone_id','type_service'):
            if s[key]!=e[key]:
                raise ValueError("Incohérence de correspondance : " + key)
        if timestamp(s['accepted_at'])!=accepted:
            raise ValueError("acceptedAt différent entre commande et slice")
        received[eid]=s
    confirmations = {}
    terminals = {}
    for eid,s in received.items():
        completed=timestamp(s.get('completed_at'))
        if completed is not None and completed < accepted:
            raise ValueError("Fin terminale antérieure à acceptedAt")
        if s['etat'] in TERMINAL and completed is not None:
            terminals[eid]=completed
        if s['etat'] in SUCCESS:
            configured=timestamp(s['configured_at'])
            if configured is None or configured < accepted:
                raise ValueError("Confirmation absente ou antérieure à acceptedAt")
            confirmations[eid]=configured
            if completed is not None and completed < configured:
                raise ValueError("Fin terminale antérieure à la confirmation")
    delays=[]
    details=[]
    for drone, types in sorted(roster.items()):
        complete=all(eid in confirmations for eid in types.values())
        delay=(max(confirmations[eid] for eid in types.values())-accepted).total_seconds() if complete else math.inf
        delays.append(delay)
        details.append({'drone_id':drone,'complete':complete,'delai_s':safe_value(delay)})
    success=len(confirmations)==2*expected
    first=min(confirmations.values()) if confirmations else None
    last=max(confirmations.values()) if success else None
    persisted={timestamp(r.get('submitted_at')) for r in commands}
    if len(persisted)!=1:
        raise ValueError("submittedAt incohérent dans le roster")
    stored=next(iter(persisted))
    submitted=timestamp(submitted_at) or stored
    if stored is not None and submitted != stored:
        raise ValueError("submittedAt fourni différent de la valeur persistée")
    if submitted and submitted>accepted:
        raise ValueError("submittedAt après acceptedAt : vérifier les horloges")
    terminal=max(terminals.values()) if len(terminals)==2*expected else None
    return {
        'ordre_id':next(iter(order_ids)), 'flotte_id':next(iter(fleets)),
        'drones_attendus':expected,'elements_attendus':2*expected,
        'elements_recus':len(received),'elements_configures':len(confirmations),
        'elements_jamais_recus':2*expected-len(received),
        'drones_incomplets':sum(x==math.inf for x in delays),
        'drones_au_dela_5s':sum(x>5 for x in delays),
        'p50_s':safe_value(percentile(delays,.50)), 'p95_s':safe_value(percentile(delays,.95)),
        'p99_s':safe_value(percentile(delays,.99)),
        'premiere_confirmation_depuis_acceptation_s':(first-accepted).total_seconds() if first else None,
        'configuration_complete':success,
        'configuration_complete_depuis_acceptation_s':(last-accepted).total_seconds() if last else None,
        'configuration_complete_depuis_soumission_s':(last-submitted).total_seconds() if last and submitted else None,
        'acceptation_depuis_soumission_s':(accepted-submitted).total_seconds() if submitted else None,
        'completed_at_terminal':terminal.isoformat() if terminal else None,
        'elements_terminaux_horodates':len(terminals),
        'achevement_terminal_depuis_acceptation_s':(terminal-accepted).total_seconds() if terminal else None,
        'achevement_terminal_depuis_soumission_s':(terminal-submitted).total_seconds() if terminal and submitted else None,
        'note':'Achèvement terminal distinct du succès complet ; si une fin manque, aucune date terminale globale.',
        'details':details,
    }


def load(path):
    with open(path, encoding='utf-8-sig', newline='') as f:
        return list(csv.DictReader(f))


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--commandes',required=True)
    p.add_argument('--slices',required=True)
    p.add_argument('--taille',type=int,required=True)
    p.add_argument('--submitted-at')
    p.add_argument('--output',required=True)
    a=p.parse_args()
    result=analyze(load(a.commandes),load(a.slices),a.taille,a.submitted_at)
    Path(a.output).write_text(json.dumps(result,ensure_ascii=False,indent=2,allow_nan=False)+'\n',encoding='utf-8')


if __name__=='__main__':
    main()
