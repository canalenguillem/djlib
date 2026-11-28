#!/bin/sh
# Compila la app con el SDK de Android dentro de Docker, sin instalar nada en
# el ordenador. Deja el apk en app/build/outputs/apk/.
#   ./compilar.sh              -> version de depuracion
#   ./compilar.sh assembleRelease
set -e
cd "$(dirname "$0")"
docker volume create djwill-gradle >/dev/null
docker run --rm -u "$(id -u):$(id -g)" \
  -e HOME=/gradle/home -e GRADLE_USER_HOME=/gradle \
  -v djwill-gradle:/gradle -v "$PWD":/proyecto -w /proyecto \
  ghcr.io/cirruslabs/android-sdk:35 \
  sh -c "mkdir -p /gradle/home && ./gradlew --no-daemon -q ${1:-assembleDebug}"
