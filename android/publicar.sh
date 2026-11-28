#!/bin/sh
# Compila la version firmada y la deja en la web, para descargarla desde
# Mi cuenta (https://djlib.enguillem.es/app/djlibrary.apk). Despues hay que
# reconstruir el frontend para que la sirva.
set -e
cd "$(dirname "$0")"
./compilar.sh assembleRelease
mkdir -p ../frontend/public/app
cp app/build/outputs/apk/release/app-release.apk ../frontend/public/app/djlibrary.apk
echo "Publicada en frontend/public/app/djlibrary.apk"
