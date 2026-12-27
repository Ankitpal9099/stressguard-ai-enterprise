#!/usr/bin/env bash
# A cheap safety net, not a full secret scanner: it looks in every file git tracks for the shapes of common secrets.
# It cannot find a secret that has no recognisable shape (for example a random password written as plain text).
# Exit code 0 = nothing found, 1 = something found (the file and line are printed, never the secret itself).
set -u

status=0

# 1. .env files must never be tracked (the example file is allowed)
tracked_env=$(git ls-files | grep -E '(^|/)\.env($|\.)' | grep -v -E '\.env\.example$' || true)
if [ -n "$tracked_env" ]; then
  echo "A .env file is tracked by git:"; echo "$tracked_env"; status=1
fi

# 2. shapes of well-known secrets. -P allows the look-ahead that skips documentation placeholders.
patterns=(
  '-----BEGIN ([A-Z]+ )?PRIVATE KEY-----'
  'ghp_[A-Za-z0-9]{36}'
  'github_pat_[A-Za-z0-9_]{50,}'
  'gho_[A-Za-z0-9]{36}'
  'AKIA[0-9A-Z]{16}'
  'xox[baprs]-[A-Za-z0-9-]{10,}'
  'sk-ant-[A-Za-z0-9_-]{20,}'
  'eyJ[A-Za-z0-9_-]{15,}\.eyJ[A-Za-z0-9_-]{15,}\.[A-Za-z0-9_-]{10,}'
  # a database address with a real-looking password (not "password", not a <placeholder>, not a ${variable})
  'postgres(ql)?://[^:/@[:space:]]+:(?!password@|<|\$|\{|%)[^@[:space:]]{6,}@[A-Za-z0-9.-]+'
)

for p in "${patterns[@]}"; do
  # this script itself holds the patterns, so it is skipped
  hits=$(git grep -nIP -e "$p" -- . ':!.github/scripts/scan-for-secrets.sh' | cut -d: -f1,2 || true)
  if [ -n "$hits" ]; then
    echo "Possible secret (pattern: ${p:0:30}...) at:"; echo "$hits"; status=1
  fi
done

if [ "$status" -eq 0 ]; then
  echo "No secret patterns found in tracked files."
fi
exit "$status"
