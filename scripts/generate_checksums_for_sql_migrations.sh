#!/usr/bin/env bash

# This script generates the go map for the checksum checks
echo 'var appliedChecksums = map[string]string{'
for f in ./api/internal/database/migrations/*.sql; do # Hardcoded path change if needed
  [ -e "$f" ] || continue
  name=$(basename "$f")
  hash=$(sha256sum "$f" | awk '{print $1}')
  printf '\t%-42s "%s",\n' "\"$name\":" "$hash"
done | sort
echo '}'
