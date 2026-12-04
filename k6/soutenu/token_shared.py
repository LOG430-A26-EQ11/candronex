"""Relais OAuth local au générateur de charge; aucun déploiement CanDroneX."""
import argparse
import json
import os
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlencode, urlsplit
from urllib.request import Request, urlopen
from hmac import compare_digest


class TokenCache:
    def __init__(self, fetch, clock=time.time, margin_s=30):
        self.fetch, self.clock, self.margin_s = fetch, clock, margin_s
        self.lock = threading.Lock()
        self.current = None
        self.requests = 0

    def get(self):
        with self.lock:
            if self.current is None or self.clock()*1000 >= self.current['refresh_at']:
                start = self.clock()
                self.requests += 1
                token = self.fetch()
                ttl = token.get('expires_in')
                if not isinstance(ttl, (int, float)) or ttl <= self.margin_s or not token.get('access_token'):
                    raise ValueError('Jeton invalide ou durée insuffisante')
                if self.clock() >= start + ttl - self.margin_s:
                    raise ValueError('Jeton reçu trop tard')
                self.current = {'access_token': token['access_token'],
                                'refresh_at': int((start + ttl - self.margin_s)*1000)}
                # Aucune donnée sensible dans le journal.
                print(f'OAuth Keycloak: émission partagée n°{self.requests}', file=sys.stderr, flush=True)
            return dict(self.current)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--port', type=int, required=True)
    args = p.parse_args()
    keycloak = os.environ['KEYCLOAK_URL'].rstrip('/')
    u = urlsplit(keycloak)
    if u.scheme not in ('http', 'https') or not u.hostname or u.username or u.password or u.query or u.fragment:
        raise ValueError('KEYCLOAK_URL invalide')
    secret = os.environ['CLIENT_SECRET']
    nonce = os.environ['TOKEN_RELAY_KEY']
    if len(nonce) < 32 or not secret:
        raise ValueError('Secret client et clé locale aléatoire ≥ 32 caractères requis')

    def fetch():
        data = urlencode({'grant_type':'client_credentials', 'client_id':'inspectra-demo',
                          'client_secret':secret}).encode()
        with urlopen(Request(keycloak+'/realms/candronex/protocol/openid-connect/token', data=data), timeout=10) as r:
            return json.load(r)

    cache = TokenCache(fetch)

    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def do_GET(self):
            if self.path != '/token' or not compare_digest(self.headers.get('X-Relay-Key',''), nonce):
                self.send_error(403)
                return
            try:
                body = json.dumps(cache.get()).encode()
            except Exception:
                print('OAuth Keycloak: échec du relais', file=sys.stderr, flush=True)
                self.send_error(502)
                return
            self.send_response(200)
            self.send_header('Content-Type','application/json')
            self.send_header('Cache-Control','no-store')
            self.send_header('Content-Length',str(len(body)))
            self.end_headers()
            self.wfile.write(body)

    with ThreadingHTTPServer(('127.0.0.1', args.port), Handler) as server:
        print('Relais OAuth local prêt', flush=True)
        server.serve_forever()


if __name__ == '__main__':
    main()
