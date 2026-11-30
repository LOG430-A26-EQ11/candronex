#!/bin/sh
# Serveur MCP Streamable HTTP sur http://127.0.0.1:8090/mcp
set -eu
root=$(CDPATH= cd -- "$(dirname "$0")/.." && pwd)
jar=$root/target/candronex-open5gs-slices-0.1.0.jar
if [ ! -f "$jar" ]; then
  echo "Jar absent. Depuis la racine du projet : mvn -DskipTests package" >&2
  exit 1
fi
cd "$root"
# Réseau Docker du compose Open5GS, nécessaire pour activer les drones
export UERANSIM_NETWORK=${UERANSIM_NETWORK:-open5gs}
exec java -Dspring.profiles.active=mcp -Dspring.main.web-application-type=servlet -jar "$jar"
