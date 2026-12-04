"""Exports SQL en lecture seule du run soutenu sur le banc local actif."""
import argparse
import csv
import io
import json
import subprocess
from pathlib import Path

ROOT=Path(__file__).resolve().parents[2]


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--variant',choices=('A','B'),required=True);p.add_argument('--run',required=True)
    a=p.parse_args()
    if len(a.run)!=5 or not a.run.isascii() or not a.run.isdigit():raise ValueError('RUN invalide')
    prefix='candronex-qualite-'+a.variant.lower()
    out=ROOT/'target'/'soutenu-local'/f'{a.run}-{a.variant}'
    if not out.is_dir():raise ValueError('Run absent')
    def sql(db,q):
        return subprocess.check_output(['docker','exec',prefix+'-'+db+'-db-1','psql','-X','-q','-v','ON_ERROR_STOP=1','-U',db,'-d',db,'-c',q],text=True)
    c=sql('commande',f"""COPY (SELECT c.id AS ordre_id,c.client_id,c.flotte_id,c.cle_idempotence,c.submitted_at,
       c.accepted_at,e.id AS element_id,e.drone_id,e.type_service FROM commande c
       JOIN element_commande e ON e.commande_id=c.id
       WHERE c.cle_idempotence LIKE '00000000-0000-4000-8000-{a.run}%' AND c.client_id='inspectra-demo'
       ORDER BY c.id,e.drone_id,e.type_service) TO STDOUT WITH CSV HEADER;""")
    rows=list(csv.DictReader(io.StringIO(c)))
    if not rows:raise RuntimeError('Pas de roster durable ; conserver les données HTTP')
    accepted_from=min(r['accepted_at'] for r in rows)
    accepted_to=max(r['accepted_at'] for r in rows)
    # PostgreSQL returns ISO timestamps from trusted DB; avoid embedding raw external data.
    from datetime import datetime,timezone
    lo=datetime.fromisoformat(accepted_from).astimezone(timezone.utc).isoformat()
    hi=datetime.fromisoformat(accepted_to).astimezone(timezone.utc).isoformat()
    s=sql('slice',f"""COPY (SELECT commande_id AS ordre_id,client_id,element_id,drone_id,type_service,
       etat,accepted_at,activated_at AS configured_at,completed_at FROM service
       WHERE client_id='inspectra-demo' AND accepted_at BETWEEN '{lo}'::timestamptz AND '{hi}'::timestamptz)
       TO STDOUT WITH CSV HEADER;""")
    (out/'commandes.csv').write_text(c,encoding='utf-8')
    (out/'slices.csv').write_text(s,encoding='utf-8')
    print(json.dumps({'roster':len(rows),'slice_rows':len(list(csv.DictReader(io.StringIO(s)))),
                    'observed_until':datetime.now(timezone.utc).isoformat()}))


if __name__=='__main__':main()
