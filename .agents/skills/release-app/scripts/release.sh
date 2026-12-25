#!/usr/bin/env bash
set -euo pipefail

# Local signed Release APK builder & GitHub Releases uploader for banread-android.
# Never prints signing secrets or allows unsigned release builds.

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../../../.." && pwd)"
cd "${REPO_ROOT}"

DRY_RUN=0
SKIP_BUILD=0
UPDATE=0
PRERELEASE=0
NOTES_FILE=""
REPO_SLUG="sk123qaq/banread-android"

usage() {
  cat <<'EOF'
Usage: release.sh [options]

Options:
  --dry-run        Print planned actions without building, tagging, or uploading
  --skip-build     Reuse existing app/build/outputs/apk/release/app-release.apk
  --update         Upload/replace assets on an existing GitHub Release (--clobber)
  --notes <file>   Use release notes from <file> (otherwise auto-generate notes)
  --prerelease     Mark the GitHub Release as a pre-release
  -h, --help       Show this help
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --dry-run) DRY_RUN=1; shift ;;
    --skip-build) SKIP_BUILD=1; shift ;;
    --update) UPDATE=1; shift ;;
    --prerelease) PRERELEASE=1; shift ;;
    --notes)
      [[ $# -ge 2 ]] || { echo "ERROR: --notes requires a file path" >&2; exit 2; }
      NOTES_FILE="$2"; shift 2 ;;
    -h|--help) usage; exit 0 ;;
    *) echo "ERROR: unknown option: $1" >&2; usage >&2; exit 2 ;;
  esac
done

VERSION="$(sed -nE 's/^[[:space:]]*versionName[[:space:]]*=[[:space:]]*"([^"]+)".*/\1/p' app/build.gradle.kts | head -n1)"
if [[ -z "${VERSION}" ]]; then
  echo "ERROR: could not parse versionName from app/build.gradle.kts" >&2
  exit 1
fi
TAG="v${VERSION}"
ASSET_NAME="banread-${TAG}-release.apk"
SHA_NAME="${ASSET_NAME}.sha256"
APK_SRC="app/build/outputs/apk/release/app-release.apk"

# Resolve JAVA_HOME to Temurin 21 if unset
if [[ -z "${JAVA_HOME:-}" && -d "${HOME}/.local/share/jdks/temurin-21" ]]; then
  export JAVA_HOME="${HOME}/.local/share/jdks/temurin-21"
  export PATH="${JAVA_HOME}/bin:${PATH}"
fi

# Resolve Android SDK dir
SDK_DIR="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [[ -z "${SDK_DIR}" && -f local.properties ]]; then
  SDK_DIR="$(sed -n 's/^sdk\.dir=//p' local.properties | head -n1)"
fi

# Verify signing configuration exists without leaking contents
SIGNING_PROPS="${BANREAD_SIGNING_PROPS:-${HOME}/.config/banread/signing.properties}"
HAS_ENV_SIGNING=0
if [[ -n "${BANREAD_KEYSTORE_PATH:-}" && -n "${BANREAD_KEYSTORE_PASSWORD:-}" && -n "${BANREAD_KEY_ALIAS:-}" && -n "${BANREAD_KEY_PASSWORD:-}" ]]; then
  HAS_ENV_SIGNING=1
fi
if [[ ! -f "${SIGNING_PROPS}" && "${HAS_ENV_SIGNING}" -ne 1 ]]; then
  echo "ERROR: release signing config missing (expected ${SIGNING_PROPS} or BANREAD_KEYSTORE_* env vars)" >&2
  exit 1
fi

echo "==> Target: ${REPO_SLUG} ${TAG} (versionName=${VERSION})"
echo "==> Signing config present: $([[ "${HAS_ENV_SIGNING}" -eq 1 ]] && echo 'env' || echo "${SIGNING_PROPS}")"
echo "==> Assets: ${ASSET_NAME}, ${SHA_NAME}"

if [[ "${DRY_RUN}" -eq 1 ]]; then
  echo "==> DRY_RUN=1: skipping build, tag, and GitHub Release upload."
  exit 0
fi

# Require clean working tree for reproducible versionCode & tag
if [[ -n "$(git status --porcelain)" ]]; then
  echo "ERROR: git working tree is dirty; commit or stash changes before releasing." >&2
  exit 1
fi

if [[ "${SKIP_BUILD}" -eq 0 ]]; then
  echo "==> Running unit tests and assembling signed Release APK..."
  ./gradlew :core-model:test :app:assembleRelease
fi

if [[ ! -f "${APK_SRC}" ]]; then
  echo "ERROR: APK not found at ${APK_SRC}" >&2
  exit 1
fi

# Verify signature & versionName when build-tools are available
APKSIGNER="$(find "${SDK_DIR}/build-tools" -name apksigner -type f 2>/dev/null | sort -V | tail -n1 || true)"
AAPT2="$(find "${SDK_DIR}/build-tools" -name aapt2 -type f 2>/dev/null | sort -V | tail -n1 || true)"

if [[ -n "${APKSIGNER}" ]]; then
  echo "==> Verifying APK signature..."
  "${APKSIGNER}" verify --min-sdk-version 26 "${APK_SRC}"
else
  echo "WARN: apksigner not found; skipping signature verification" >&2
fi

if [[ -n "${AAPT2}" ]]; then
  BADGING="$("${AAPT2}" dump badging "${APK_SRC}" | sed -n '1p')"
  echo "==> APK badging: ${BADGING}"
  if ! grep -q "name='app.banread.app'" <<<"${BADGING}"; then
    echo "ERROR: APK package name is not app.banread.app" >&2
    exit 1
  fi
  if ! grep -q "versionName='${VERSION}'" <<<"${BADGING}"; then
    echo "ERROR: APK versionName does not match ${VERSION}" >&2
    exit 1
  fi
fi

STAGE_DIR="$(mktemp -d "${TMPDIR:-/tmp}/banread-release-XXXXXX")"
trap 'rm -rf "${STAGE_DIR}"' EXIT

cp -f "${APK_SRC}" "${STAGE_DIR}/${ASSET_NAME}"
(cd "${STAGE_DIR}" && sha256sum "${ASSET_NAME}" > "${SHA_NAME}")

echo "==> Staged files:"
ls -lh "${STAGE_DIR}"
cat "${STAGE_DIR}/${SHA_NAME}"

# Ensure tag points at HEAD and is pushed
if git rev-parse -q --verify "refs/tags/${TAG}" >/dev/null; then
  TAG_COMMIT="$(git rev-list -n1 "${TAG}")"
  HEAD_COMMIT="$(git rev-parse HEAD)"
  if [[ "${TAG_COMMIT}" != "${HEAD_COMMIT}" && "${UPDATE}" -eq 0 ]]; then
    echo "ERROR: tag ${TAG} already exists at ${TAG_COMMIT} (HEAD is ${HEAD_COMMIT}). Use --update only if intentional." >&2
    exit 1
  fi
else
  git tag -a "${TAG}" -m "伴读 BanRead ${TAG}"
fi
git push origin "${TAG}"

# Create or update GitHub Release
if gh release view "${TAG}" -R "${REPO_SLUG}" >/dev/null 2>&1; then
  if [[ "${UPDATE}" -eq 0 ]]; then
    echo "ERROR: GitHub Release ${TAG} already exists on ${REPO_SLUG}; re-run with --update to replace assets." >&2
    exit 1
  fi
  echo "==> Updating existing GitHub Release ${TAG}..."
  gh release upload "${TAG}" -R "${REPO_SLUG}" --clobber \
    "${STAGE_DIR}/${ASSET_NAME}" "${STAGE_DIR}/${SHA_NAME}"
  if [[ -n "${NOTES_FILE}" ]]; then
    gh release edit "${TAG}" -R "${REPO_SLUG}" --notes-file "${NOTES_FILE}"
  fi
else
  CREATE_ARGS=(
    "${TAG}"
    -R "${REPO_SLUG}"
    --title "伴读 BanRead ${TAG}"
  )
  if [[ "${PRERELEASE}" -eq 1 ]]; then
    CREATE_ARGS+=(--prerelease)
  fi
  if [[ -n "${NOTES_FILE}" ]]; then
    CREATE_ARGS+=(--notes-file "${NOTES_FILE}")
  else
    CREATE_ARGS+=(--generate-notes)
  fi
  CREATE_ARGS+=("${STAGE_DIR}/${ASSET_NAME}" "${STAGE_DIR}/${SHA_NAME}")
  echo "==> Creating GitHub Release ${TAG}..."
  gh release create "${CREATE_ARGS[@]}"
fi

gh release view "${TAG}" -R "${REPO_SLUG}" --json tagName,name,url,assets
