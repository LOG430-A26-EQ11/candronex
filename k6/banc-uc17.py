#!/usr/bin/env python3
"""Banc UC-17 (comparaison A <-> B) : flottes de 10, 50 et 100 drones, deux services par drone, sur le mock.

    python k6/banc-uc17.py --variante A            # campagne complète (2 taux d'échec x 3 tailles x 5 répétitions)
    python k6/banc-uc17.py --variante A --essai    # essai à blanc : 10 drones, 1 répétition

Tout tourne dans le projet Docker « candronex-banc » : seuls SES volumes sont effacés, jamais ceux de « candronex ».
Chaque palier (taux d'échec + taille) repart de bases vides, fait un échauffement, puis les répétitions mesurées.
Chaque répétition a ses propres IMSI, identiques pour A et B : même graine = mêmes latences et mêmes pannes.
Sorties dans k6/resultats/uc17/<variante>/ : un JSON brut par répétition, resume.csv et environnement.json.
"""
import argparse, csv, json, math, os, pathlib, subprocess, sys, threading, time, uuid
from datetime import datetime

RACINE = pathlib.Path(__file__).resolve().parent.parent
PROJET = 'candronex-banc'
COMPOSE = ['docker', 'compose', '-p', PROJET, '-f', 'docker-compose.yml', '-f', 'k6/compose.banc.yml']
K6 = 'grafana/k6:0.54.0'
CIBLE_DRONE_S = 5
MODES = {'A': 'REST', 'B': 'KAFKA'}   # CANDRONEX_ACTIVATION_MODE de commande-service : le seul réglage qui diffère


def lancer(cmd, env=None, capture=True):
    r = subprocess.run(cmd, cwd=RACINE, env={**os.environ, **(env or {})}, text=True, encoding='utf-8',
                       errors='replace', capture_output=capture)
    if r.returncode != 0:
        sys.exit(f"Échec ({r.returncode}) : {' '.join(cmd[:8])}…\n{(r.stdout or '')[-1500:]}\n{(r.stderr or '')[-3000:]}")
    return r.stdout


def effacer():
    """Supprime conteneurs, volumes et réseaux étiquetés « candronex-banc », et rien d'autre.
    Jamais « compose down » : il viserait aussi le réseau open5gs, à nom fixe, partagé avec le système normal."""
    etiquette = f'label=com.docker.compose.project={PROJET}'
    for lister, supprimer in ((['ps', '-aq'], ['rm', '-f', '-v']), (['volume', 'ls', '-q'], ['volume', 'rm']),
                              (['network', 'ls', '-q'], ['network', 'rm'])):
        trouves = lancer(['docker', *lister, '--filter', etiquette]).split()
        if trouves:
            lancer(['docker', *supprimer, *trouves])


def demarrer(env, services):
    """Bases vides : chaque palier repart de zéro."""
    effacer()
    lancer(COMPOSE + ['up', '-d'] + services, env)


def k6(taille, repetition):
    sortie = subprocess.run(
        ['docker', 'run', '--rm', '--network', f'{PROJET}_public', '--env-file', '.env',
         '-e', f'TAILLE={taille}', '-e', f'REPETITION={repetition}', '-v', f'{RACINE / "k6"}:/scripts:ro',
         K6, 'run', '--quiet', '--log-format', 'raw', '/scripts/flotte-uc17.js'],
        cwd=RACINE, text=True, encoding='utf-8', errors='replace', capture_output=True)
    for ligne in (sortie.stdout + '\n' + sortie.stderr).splitlines():
        if ligne.startswith('RESULTAT '):
            return json.loads(ligne[len('RESULTAT '):])
    return {'erreur': (sortie.stdout + sortie.stderr)[-3000:]}


def attendre_pret():
    """Prêt = un ordre d'un seul drone va jusqu'au bout par la passerelle."""
    for essai in range(40):
        r = k6(1, essai)
        if r.get('termine'):
            return
        time.sleep(5)
    sys.exit('Le système du banc ne répond pas.\n' + json.dumps(r)[:3000])


def lignes_sql(service, base, requete):
    sortie = lancer(COMPOSE + ['exec', '-T', service, 'psql', '-U', base, '-d', base, '-At', '-c', requete])
    return [json.loads(l) for l in sortie.splitlines() if l.strip()]


def secondes(iso):
    return datetime.fromisoformat(iso).timestamp() if iso else None


def percentile(valeurs, p):
    """Rang le plus proche, comme percentile_disc ; un drone incomplet vaut l'infini, il n'est jamais exclu."""
    v = sorted(valeurs)
    return v[max(0, math.ceil(p * len(v)) - 1)] if v else math.nan


class Ressources(threading.Thread):
    """Processeur et mémoire de chaque conteneur du banc pendant une répétition (docker stats)."""
    def __init__(self):
        super().__init__(daemon=True)
        self.fin, self.mesures = threading.Event(), []

    def run(self):
        while not self.fin.is_set():
            r = subprocess.run(['docker', 'stats', '--no-stream', '--format', '{{json .}}'],
                               text=True, encoding='utf-8', errors='replace', capture_output=True)
            for l in r.stdout.splitlines():
                try:
                    s = json.loads(l)
                except ValueError:
                    continue
                if s['Name'].startswith(PROJET + '-'):
                    self.mesures.append({'t': time.time(), 'conteneur': s['Name'], 'cpu': s['CPUPerc'], 'memoire': s['MemUsage']})


def analyser(r, services):
    t0 = r['submittedAt'] / 1000
    fin_suivi = r['suivi'][-1]['ms'] / 1000 if r['termine'] else math.inf   # vue par le client, à 0,5 s près
    drones = {f"UC17-{r['taille']}-{r['repetition']}-{i}": [] for i in range(r['taille'])}
    for s in services:
        drones[s['drone_id']].append(s)
    delais = []
    for elements in drones.values():
        complet = len(elements) == 2 and all(e['etat'] == 'ACTIF' for e in elements)
        delais.append(max(secondes(e['activated_at']) for e in elements) - secondes(elements[0]['accepted_at'])
                      if complet else math.inf)
    actifs = [secondes(s['activated_at']) for s in services if s['etat'] == 'ACTIF']
    accepte = min((secondes(s['accepted_at']) for s in services), default=math.nan)
    tout_configure = len(actifs) == 2 * r['taille']
    fins = [secondes(s['completed_at']) for s in services if s['completed_at']]
    tout_termine = len(fins) == 2 * r['taille']
    fin = max(fins) - t0 if tout_termine else math.inf   # completedAt : dernier élément terminal, échecs compris
    consultations = [s['dureeMs'] for s in r['suivi']]
    return {
        'http_statut': r['premiere']['statut'], 'http_ms': r['premiere']['dureeMs'], 'renvois': r['renvois'],
        'acceptation_depuis_envoi_s': accepte - t0,
        'elements_configures': len(actifs), 'elements_non_configures': 2 * r['taille'] - len(actifs),
        'premier_configure_depuis_envoi_s': min(actifs) - t0 if actifs else math.inf,
        'fin_terminale_depuis_envoi_s': fin,
        'succes_complet_depuis_envoi_s': fin if tout_configure else math.inf,
        'drone_p50_s': percentile(delais, .50), 'drone_p95_s': percentile(delais, .95), 'drone_p99_s': percentile(delais, .99),
        'drones_au_dela_de_5s': sum(d > CIBLE_DRONE_S for d in delais),
        'elements_par_s': len(actifs) / (max(actifs) - accepte) if actifs else 0,
        # Retard de l'affichage : fin vue par le client moins fin réelle (précision : 0,5 s de consultation)
        'fraicheur_suivi_s': fin_suivi - fin if tout_termine else math.nan,
        'suivi_p95_ms': percentile(consultations, .95), 'suivi_erreurs': sum(s['statut'] != 200 for s in r['suivi']),
    }


def reglages(args):
    """Variables passées au compose : identiques pour A et B, sauf le mode d'activation."""
    return {'CANDRONEX_ACTIVATION_MODE': MODES[args.variante],
            'RESEAU_CONCURRENCE_MAX': str(args.concurrence),
            # B : chaque consommateur Kafka de slice-service attend la fin de sa configuration. Moins de consommateurs
            # que N plafonnerait B sous la limite de A : on aligne les deux sur N.
            'SLICE_KAFKA_CONCURRENCY': str(args.concurrence),
            # Une activation garde sa connexion pendant l'appel réseau, et le mock en prend une seconde : avec un pool
            # de N connexions, N consommateurs s'y bloquent tous 30 s (mesuré). 2N + 32 laisse la marge, pour A et B.
            'SLICE_DB_POOL_SIZE': str(2 * args.concurrence + 32),
            'CANDRONEX_PDU_ENABLED': 'false',   # UC-18 hors comparaison, et le Kafka du simulateur est absent du banc
            'MOCK_GRAINE': str(args.graine), 'NETWORK_ADAPTER': 'mock',
            'MOCK_LATENCE_MIN_MS': '300', 'MOCK_LATENCE_MAX_MS': '1500', 'MOCK_DELAI_ATTENTE_MS': '5000',
            'OTEL_ECHANTILLONNAGE': '0.01'}


def environnement(args):
    git = lambda *a: lancer(['git', *a]).strip()
    infos = json.loads(lancer(['docker', 'info', '--format', '{{json .}}']))
    return {'date': datetime.now().astimezone().isoformat(), 'options': vars(args), 'commit': git('rev-parse', 'HEAD'),
            'modifications_non_commitees': git('status', '--porcelain').splitlines(),
            'docker': {k: infos[k] for k in ('ServerVersion', 'NCPU', 'MemTotal', 'OperatingSystem')},
            'reglages': reglages(args)}


def main():
    sys.stdout.reconfigure(encoding='utf-8')
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument('--variante', required=True, choices=sorted(MODES), help='A (REST) ou B (chorégraphie)')
    p.add_argument('--tailles', type=int, nargs='+', help='défaut : 10 50 100')
    p.add_argument('--taux', type=float, nargs='+', help="taux d'échec du mock, défaut : 0 0.05")
    p.add_argument('--repetitions', type=int, help='défaut : 5')
    p.add_argument('--echauffement', type=int, help='ordres non mesurés avant chaque palier, défaut : 3')
    p.add_argument('--concurrence', type=int, default=16, help='RESEAU_CONCURRENCE_MAX (la même pour A et B)')
    p.add_argument('--graine', type=int, default=42)
    p.add_argument('--services', nargs='+', help='services à démarrer (B : ajouter le courtier)', default=[
        'api-gateway', 'drone-service', 'fleet-management-service', 'commande-service', 'slice-service', 'jaeger', 'prometheus'])
    p.add_argument('--essai', action='store_true', help='essai à blanc, non officiel : par défaut 10 drones, 0 %%, 1 répétition ; autre dossier')
    p.add_argument('--garder', action='store_true', help='laisser le banc démarré à la fin')
    p.add_argument('--sortie', help="sous-dossier de k6/resultats/uc17 (défaut : la variante), ex. comparaison/A")
    args = p.parse_args()
    defauts = ([10], [0.0], 1, 1) if args.essai else ([10, 50, 100], [0.0, 0.05], 5, 3)
    for option, valeur in zip(('tailles', 'taux', 'repetitions', 'echauffement'), defauts):
        if getattr(args, option) is None:
            setattr(args, option, valeur)
    if not 1 <= args.repetitions <= 80 or not 0 <= args.echauffement <= 19:
        sys.exit('repetitions : 1 à 80 ; echauffement : 0 à 19')   # deux chiffres réservés dans l'IMSI
    autres = [n for n in lancer(['docker', 'ps', '--format', '{{.Names}}']).split() if not n.startswith(PROJET + '-')]
    if autres and not args.essai:
        sys.exit(f"{len(autres)} autres conteneurs tournent et fausseraient les mesures. Les arrêter sans rien effacer :\n"
                 "  docker compose stop")

    dossier = RACINE / 'k6' / 'resultats' / 'uc17' / ((args.sortie or args.variante) + ('-essai' if args.essai else ''))
    if dossier.exists() and not args.essai:
        sys.exit(f'{dossier} existe déjà : le déplacer avant une nouvelle campagne (rien n\'est écrasé).')
    dossier.mkdir(parents=True, exist_ok=True)
    (dossier / 'environnement.json').write_text(json.dumps(environnement(args), indent=2, ensure_ascii=False), encoding='utf-8')

    base = reglages(args)
    print('Construction des images…', flush=True)
    lancer(COMPOSE + ['build'] + [s for s in args.services if s.endswith('-service')], base)

    lignes = []
    for taux in args.taux:
        for taille in args.tailles:
            print(f'\n== variante {args.variante}, échec {taux:.0%}, {taille} drones', flush=True)
            demarrer({**base, 'MOCK_TAUX_ECHEC': str(taux)}, args.services)
            attendre_pret()
            for n in range(args.echauffement):
                k6(taille, 80 + n)
            for rep in range(1, args.repetitions + 1):
                ressources = Ressources()
                ressources.start()
                r = k6(taille, rep)
                ressources.fin.set()
                ressources.join(15)
                nom = f'taux{round(taux * 100):02d}-drones{taille:03d}-rep{rep:02d}.json'
                if 'erreur' in r:
                    (dossier / nom).write_text(json.dumps(r, ensure_ascii=False), encoding='utf-8')
                    sys.exit(f'k6 a échoué, voir {nom} :\n{r["erreur"]}')
                commande = lignes_sql('commande-db', 'commande',
                                      f"SELECT row_to_json(c) FROM commande c WHERE id = '{uuid.UUID(r['ordreId'])}'")
                services = lignes_sql('slice-db', 'slice', "SELECT row_to_json(s) FROM service s WHERE drone_id LIKE "
                                      f"'UC17-{taille}-{rep}-%'")
                mesures = analyser(r, services)
                (dossier / nom).write_text(json.dumps(
                    {'variante': args.variante, 'taux_echec': taux, 'concurrence': args.concurrence, 'graine': args.graine,
                     'mesures': mesures, 'k6': r, 'commande': commande, 'services': services, 'ressources': ressources.mesures},
                    ensure_ascii=False), encoding='utf-8')
                lignes.append({'variante': args.variante, 'taux_echec': taux, 'drones': taille, 'repetition': rep,
                               'concurrence': args.concurrence,
                               **{c: round(v, 3) if isinstance(v, float) else v for c, v in mesures.items()}})
                with open(dossier / 'resume.csv', 'w', newline='', encoding='utf-8') as f:
                    w = csv.DictWriter(f, fieldnames=list(lignes[0]))
                    w.writeheader()
                    w.writerows(lignes)
                m = lignes[-1]
                print(f"  rép. {rep} : HTTP {m['http_statut']} en {m['http_ms']:.0f} ms, "
                      f"{m['elements_configures']}/{2 * taille} configurés, fin {m['fin_terminale_depuis_envoi_s']} s, "
                      f"P95 drone {m['drone_p95_s']} s, > 5 s : {m['drones_au_dela_de_5s']}", flush=True)
    if not args.garder:
        effacer()
    print(f'\nRésultats : {dossier}')


if __name__ == '__main__':
    main()
