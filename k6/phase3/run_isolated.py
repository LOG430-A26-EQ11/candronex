"""Lance la même sonde k6 sur A ou B déjà déployée; aucune action Docker/Git."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
from urllib.parse import urlsplit

HERE=Path(__file__).resolve().parent


def validate(config):
    if config.get('variant') not in ('A','B') or config.get('fleet_size') not in (10,50,100):
        raise ValueError('Variante ou taille invalide')
    if config.get('client_id') != 'inspectra-demo':
        raise ValueError('Campagne validée : client inspectra-demo uniquement')
    if not re.fullmatch(r'[0-9]{6}',str(config.get('run_id',''))):
        raise ValueError('RUN_ID six chiffres requis')
    if not re.fullmatch(r'[0-9a-f]{40}',str(config.get('commit',''))):
        raise ValueError('Commit exact de la variante requis')
    for key in ('test_environment_confirmed','reset_verified','mock_restarted'):
        if config.get(key) is not True:
            raise ValueError(f'{key} doit être confirmé explicitement')
    for key in ('base_url','keycloak_url'):
        u=urlsplit(config.get(key) or '')
        if u.scheme not in ('http','https') or not u.hostname or u.username or u.password or u.query or u.fragment or u.path not in ('','/'):
            raise ValueError(f'{key}: URL HTTP(S) de base sans secret ni chemin requise')
    for key in ('poll_timeout_s','poll_interval_s'):
        v=config.get(key)
        if type(v) not in (int,float) or not 0<v<=180:
            raise ValueError(f'{key}: valeur explicite positive <=180 requise')
    if config['poll_interval_s']>config['poll_timeout_s']:
        raise ValueError('Intervalle supérieur au timeout')


def environment(config, parent):
    validate(config)
    client=config.get('client_id')
    if not client or not parent.get('CLIENT_SECRET'):
        raise ValueError('client_id et variable CLIENT_SECRET requis')
    return {**parent, 'TEST_ENV':'true','VARIANT':config['variant'], 'RUN_ID':config['run_id'],
            'FLEET_SIZE':str(config['fleet_size']), 'BASE_URL':config['base_url'].rstrip('/'),
            'KEYCLOAK_URL':config['keycloak_url'].rstrip('/'), 'CLIENT_ID':client,
            'POLL_TIMEOUT_S':str(config['poll_timeout_s']), 'POLL_INTERVAL_S':str(config['poll_interval_s'])}


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--config',type=Path,required=True);p.add_argument('--output',type=Path,required=True)
    p.add_argument('--execute',action='store_true',help='Sans ce flag, validation uniquement')
    a=p.parse_args(); c=json.loads(a.config.read_text(encoding='utf-8'));validate(c)
    if not a.execute:
        print('Configuration déclarée valide. Aucun appel réseau.');return 0
    env=environment(c,dict(os.environ))
    a.output.mkdir(parents=True,exist_ok=False)
    # Ne conserve que les champs nécessaires; aucun secret ni environnement complet.
    fields=('variant','run_id','fleet_size','commit','base_url','keycloak_url','client_id','poll_timeout_s','poll_interval_s','test_environment_confirmed','reset_verified','mock_restarted')
    (a.output/'execution.json').write_text(json.dumps({k:c.get(k) for k in fields},indent=2)+'\n',encoding='utf-8')
    cmd=['k6','run','--summary-export',str((a.output/'summary.json').resolve()),str(HERE/'fleet-smoke.js')]
    try:
        with (a.output/'sonde.log').open('x',encoding='utf-8') as f:
            result=subprocess.run(cmd,env=env,stdout=f,stderr=subprocess.STDOUT,check=False)
        code=result.returncode
    except FileNotFoundError:
        code=127
        (a.output/'launcher-error.txt').write_text('k6 absent du PATH\n')
    (a.output/'exit-code.txt').write_text(str(code)+'\n')
    print(f'Sonde {c["variant"]} terminée: code {code}. Ne constitue pas une validation des performances.')
    return code

if __name__=='__main__':
    raise SystemExit(main())
