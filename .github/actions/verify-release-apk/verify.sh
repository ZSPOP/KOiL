#!/usr/bin/env bash
# Body of the verify-release-apk composite action. Kept in a script rather than inlined in action.yml so it can be read,
# linted and diffed like the rest of the CI code.
#
# Environment (all supplied by the calling workflow):
#   APK                        APK to verify
#   KOIL_CI_VERSION_CODE       planned versionCode (the Resolve plan)
#   KOIL_CI_VERSION_CODE_RAW   the plan before any fallback raise
#   KOIL_CI_MAX_PUBLISHED      largest published number captured before the build
#   KOIL_ARTIFACT_REUSED       1 when the APK came from the main build instead of being compiled by this run
#
# The reuse branch is the reason this file is not two copies: a reused APK's number was assigned by the Build run, not by
# this workflow's plan, so the two plan assertions do not describe it. The one property that must still hold is the one
# that protects users -- strictly above everything already published, because a production package cannot be recalled.
set -uo pipefail

APK="${APK:-app/build/outputs/apk/release/app-release.apk}"
SDK_ROOT="${ANDROID_SDK_ROOT:-/usr/local/lib/android/sdk}"

APKSIGNER=$(ls -1 "$SDK_ROOT"/build-tools/*/apksigner 2>/dev/null | sort -V | tail -1 || true)
if [ -z "$APKSIGNER" ]; then
  echo "::error::apksigner not found ($SDK_ROOT/build-tools/*/apksigner)"
  exit 1
fi
AAPT2=$(ls -1 "$SDK_ROOT"/build-tools/*/aapt2 2>/dev/null | sort -V | tail -1 || true)
if [ -z "$AAPT2" ]; then
  echo "::error::aapt2 not found ($SDK_ROOT/build-tools/*/aapt2)"
  exit 1
fi

VC=$("$AAPT2" dump badging "$APK" | sed -n "s/^package:.*versionCode='\([0-9]*\)'.*/\1/p" | head -1)
if [ -z "$VC" ]; then
  echo "::error::cannot read versionCode from the APK"
  exit 1
fi
echo "VERSION_CODE=$VC" >> "${GITHUB_ENV:-/dev/null}"
if [ -n "${GITHUB_OUTPUT:-}" ]; then
  echo "version-code=$VC" >> "$GITHUB_OUTPUT"
fi

EXPECTED="cc962f1e2524ba8273c9d668436e9926d8a056e49b816e680c730518d46ffe4b"
CERT_OUT=$("$APKSIGNER" verify --print-certs "$APK" 2>&1 || true)
ACTUAL=$(printf '%s\n' "$CERT_OUT" | sed -n 's/^.*SHA-256 digest: //p' | sed -n '1p' | tr -d ':' | tr 'A-F' 'a-f')
if [ "$ACTUAL" != "$EXPECTED" ]; then
  echo "::error::release APK certificate fingerprint mismatch: expected $EXPECTED, actual ${ACTUAL:-<empty>} (most likely a debug signature)"
  exit 1
fi
echo "signing fingerprint verified: $ACTUAL"


PLANNED="${KOIL_CI_VERSION_CODE:-}"
RAW="${KOIL_CI_VERSION_CODE_RAW:-}"
SNAPSHOT_MAX="${KOIL_CI_MAX_PUBLISHED:-}"

if [ "${KOIL_ARTIFACT_REUSED:-0}" = "1" ]; then
  if [ -z "$SNAPSHOT_MAX" ]; then
    echo "::error::versionCode snapshot not injected (MAX=${SNAPSHOT_MAX:-<empty>}); was the Resolve step skipped?"
    exit 1
  fi
  if [ "$VC" -le "$SNAPSHOT_MAX" ]; then
    echo "::error::the reused APK carries versionCode $VC, which is not above the largest published $SNAPSHOT_MAX -- the main build is older than a release already published; re-run the Build workflow on this commit so a fresh APK is produced"
    exit 1
  fi
  echo "versionCode verified on the reused artifact: $VC > largest published $SNAPSHOT_MAX"
  exit 0
fi

if [ -z "$PLANNED" ] || [ -z "$RAW" ] || [ -z "$SNAPSHOT_MAX" ]; then
  echo "::error::versionCode snapshots not injected (PLANNED=${PLANNED:-<empty>} RAW=${RAW:-<empty>} MAX=${SNAPSHOT_MAX:-<empty>}); was the Resolve step skipped?"
  exit 1
fi
# Assertion 1: the number in the APK must equal the plan -- catches a hand-pinned number in app/build.gradle.kts, an
# un-injected env var, a misread aapt2.
if [ "$VC" != "$PLANNED" ]; then
  echo "::error::APK versionCode $VC != planned $PLANNED (a hand-pinned number in app/build.gradle.kts, or a misread aapt2)"
  exit 1
fi
echo "versionCode matches the plan: $VC"

# Assertion 2 compares RAW rather than NEXT on purpose: the Resolve fallback raises an anomalous number straight to
# MAX+1, and comparing the raised value would make the assertion always true -- i.e. no assertion at all -- letting
# through exactly the incident this gate exists for (run_number reset, wrong range rule, records read as 0).
# In the normal flow RAW always equals "largest published + 1", so there is no false alarm; the baseline is a snapshot,
# so a concurrent release no longer affects the result.
if [ "$RAW" -le "$SNAPSHOT_MAX" ]; then
  echo "::error::raw planned $RAW <= largest published at build start $SNAPSHOT_MAX (were the Build records or Release list read as 0? was the range rule changed?)"
  exit 1
fi
echo "versionCode verified: $VC (raw plan $RAW > largest published at build start $SNAPSHOT_MAX)"
