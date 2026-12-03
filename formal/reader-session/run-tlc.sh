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
# the downloaded fallback is pinned to v1.8.0 and verified against its SHA-256,
# so pin TLA2TOOLS_JAR when comparing state counts across machines.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TLA_VERSION="v1.8.0"
TLA_SHA256="71c10e61d3ffe3b55549a9915142f5e2da106449d83119ee5418524ac719aae7"
CFG_NAME="${1:-ReaderSession.cfg}"
shift || true

# Print a clear error and fail closed when no SHA-256 tool is available. A
# downloaded jar that cannot be verified must never be executed.
verify_sha256() {
  local file="$1"
  local expected="$2"
  local actual
  if command -v sha256sum >/dev/null 2>&1; then
    actual="$(sha256sum "$file" | awk '{print $1}')"
  elif command -v shasum >/dev/null 2>&1; then
    actual="$(shasum -a 256 "$file" | awk '{print $1}')"
  else
    echo "ERROR: neither sha256sum nor shasum is available; refusing to run an unverified ${file}" >&2
    exit 1
  fi
  if [[ "${actual}" != "${expected}" ]]; then
    echo "ERROR: SHA-256 mismatch for ${file}" >&2
    echo "  expected: ${expected}" >&2
    echo "  actual:   ${actual}" >&2
    return 1
  fi
  return 0
}

use_local_jar=0
if [[ -n "${TLA2TOOLS_JAR:-}" && -f "${TLA2TOOLS_JAR}" ]]; then
  TLA_JAR="${TLA2TOOLS_JAR}"
  use_local_jar=1
elif [[ -f "${HOME}/.local/share/tlaplus/tla2tools.jar" ]]; then
  TLA_JAR="${HOME}/.local/share/tlaplus/tla2tools.jar"
  use_local_jar=1
else
  TLA_JAR="${SCRIPT_DIR}/.cache/tla2tools-${TLA_VERSION}.jar"
  if [[ -n "${TLA2TOOLS_JAR:-}" ]]; then
    echo "WARNING: TLA2TOOLS_JAR=${TLA2TOOLS_JAR} does not exist; using the verified v1.8.0 download" >&2
  fi
fi

if [[ "${use_local_jar}" -eq 0 ]]; then
  if [[ -f "${TLA_JAR}" ]]; then
    # A cached jar can be truncated or tampered with; verify before every run.
    echo "Verifying cached tla2tools.jar (${TLA_VERSION}) at ${TLA_JAR}..."
    if ! verify_sha256 "${TLA_JAR}" "${TLA_SHA256}"; then
      echo "ERROR: refusing to run the cached jar at ${TLA_JAR}; delete it to re-download" >&2
      exit 1
    fi
  else
    mkdir -p "$(dirname "${TLA_JAR}")"
    tmp_jar="${TLA_JAR}.tmp.$$"
    trap 'rm -f "${tmp_jar}"' EXIT
    echo "Downloading tla2tools.jar (${TLA_VERSION}) to ${tmp_jar}..."
    if ! curl -fsSL -o "${tmp_jar}" \
      "https://github.com/tlaplus/tlaplus/releases/download/${TLA_VERSION}/tla2tools.jar"; then
      echo "ERROR: failed to download tla2tools.jar (${TLA_VERSION})" >&2
      exit 1
    fi
    if ! verify_sha256 "${tmp_jar}" "${TLA_SHA256}"; then
      rm -f "${tmp_jar}"
      echo "ERROR: downloaded tla2tools.jar failed SHA-256 verification; refusing to use it" >&2
      exit 1
    fi
    mv -f "${tmp_jar}" "${TLA_JAR}"
    trap - EXIT
    echo "Verified tla2tools.jar (${TLA_VERSION}) at ${TLA_JAR}"
  fi
fi

JAVA_BIN="${JAVA:-java}"

echo "Running TLC: ${SCRIPT_DIR}/ReaderSession.tla with ${CFG_NAME}"
exec "${JAVA_BIN}" -XX:+UseParallelGC -cp "${TLA_JAR}" tlc2.TLC \
  -workers auto \
  -cleanup \
  "$@" \
  -config "${SCRIPT_DIR}/${CFG_NAME}" \
  "${SCRIPT_DIR}/ReaderSession.tla"
