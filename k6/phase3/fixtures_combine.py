"""Préparer les fixtures UC-17 de la charge combinée. Par défaut, plan local uniquement."""
import argparse
import json
import os
from pathlib import Path
from urllib.parse import urlencode, urlsplit
from urllib.request import Request, urlopen
from urllib.error import HTTPError


def plan(run):
    if not isinstance(run,str) or len(run)!=5 or not run.isascii() or not run.isdigit():
        raise ValueError('RUN : cinq chiffres réservés')
    fleets=[]
    # Cinq flottes mesurées et une flotte indépendante pour UC-19.
    for i in range(6):
        count=50 if i<5 else 10
        drones=[]
        for j in range(count):
            serial=f'{run}{i*50+j:05d}'
            drones.append({'droneId':f'COMB-{run}-{i}-{j}',
                           'imsi':'20893'+serial,'iccid':'89'+serial+'0000000','typeSim':'ESIM'})
        fleets.append({'name':f'COMB-{run}-{i}','reference':i==5,'drones':drones})
    return fleets


def plan_sustained(run,count):
    if not isinstance(run,str) or len(run)!=5 or not run.isascii() or not run.isdigit():
        raise ValueError('RUN : cinq chiffres réservés')
    if type(count) is not int or not 1<=count<=9999:
        raise ValueError('Nombre de flottes invalide')
    fleets=[]
    for i in range(count+1):
        drones=[]
        for j in range(10):
            serial=f'{run}{i*10+j:05d}'
            drones.append({'droneId':f'SPOOL-{run}-{i}-{j}',
                           'imsi':'20893'+serial,'iccid':'89'+serial+'0000000','typeSim':'ESIM'})
        fleets.append({'name':f'SPOOL-{run}-{i}','reference':i==count,'drones':drones})
    return fleets


def base_url(value):
    p=urlsplit(value or '')
    if p.scheme not in ('http','https') or not p.hostname or p.username or p.password or p.query or p.fragment or p.path not in ('','/'):
        raise ValueError('URL de base HTTP(S) explicite requise')
    return value.rstrip('/')


def execute(fleets, env):
    for name in ('TEST_ENV','RESET_VERIFIED','MOCK_RESTARTED','SUPERVISION_CONFIRMED'):
        if env.get(name)!='true':raise ValueError('Confirmation explicite requise : '+name)
    if env.get('CLIENT_ID')!='inspectra-demo' or not env.get('CLIENT_SECRET'):
        raise ValueError('Client de test Inspectra et secret requis')
    variant=env.get('VARIANTE')
    if variant not in ('A','B'):raise ValueError('VARIANTE A/B requise')
    gw,kc=base_url(env.get('BASE_URL')),base_url(env.get('KEYCLOAK_URL'))
    def token():
        form=urlencode({'grant_type':'client_credentials','client_id':'inspectra-demo','client_secret':env['CLIENT_SECRET']}).encode()
        with urlopen(Request(kc+'/realms/candronex/protocol/openid-connect/token',data=form),timeout=10) as r:
            return json.load(r)['access_token']
    t=token()
    def req(method,path,status,body=None,extra=None):
        nonlocal t
        headers={'Authorization':'Bearer '+t,'Content-Type':'application/json',**(extra or {})}
        data=None if body is None else json.dumps(body).encode()
        try:
            with urlopen(Request(gw+path,data=data,headers=headers,method=method),timeout=10) as r:
                if r.status!=status:raise RuntimeError(f'{method} {path}: statut {r.status}')
                return json.load(r) if r.status!=204 else None
        except HTTPError as e:
            # Aucun retry automatique d'une mutation. L'état partiel doit être inspecté.
            raise RuntimeError(f'{method} {path}: HTTP {e.code}; inspecter l’état avant toute reprise') from None
    fpath='/api/drone-service/v1/flotte'
    dpath='/api/drone-service/v1/drone'
    measured=[]
    for f in fleets:
        t=token()  # préparation hors mesure ; éviter expiration pendant le lot
        fid=req('POST',fpath,201,{'nom':f['name']})['id']
        ids=[]
        for drone in f['drones']:
            req('POST',dpath,201,drone);did=drone['droneId']
            req('PUT',fpath+'/'+fid+'/drones/'+did,204);ids.append(did)
        if set(req('GET',fpath+'/'+fid,200)['drones'])!=set(ids):
            raise RuntimeError('Composition réelle différente')
        if not f['reference']:
            measured.append({'id':fid,'drones':ids})
        else:
            order=req('POST','/api/commande-service/v1/commande/flotte',201 if variant=='A' else 202,
                {'flotteId':fid,'typesService':['C2','IMAGERIE']},{'Idempotency-Key':f['name']+'-reference'})
            reference={'type':'suivi','flotteId':fid,'id':order.get('commandeId') or order.get('ordreId')}
            if not reference['id']:raise RuntimeError('Identifiant de référence manquant')
    return {'flottes':measured,'consultations':[{'type':'drone','id':measured[0]['drones'][0]},reference]}


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--run',required=True);p.add_argument('--output',type=Path,required=True)
    p.add_argument('--sustained-fleets',type=int,help='Nombre de flottes de 10 approuvé, hors référence')
    p.add_argument('--execute',action='store_true')
    a=p.parse_args()
    if a.output.exists():raise FileExistsError('Sortie existante, aucun écrasement')
    f=plan(a.run) if a.sustained_fleets is None else plan_sustained(a.run,a.sustained_fleets)
    result=execute(f,os.environ) if a.execute else {'status':'planned','fleets':f}
    with a.output.open('x',encoding='utf-8') as out:json.dump(result,out,indent=2,ensure_ascii=False)
    print('Fixtures préparées' if a.execute else 'Plan local uniquement, aucun appel réseau')


if __name__=='__main__':main()
