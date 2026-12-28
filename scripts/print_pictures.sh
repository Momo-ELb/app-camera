#!/usr/bin/env bash
# Met les captures d'écran dans le log de la CI, réduites et encodées : on peut les relire sans télécharger les rapports.
# Usage : scripts/print_pictures.sh image…
set -u
for picture in "$@"; do
  [ -f "$picture" ] || continue
  echo "::group::Image $(basename "$picture")"
  convert "$picture" -auto-orient -resize '720x720>' -quality 72 jpg:- | base64 -w 0
  echo
  echo "::endgroup::"
done
