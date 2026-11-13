#!/usr/bin/env bash
# Validates a release tag/version and prints "version=..." and "prerelease=true|false" (the workflow appends them to $GITHUB_OUTPUT).
# Usage: release-tag.sh v1.2.0 | v1.2.0-beta.3 | 1.2.0-rc.1
# Accepted: vX.Y.Z and vX.Y.Z-(alpha|beta|rc).N (N >= 1). The limits mirror buildSrc AppVersioning (which stays the authority and
# computes the versionCode): major <= 999, minor <= 99, patch <= 99, alpha/beta N <= 29, rc N <= 28.
set -euo pipefail
raw="${1:-}"
version="${raw#v}"
fail() { printf '::error::%s\n' "$1" >&2; exit 1; }
# Whole-string match in bash: a multi-line value never matches (unlike line-based grep).
re='^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)(-(alpha|beta|rc)\.([1-9][0-9]*))?$'
if [[ ! "$version" =~ $re ]]; then
  fail "'${raw//$'\n'/ }' is not a valid version: expected vX.Y.Z or vX.Y.Z-alpha.N / -beta.N / -rc.N (for example v1.0.0 or v1.1.0-beta.1)."
fi
major="${BASH_REMATCH[1]}"; minor="${BASH_REMATCH[2]}"; patch="${BASH_REMATCH[3]}"; stage="${BASH_REMATCH[5]}"; n="${BASH_REMATCH[6]}"
# Compare as strings of at most 6 digits first so that huge numbers cannot overflow the arithmetic.
for part in "$major" "$minor" "$patch" "$n"; do
  [ "${#part}" -le 6 ] || fail "'$raw': a number is too large."
done
[ "$major" -le 999 ] || fail "'$raw': major must be at most 999."
[ "$minor" -le 99 ] || fail "'$raw': minor must be at most 99."
[ "$patch" -le 99 ] || fail "'$raw': patch must be at most 99."
case "$stage" in
  alpha|beta) [ "$n" -le 29 ] || fail "'$raw': the number after '$stage.' must be at most 29." ;;
  rc) [ "$n" -le 28 ] || fail "'$raw': the number after 'rc.' must be at most 28." ;;
esac
if [ -n "$stage" ]; then pre=true; else pre=false; fi
echo "version=$version"
echo "prerelease=$pre"
