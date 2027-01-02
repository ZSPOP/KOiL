#!/usr/bin/env bash
# The five static checks, in one entry point, so pr-check and build-apk cannot drift apart.
#
# Usage: static_checks.sh
#
# Each check runs --self-test first and only then the real scan: rehearse the known breakages, confirm the checker itself
# has not degraded, then check the repository. "Broken yet still green" is the failure mode this ordering exists for,
# same idea as the gitee-mirror rehearsal. All five are pure Python standard library and take seconds, so they run before
# Gradle on purpose -- a locale key dropped from one of the three values*/ directories, an import left unused, a test
# still naming a deleted symbol, an icon-only button with no contentDescription: none of these breaks the build, and
# without this step the shipped APK just quietly falls back to English or loses an accessibility label.
#
# Why each one exists:
#   i18n     Android's fallback is silent: one key missing from values-zh neither crashes nor warns on a Chinese device.
#   unused   The Kotlin compiler does not report unused imports; the IDE's grey hint lives only on a developer machine.
#   refs     Deleting a component is cheap, deleting the test that pins it is the step everybody forgets -- and a test in
#            the same package can name a deleted class with no import at all, so the compiler only catches some of them.
#   a11y     Neither the compiler nor lintDebug fails on `contentDescription = null` (audit B4; see docs/accessibility.md).
#   cjk      The repository rule allows Chinese only in five files; nothing else catches a stray Chinese comment or a
#            full-width parenthesis typed with a Chinese IME (four such leaks were already committed in V1.1.0).
set -uo pipefail

cd "$(dirname "$0")/../.." || exit 1

status=0
for check in check_i18n_parity check_unused_imports check_test_references check_a11y_labels check_no_cjk; do
  python3 "scripts/$check.py" --self-test || status=1
  python3 "scripts/$check.py" || status=1
done
exit "$status"
