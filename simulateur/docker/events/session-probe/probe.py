"""Sonde de sessions CanDroneX.

Lit le journal du SMF d'Open5GS et publie un événement à chaque session PDU ouverte ou fermée.
C'est le réseau qui constate l'activation : la sonde ne dépend ni du simulateur ni du serveur MCP.

Événements (noms inspirés de Nsmf_EventExposure, 3GPP TS 29.508) :
  PDU_SES_EST        une session PDU est établie (le SMF a attribué l'adresse du drone)
  PDU_SES_REL        une session PDU est fermée
  DRONE_ACTIVATED    première session ouverte pour ce drone
  DRONE_DEACTIVATED  dernière session fermée pour ce drone

Sorties : GET /events pour les consulter (toujours), Kafka s'il tourne (clé = SUPI, donc les
événements d'un même drone restent ordonnés) et un webhook HTTP optionnel.
"""

import json
import logging
import os
import re
import socket
import threading
import time
import urllib.request
import uuid
from collections import deque
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

import yaml

log = logging.getLogger("session-probe")

# Lignes écrites par Open5GS v2.7.x (src/smf/npcf-handler.c et src/smf/context.c)
ESTABLISHED = re.compile(
    r"UE SUPI\[(?P<supi>[^\]]+)\] DNN\[(?P<dnn>[^\]]*)\] IPv4\[(?P<ipv4>[^\]]*)\] IPv6\[(?P<ipv6>[^\]]*)\]")
RELEASED = re.compile(
    r"Removed Session: UE IMSI:\[(?P<supi>[^\]]+)\] DNN:\[(?P<dnn>[^\]:]*):(?P<psi>\d+)\] "
    r"IPv4:\[(?P<ipv4>[^\]]*)\] IPv6:\[(?P<ipv6>[^\]]*)\]")
ANSI = re.compile(r"\x1b\[[0-9;]*m")


def load_slices(path):
    """DNN -> S-NSSAI, lu dans la configuration du SMF (section smf.info)."""
    try:
        with open(path, encoding="utf-8") as f:
            config = yaml.safe_load(f) or {}
    except OSError as e:
        log.warning("Configuration SMF illisible (%s) : les événements n'auront pas de S-NSSAI", e)
        return {}
    slices = {}
    for info in (config.get("smf") or {}).get("info") or []:
        for snssai in info.get("s_nssai") or []:
            for dnn in snssai.get("dnn") or []:
                slices[dnn] = {"sst": snssai.get("sst"), "sd": str(snssai.get("sd")) if snssai.get("sd") else None}
    return slices


class SessionTracker:
    """Transforme les lignes du SMF en événements. Ignore les doublons (même session, même adresse)."""

    def __init__(self, slices, source="ogs-smf"):
        self.slices = slices
        self.source = source
        self.sessions = {}  # supi -> {dnn: ipv4}
        self.identities = {}  # (SUPI, DNN) -> confirmation de session
        self.lock = threading.Lock()

    def on_line(self, line):
        line = ANSI.sub("", line)
        match = ESTABLISHED.search(line)
        if match:
            return self._established(match)
        match = RELEASED.search(line)
        if match:
            return self._released(match)
        return []

    def _established(self, m):
        supi, dnn, ipv4 = m["supi"], m["dnn"], m["ipv4"]
        with self.lock:
            drone = self.sessions.setdefault(supi, {})
            if drone.get(dnn) == ipv4:
                return []  # même session rapportée deux fois (ex. restauration PFCP)
            first = not drone
            drone[dnn] = ipv4
            active = sorted(drone)
            session = {"sessionId": str(uuid.uuid4()), "sessionStartedAt":
                       datetime.now(timezone.utc).isoformat(timespec="microseconds")}
            self.identities[supi, dnn] = session
        events = [self._event("PDU_SES_EST", supi, dnn=dnn, ueIpv4Addr=ipv4 or None, **session)]
        if first:
            events.append(self._event("DRONE_ACTIVATED", supi, activeDnns=active))
        return events

    def _released(self, m):
        supi, dnn = m["supi"], m["dnn"]
        with self.lock:
            drone = self.sessions.get(supi, {})
            known = dnn in drone and drone[dnn] == m["ipv4"]
            session = self.identities.pop((supi, dnn), {}) if known else {}
            if known:
                drone.pop(dnn)
            last = known and not drone
            if not drone:
                self.sessions.pop(supi, None)
        events = [self._event("PDU_SES_REL", supi, dnn=dnn, ueIpv4Addr=m["ipv4"] or None,
                              pduSessionId=int(m["psi"]), **session)]
        if last:
            events.append(self._event("DRONE_DEACTIVATED", supi, activeDnns=[]))
        return events

    def snapshot(self):
        with self.lock:
            return {supi: dict(dnns) for supi, dnns in self.sessions.items()}

    def _event(self, name, supi, dnn=None, **fields):
        event = {
            "eventId": str(uuid.uuid4()),
            "event": name,
            "timeStamp": datetime.now(timezone.utc).isoformat(timespec="microseconds").replace("+00:00", "Z"),
            "supi": supi,
            "source": self.source,
        }
        if dnn is not None:
            event["dnn"] = dnn
            event["snssai"] = self.slices.get(dnn)
        event.update({k: v for k, v in fields.items() if v is not None})
        return event


class Publisher:
    """Envoie chaque événement à Kafka et au webhook, et garde les derniers en mémoire."""

    KAFKA_RETRY_SECONDS = 30

    def __init__(self, bootstrap, topic, webhook, keep=1000, resolve=None):
        self.bootstrap = bootstrap
        self.topic = topic
        self.webhook = webhook
        self.recent = deque(maxlen=keep)
        self.lock = threading.Lock()
        self.producer = None
        self.resolve = resolve or Publisher._resolvable
        self.next_kafka_try = 0.0
        self.kafka_absent_logged = False
        self._connect_kafka()

    def _connect_kafka(self):
        """Branche Kafka s'il est configuré et joignable. Kafka est optionnel (profil events) :
        tant qu'il est absent, les événements restent disponibles sur /events. Nouvel essai toutes les 30 s."""
        if not self.bootstrap or self.producer is not None or time.monotonic() < self.next_kafka_try:
            return
        if not all(self.resolve(server) for server in self.bootstrap.split(",")):
            self.next_kafka_try = time.monotonic() + self.KAFKA_RETRY_SECONDS
            if not self.kafka_absent_logged:
                log.info("Kafka %s absent : événements sur /events seulement (profil events pour Kafka)", self.bootstrap)
                self.kafka_absent_logged = True
            return
        from confluent_kafka import Producer  # importé seulement si Kafka est utilisé
        self.producer = Producer({"bootstrap.servers": self.bootstrap, "client.id": "candronex-session-probe"})
        log.info("Kafka : %s, topic %s", self.bootstrap, self.topic)

    @staticmethod
    def _resolvable(server):
        """Vrai si le nom du broker existe sur le réseau : sur Docker, seulement si son conteneur existe."""
        host = server.strip().rsplit(":", 1)[0]
        try:
            socket.getaddrinfo(host, None)
            return True
        except OSError:
            return False

    def publish(self, event):
        with self.lock:
            self.recent.append(event)
        log.info("%s %s %s %s", event["event"], event["supi"], event.get("dnn", ""), event.get("ueIpv4Addr", ""))
        payload = json.dumps(event).encode("utf-8")
        self._connect_kafka()
        if self.producer is not None:
            self.producer.produce(self.topic, key=event["supi"], value=payload, on_delivery=self._delivered)
            self.producer.poll(0)
        if self.webhook:
            self._post(payload)

    def latest(self, supi=None, limit=20):
        with self.lock:
            events = [e for e in reversed(self.recent) if supi is None or e["supi"] == supi]
        return events[:limit]

    def _post(self, payload):
        request = urllib.request.Request(self.webhook, data=payload, method="POST",
                                         headers={"Content-Type": "application/json"})
        try:
            urllib.request.urlopen(request, timeout=3).close()
        except OSError as e:
            log.warning("Webhook %s en échec : %s", self.webhook, e)

    @staticmethod
    def _delivered(error, message):
        if error is not None:
            log.warning("Kafka : événement non livré (%s)", error)


def follow_smf(container_name, tracker, publisher, since):
    """Suit le journal du conteneur SMF ; se reconnecte s'il redémarre."""
    import docker  # SDK Docker, via /var/run/docker.sock

    client = docker.from_env()
    while True:
        try:
            container = client.containers.get(container_name)
            log.info("Lecture du journal de %s", container_name)
            buffer = ""
            for chunk in container.logs(stream=True, follow=True, since=since, stdout=True, stderr=True):
                since = int(time.time())
                buffer += chunk.decode("utf-8", errors="replace")
                *lines, buffer = buffer.split("\n")
                for line in lines:
                    for event in tracker.on_line(line):
                        publisher.publish(event)
            log.info("Fin du journal de %s (redémarrage ?)", container_name)
        except docker.errors.NotFound:
            log.warning("Conteneur %s introuvable : Open5GS est-il démarré ?", container_name)
        except Exception as e:  # le démon Docker peut couper le flux : on se reconnecte
            log.warning("Lecture du journal interrompue : %s", e)
        time.sleep(2)


def serve(port, tracker, publisher):
    class Handler(BaseHTTPRequestHandler):
        def do_GET(self):
            url = urlparse(self.path)
            query = parse_qs(url.query)
            if url.path == "/events":
                try:
                    limit = max(1, min(200, int(query.get("limit", ["20"])[0])))
                except ValueError:
                    return self._send(400, {"error": "limit doit être un entier"})
                supi = query.get("supi", [None])[0]
                return self._send(200, publisher.latest(supi, limit))
            if url.path == "/sessions":
                return self._send(200, tracker.snapshot())
            if url.path == "/health":
                return self._send(200, {"status": "up"})
            return self._send(404, {"error": "GET /events, /sessions ou /health"})

        def _send(self, status, body):
            data = json.dumps(body).encode("utf-8")
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def log_message(self, *args):
            pass

    server = ThreadingHTTPServer(("0.0.0.0", port), Handler)
    log.info("Événements sur http://0.0.0.0:%d/events", port)
    server.serve_forever()


def main():
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
    tracker = SessionTracker(load_slices(os.environ.get("SMF_CONFIG", "/config/smf.yaml")),
                             source=os.environ.get("SMF_CONTAINER", "ogs-smf"))
    publisher = Publisher(os.environ.get("KAFKA_BOOTSTRAP", ""),
                          os.environ.get("KAFKA_TOPIC", "pdu-session-events"),
                          os.environ.get("WEBHOOK_URL", ""))
    # Par défaut, seules les nouvelles lignes comptent : un redémarrage de la sonde ne rejoue pas l'historique.
    since = int(time.time()) - int(os.environ.get("REPLAY_SECONDS", "0"))
    threading.Thread(target=serve, args=(int(os.environ.get("HTTP_PORT", "8095")), tracker, publisher),
                     daemon=True).start()
    follow_smf(os.environ.get("SMF_CONTAINER", "ogs-smf"), tracker, publisher, since)


if __name__ == "__main__":
    main()
