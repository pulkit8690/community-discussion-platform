#!/usr/bin/env bash
# Fails if a Groq-style API key (gsk_ followed by 20+ key characters) appears in the working tree or anywhere in git history.
# Usage: scripts/check-no-secrets.sh        (run from anywhere inside the repo)
set -u
cd "$(git rev-parse --show-toplevel)"
PATTERN='gsk_[A-Za-z0-9]{20,}'
status=0

echo "1/2 working tree (tracked and untracked, .env excluded because it is gitignored and local):"
if git grep -nIE "$PATTERN" -- . ':!.env' >/dev/null 2>&1 || grep -rIlE "$PATTERN" . --exclude-dir=.git --exclude-dir=node_modules --exclude-dir=target --exclude=.env >/dev/null 2>&1; then
  echo "   FOUND a key-shaped string in the working tree:"
  grep -rIlE "$PATTERN" . --exclude-dir=.git --exclude-dir=node_modules --exclude-dir=target --exclude=.env
  status=1
else
  echo "   none"
fi

echo "2/2 git history (all branches):"
if [ -n "$(git log --all -G"$PATTERN" --oneline)" ]; then
  echo "   FOUND a key-shaped string in history:"
  git log --all -G"$PATTERN" --oneline
  status=1
else
  echo "   none"
fi

if git ls-files --error-unmatch .env >/dev/null 2>&1; then
  echo ".env is TRACKED by git: remove it from the index"
  status=1
else
  echo ".env is not tracked"
fi
[ "$status" -eq 0 ] && echo "OK: no key in the repo or its history" || echo "FAILED"
exit "$status"
