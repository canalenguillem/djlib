#!/bin/sh
# Vuelve a generar el icono de la app y de la web (ver iconos.py).
set -e
cd "$(dirname "$0")/.."
docker run --rm -u "$(id -u):$(id -g)" -v "$PWD":/proyecto -w /proyecto python:3.12-slim \
  sh -c 'pip install -q --target /tmp/p pillow >/dev/null 2>&1 && PYTHONPATH=/tmp/p python android/iconos.py android/app/src/main/res frontend/public'
