#!/usr/bin/env bash
# Checks the dependencies of the desktop programs for known vulnerabilities (RustSec), licenses the project cannot
# ship, and unexpected sources, for Windows, the platform they are built for (see deny.toml).
#
#   scripts/check-dependencies.sh
#
# Needs cargo-deny (https://github.com/EmbarkStudios/cargo-deny): `cargo install --locked cargo-deny`, or a
# prebuilt binary from its releases page.
set -euo pipefail

cd "$(git rev-parse --show-toplevel)"
if ! command -v cargo-deny > /dev/null 2>&1; then
  echo "check-dependencies.sh: cargo-deny is not installed (cargo install --locked cargo-deny)" >&2
  exit 1
fi

cargo deny --target x86_64-pc-windows-msvc check --hide-inclusion-graph
