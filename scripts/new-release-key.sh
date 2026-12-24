#!/usr/bin/env bash
# Makes Remosa's release key, and puts its public half where the program reads it.
#
#   scripts/new-release-key.sh                 the secret key goes to ~/.minisign/remosa-release.key
#   scripts/new-release-key.sh --key FILE      ... or to FILE
#
# The text of the secret key is what goes into the repository's secret REMOSA_RELEASE_KEY, with which the Release
# workflow signs. It has no password, since the workflow could not type one: keep the file (and a copy of it) to
# yourself and never commit it, since whoever has it can sign an update that every copy of Remosa installs. Run this
# once; commit the public half that it writes, and build the apps again. It will not overwrite a secret key that is
# already there.
#
# Needs: minisign.
set -euo pipefail

say() { printf '\033[36m==>\033[0m %s\n' "$*"; }
die() { printf '\033[31merror:\033[0m %s\n' "$*" >&2; exit 1; }

key="$HOME/.minisign/remosa-release.key"
while [ "$#" -gt 0 ]; do
  case "$1" in
    --key) [ "$#" -ge 2 ] || die "--key needs a file"; key="$2"; shift ;;
    -h|--help) sed -n '2,/^[^#]/p' "$0" | sed '$d' | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) die "unknown option $1 (see --help)" ;;
  esac
  shift
done

command -v minisign > /dev/null || die "minisign is needed (for example: sudo apt install minisign, or brew install minisign)"
cd "$(git rev-parse --show-toplevel)"
pub=crates/remosa-update/release-key.pub
[ ! -e "$key" ] || die "there is already a secret key at $key; this will not replace it. Move it away first if you really mean to start again (copies of Remosa that carry the old public key will not trust the new one)"
mkdir -p "$(dirname "$key")"

say "Making the key"
tmp="$(mktemp -d)"
trap 'rm -r -- "$tmp"' EXIT
# minisign 2 makes a post-quantum SLH-DSA key unless told to make an Ed25519 one, and the program checks
# Ed25519 only (earlier versions of minisign have no such option and make Ed25519 keys).
ed25519=()
help="$(minisign -h 2>&1 || true)"
case "$help" in *"use an Ed25519 key"*) ed25519=(-E) ;; esac
minisign -G -W ${ed25519[@]+"${ed25519[@]}"} -p "$tmp/release-key.pub" -s "$key"
cp "$tmp/release-key.pub" "$pub"
line="$(sed -n 2p "$pub")"
[ -n "$line" ] || die "minisign wrote no public key"
case "$line" in RW*) ;; *) die "that is not an Ed25519 key (the program checks only those); the secret key at $key must not be used" ;; esac

say "Done"
echo "    secret key:  $key   (its text is the secret REMOSA_RELEASE_KEY; keep a copy, never commit it)"
echo "    public key:  $pub"
echo "    $(sed -n 1p "$pub")"
echo
echo "Commit the public file, run: cargo test -p remosa-update, and release (Actions, Release, Run workflow)."
