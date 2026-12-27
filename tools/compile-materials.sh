#!/usr/bin/env bash
# Recompiles app/src/main/materials/*.mat into app/src/main/assets/materials/*.filamat.
#
# The compiled files are committed, so a normal build never needs this. Run it after editing a .mat
# file or after changing the Filament version in gradle/libs.versions.toml.
#
#   tools/compile-materials.sh              downloads the matching matc (Linux and macOS)
#   MATC=/path/to/matc tools/compile-materials.sh
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
version="$(sed -n 's/^filament *= *"\(.*\)"/\1/p' "$root/gradle/libs.versions.toml")"
cache="$root/tools/.cache/filament-$version"

if [[ -z "${MATC:-}" ]]; then
  case "$(uname -s)" in
    Linux) platform=linux ;;
    Darwin) platform=mac ;;
    *) echo "Unsupported OS. Set MATC to a matc binary from Filament $version." >&2; exit 1 ;;
  esac
  MATC="$(find "$cache" -type f -name matc 2>/dev/null | head -n 1 || true)"
  if [[ -z "$MATC" ]]; then
    echo "Downloading matc from Filament $version ($platform)"
    mkdir -p "$cache"
    curl -fsSL "https://github.com/google/filament/releases/download/v$version/filament-v$version-$platform.tgz" \
      | tar -xz -C "$cache"
    MATC="$(find "$cache" -type f -name matc | head -n 1)"
  fi
fi

out="$root/app/src/main/assets/materials"
mkdir -p "$out"
for source in "$root"/app/src/main/materials/*.mat; do
  name="$(basename "$source" .mat)"
  "$MATC" --platform mobile --api opengl --optimize-size --output "$out/$name.filamat" "$source"
  echo "compiled $name.filamat"
done
