#!/usr/bin/env bash
# Rehearsal for .github/scripts/classify-diff.sh -- offline, milliseconds, no Gradle, no network.
#
# What it protects: the fast-lane verdict is the single gate that decides whether a PR pays for compile, test
# and lint. Every mistake it can make is silent. A verdict that turns fast on a diff that touches code drops
# the whole Gradle gate for that PR; a verdict that falls back to full on a genuine release PR costs six
# minutes and nobody investigates. So both directions are pinned here, case by case, on a fixture file list
# instead of a real repository -- which is why the script grew a --files entry point at all.
#
# The pairs matter more than the individual cases: a release-only fixture and the same fixture with one code
# file appended must disagree. A rehearsal that only asserted "release-only on a release diff" would keep
# passing if the classifier had degenerated into "the diff is small, skip the build".
set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CLASSIFY="$SCRIPT_DIR/classify-diff.sh"
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT

PASSED=0
FAILED=0
ok() { echo "  ✅ $1"; PASSED=$((PASSED + 1)); }
bad() { echo "  ❌ $1"; FAILED=$((FAILED + 1)); }

# expect <name> <want> <file-list> [gradle-diff-file]
expect() {
  local name=$1 want=$2 list=$3 diff=${4:-}
  local got
  if [ -n "$diff" ]; then
    got=$(bash "$CLASSIFY" --files "$list" --gradle-diff "$diff" 2> "$WORK/err")
  else
    got=$(bash "$CLASSIFY" --files "$list" 2> "$WORK/err")
  fi
  if [ "$got" = "$want" ]; then
    ok "$name -> $want"
  else
    bad "$name: want '$want', got '$got'"
    sed 's/^/       /' "$WORK/err"
  fi
}

# The two lines a real version bump produces, as `git diff -U0` prints them.
version_diff() {
  cat > "$WORK/gradle-version.diff" << 'EOF'
@@ -42 +42 @@
-    versionName = "9.0.0"
+    versionName = "9.0.1"
@@ -58 +58 @@
-    buildConfigField("String", "KOIL_RELEASE_DATE", "\"1998-12-01\"")
+    buildConfigField("String", "KOIL_RELEASE_DATE", "\"1998-12-22\"")
EOF
}

echo "classify-diff: the lane a diff belongs to"

# --- docs only -------------------------------------------------------------------------------------------------
printf 'README.md\n' > "$WORK/docs1"
expect "one markdown file" docs-only "$WORK/docs1"

printf 'README.md\ndocs/RELEASE_CHECKLIST.md\nCHANGELOG.md\n' > "$WORK/docs3"
expect "three markdown files" docs-only "$WORK/docs3"

# docs/ holds a .csv. A "docs/**" prefix rule would wave it through; the suffix rule must not.
printf 'docs/RELEASE_CHECKLIST.md\ndocs/fuel-prices.csv\n' > "$WORK/docs-csv"
expect "markdown plus a .csv under docs/" full "$WORK/docs-csv"

printf 'README.md\napp/src/main/java/com/llpop/koil/MainActivity.kt\n' > "$WORK/docs-code"
expect "markdown plus one source file" full "$WORK/docs-code"

# --- release only ----------------------------------------------------------------------------------------------
version_diff
printf 'CHANGELOG.md\napp/build.gradle.kts\n' > "$WORK/rel"
expect "version and release-date lines only" release-only "$WORK/rel" "$WORK/gradle-version.diff"

printf 'app/build.gradle.kts\n' > "$WORK/rel-gradle"
expect "build file alone, version-only diff" release-only "$WORK/rel-gradle" "$WORK/gradle-version.diff"

# --- the same diff, one code file added: must fall back --------------------------------------------------------
printf 'CHANGELOG.md\napp/build.gradle.kts\napp/src/main/java/com/llpop/koil/MainActivity.kt\n' > "$WORK/rel-code"
expect "version bump plus one source file" full "$WORK/rel-code" "$WORK/gradle-version.diff"

printf 'CHANGELOG.md\napp/build.gradle.kts\napp/src/main/res/values/strings.xml\n' > "$WORK/rel-res"
expect "version bump plus a resource" full "$WORK/rel-res" "$WORK/gradle-version.diff"

printf 'app/src/test/java/com/llpop/koil/DummyTest.kt\n' > "$WORK/code-only"
expect "code only, no version bump" full "$WORK/code-only"

# --- build file edited outside the two whitelisted lines --------------------------------------------------------
# Each of these is 1 add + 1 delete, exactly the shape a line count would accept.
cat > "$WORK/gradle-minSdk.diff" << 'EOF'
@@ -30 +30 @@
-        minSdk = 26
+        minSdk = 24
EOF
expect "minSdk lowered looks like a version bump" full "$WORK/rel-gradle" "$WORK/gradle-minSdk.diff"

cat > "$WORK/gradle-signing.diff" << 'EOF'
@@ -70 +70 @@
-    isMinifyEnabled = true
+    isMinifyEnabled = false
EOF
expect "minification toggled looks like a version bump" full "$WORK/rel-gradle" "$WORK/gradle-signing.diff"

cat > "$WORK/gradle-mixed.diff" << 'EOF'
@@ -42 +42 @@
-    versionName = "9.0.0"
+    versionName = "9.0.1"
@@ -70 +70 @@
-    isMinifyEnabled = true
+    isMinifyEnabled = false
EOF
expect "version line plus an unrelated line" full "$WORK/rel-gradle" "$WORK/gradle-mixed.diff"

# A two-part version is not the shape bump_version.py writes, so it cannot authorise a release lane.
cat > "$WORK/gradle-badversion.diff" << 'EOF'
@@ -42 +42 @@
-    versionName = "9.0.0"
+    versionName = "1.1"
EOF
expect "malformed versionName" full "$WORK/rel-gradle" "$WORK/gradle-badversion.diff"

# --- empty parse ------------------------------------------------------------------------------------------------
# `chmod +x app/build.gradle.kts` produces mode lines and no +/- content at all.
cat > "$WORK/gradle-modeonly.diff" << 'EOF'
old mode 100644
new mode 100755
EOF
expect "build file with a mode change only" full "$WORK/rel-gradle" "$WORK/gradle-modeonly.diff"

: > "$WORK/empty.diff"
expect "build file listed but an empty diff" full "$WORK/rel-gradle" "$WORK/empty.diff"

# --- a list without a trailing newline --------------------------------------------------------------------------
# A hand-written fixture or an editor that strips the final newline: the last path still has to count. Otherwise
# `app/Main.kt` disappears, the list is only CHANGELOG.md, and the lane reads docs-only.
printf 'CHANGELOG.md\napp/Main.kt' > "$WORK/no-final-newline"
expect "file list without a trailing newline" full "$WORK/no-final-newline"

# --- missing values for the other two switches -------------------------------------------------------------------
got=$(bash "$CLASSIFY" --gradle-diff 2> /dev/null)
if [ "$got" = full ]; then
  ok "--gradle-diff without a value -> full"
else
  bad "--gradle-diff without a value: want 'full', got '$got'"
fi

# --- nothing learned --------------------------------------------------------------------------------------------
: > "$WORK/none"
expect "empty file list" full "$WORK/none"

# --- renames ----------------------------------------------------------------------------------------------------
# A rename is a deletion wearing a destination path. `git mv app/Main.kt docs/notes.md` reports only
# `docs/notes.md` with rename detection on, so the file list looks like one markdown file and the lane would be
# docs-only while source disappeared. Both paths must appear, and the vanished source must answer full.
new_repo() {
  local dir=$WORK/$1
  mkdir -p "$dir/app" "$dir/docs"
  # set -e inside, and a loud failure outside: a fixture whose setup failed leaves HEAD == origin/main, the verdict
  # is "no changed files -> full", and any case expecting full passes on nothing. One of these was already green
  # for that reason -- the destination of `git mv` existed, the move never ran, and the case proved empty-diff
  # handling instead of the rename.
  (
    set -e
    cd "$dir" || exit 1
    git init -q .
    git config user.email t@example.com
    git config user.name t
    printf 'fun main() {}\n' > app/Main.kt
    printf 'versionName = "9.0.0"\n' > app/build.gradle.kts
    printf '# changelog\n' > CHANGELOG.md
    printf '# readme\n' > docs/notes.md
    git add -A
    git commit -qm base
    # The workflow's own fetch is expected to fail without a remote; this ref is what it falls back to.
    git update-ref refs/remotes/origin/main "$(git rev-parse HEAD)"
  ) || bad "fixture repository $1 could not be created"
}

# Runs a command inside a fixture repository; a failure is a rehearsal failure, never a silent skip.
fixture_step() {
  local dir=$WORK/$1 label=$2
  shift 2
  if ! ( set -e; cd "$dir" && "$@" ); then
    bad "fixture step failed ($label); the case below would pass on an empty diff"
    return 1
  fi
}

expect_git() {
  local name=$1 want=$2 dir=$WORK/$3
  local got
  got=$(cd "$dir" && bash "$CLASSIFY" --base main 2> /dev/null)
  if [ "$got" = "$want" ]; then
    ok "$name -> $want"
  else
    bad "$name: want '$want', got '$got'"
  fi
}

new_repo r1
# `docs/from-source.md` does not exist in the base commit: the destination must be new, or `git mv` refuses and the
# case ends up testing an empty diff.
if fixture_step r1 "rename source to markdown" git mv app/Main.kt docs/from-source.md \
    && fixture_step r1 "commit the rename" git commit -qm mv; then
  expect_git "source renamed to a .md file" full r1
fi

new_repo r2
if fixture_step r2 "rename the build file to markdown" git mv app/build.gradle.kts docs/build.md \
    && fixture_step r2 "commit the rename" git commit -qm mv; then
  expect_git "build file renamed to a .md file" full r2
fi

new_repo r3
if fixture_step r3 "rename one markdown file to another" git mv docs/notes.md docs/notes-v2.md \
    && fixture_step r3 "commit the rename" git commit -qm mv; then
  expect_git "one markdown file renamed to another" docs-only r3
fi

# --- direct git entry point --------------------------------------------------------------------------------------
# Not a repository: with no way to resolve the ref the verdict must be full, never a skip. This is the one case
# that exercises the fetch/rev-parse fallbacks without network access.
cd "$WORK" || exit 1
got=$(bash "$CLASSIFY" --base main 2> /dev/null)
if [ "$got" = full ]; then
  ok "outside a repository -> full"
else
  bad "outside a repository: want 'full', got '$got'"
fi
got=$(bash "$CLASSIFY" --files 2> /dev/null)
if [ "$got" = full ]; then
  ok "--files without a value -> full"
else
  bad "--files without a value: want 'full', got '$got'"
fi
got=$(bash "$CLASSIFY" 2> /dev/null)
if [ "$got" = full ]; then
  ok "no arguments -> full"
else
  bad "no arguments: want 'full', got '$got'"
fi

echo
if [ "$FAILED" -eq 0 ]; then
  echo "classify-diff rehearsal: $PASSED passed"
  exit 0
fi
echo "classify-diff rehearsal: $FAILED failed, $PASSED passed"
exit 1
