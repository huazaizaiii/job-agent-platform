#!/usr/bin/env bash
set -euo pipefail
project_dir="$(cd "$(dirname "$0")/.." && pwd)"
if command -v mvn >/dev/null 2>&1; then
  exec mvn "$@"
fi
maven_dir="$project_dir/.local/apache-maven-3.9.9"
if [ ! -x "$maven_dir/bin/mvn" ]; then
  mkdir -p "$project_dir/.local"
  maven_archive="$project_dir/.local/apache-maven-3.9.9-bin.tar.gz"
  maven_url="https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.9.9/apache-maven-3.9.9-bin.tar.gz"
  curl --fail --location "$maven_url" --output "$maven_archive"
  maven_expected="$(curl --fail --silent --show-error "$maven_url.sha512")"
  maven_actual="$(shasum -a 512 "$maven_archive" | cut -d ' ' -f 1)"
  if [ "$maven_expected" != "$maven_actual" ]; then
    echo "Maven archive checksum mismatch" >&2
    exit 1
  fi
  tar -xzf "$maven_archive" -C "$project_dir/.local"
fi
exec "$maven_dir/bin/mvn" "$@"
