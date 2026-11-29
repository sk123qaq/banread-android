#!/usr/bin/env bash
# Run TLC on the reader session model.
#
#   ./run-tlc.sh                       # all invariants, two books, two openers
#   ./run-tlc.sh ReaderSessionCore.cfg # single-book, single-opener core check
#   ./run-tlc.sh ReaderSession.cfg -continue   # report every violation, not just the first
#   ./run-tlc.sh ReaderSession.cfg -inv TypeOK  # add one invariant expression
#
# Extra arguments are passed to TLC before the module path.
# `-invariant` is not a TLC option; use `-inv` or `-continue`.
#
# The jar in ~/.local/share/tlaplus/ is preferred when TLA2TOOLS_JAR is unset;
# the downloaded fallback is v1.8.0, so pin TLA2TOOLS_JAR when comparing
# state counts across machines.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TLA_VERSION="v1.8.0"
CFG_NAME="${1:-ReaderSession.cfg}"
shift || true

if [[ -n "${TLA2TOOLS_JAR:-}" ]]; then
  TLA_JAR="${TLA2TOOLS_JAR}"
elif [[ -f "${HOME}/.local/share/tlaplus/tla2tools.jar" ]]; then
  TLA_JAR="${HOME}/.local/share/tlaplus/tla2tools.jar"
else
  TLA_JAR="${SCRIPT_DIR}/.cache/tla2tools-${TLA_VERSION}.jar"
fi

if [[ ! -f "${TLA_JAR}" ]]; then
  mkdir -p "$(dirname "${TLA_JAR}")"
  echo "Downloading tla2tools.jar (${TLA_VERSION}) to ${TLA_JAR}..."
  curl -fsSL -o "${TLA_JAR}" \
    "https://github.com/tlaplus/tlaplus/releases/download/${TLA_VERSION}/tla2tools.jar"
fi

JAVA_BIN="${JAVA:-java}"

echo "Running TLC: ${SCRIPT_DIR}/ReaderSession.tla with ${CFG_NAME}"
exec "${JAVA_BIN}" -XX:+UseParallelGC -cp "${TLA_JAR}" tlc2.TLC \
  -workers auto \
  -cleanup \
  "$@" \
  -config "${SCRIPT_DIR}/${CFG_NAME}" \
  "${SCRIPT_DIR}/ReaderSession.tla"
