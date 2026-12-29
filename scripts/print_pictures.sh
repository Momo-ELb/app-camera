#!/usr/bin/env bash
# Met les captures d'écran dans le log de la CI, réduites et encodées : on peut les relire sans télécharger les rapports.
# Usage : scripts/print_pictures.sh image… (SIZE=1600x1600 pour en changer la taille)
set -u
command -v convert > /dev/null || { sudo apt-get update -qq && sudo apt-get install -y -qq imagemagick; } > /dev/null 2>&1
for picture in "$@"; do
  [ -f "$picture" ] || continue
  echo "::group::Image $(basename "$picture")"
  convert "$picture" -auto-orient -resize "${SIZE:-720x720}>" -quality 72 jpg:- | base64 -w 0
  echo
  echo "::endgroup::"
done
