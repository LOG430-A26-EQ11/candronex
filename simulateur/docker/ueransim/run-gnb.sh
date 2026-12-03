#!/bin/bash
# gNB partagé de CanDroneX (service gnb du docker-compose.yaml racine).
# Relance nr-gnb tant que le NG Setup avec l'AMF n'a pas réussi : au démarrage, l'AMF peut ne pas
# être prête. Le journal est écrit dans /tmp/candronex-gnb.log, que le serveur et le healthcheck lisent.
CONFIG=/opt/UERANSIM/config/candronex-gnb.yaml
LOG=/tmp/candronex-gnb.log
READY="NG Setup procedure is successful"

while true; do
  /opt/UERANSIM/build/nr-gnb -c "$CONFIG" > "$LOG" 2>&1 &
  gnb=$!
  for _ in $(seq 1 60); do
    grep -q "$READY" "$LOG" && break
    kill -0 "$gnb" 2>/dev/null || break
    sleep 1
  done
  if grep -q "$READY" "$LOG"; then
    tail -n +1 -f "$LOG" &
    tail_pid=$!
    wait "$gnb"
    kill "$tail_pid" 2>/dev/null
    echo "nr-gnb s'est arrêté"
  else
    cat "$LOG"
    kill "$gnb" 2>/dev/null
    echo "Pas de NG Setup avec l'AMF après 60 s"
  fi
  echo "Nouvel essai dans 5 s"
  sleep 5
done
