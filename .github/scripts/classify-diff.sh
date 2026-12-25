#!/usr/bin/env bash
# Decides which lane a diff belongs to. Prints exactly one word on stdout: full, docs-only or release-only.
# Reasons go to stderr; the caller only reads the word.
#
# Two entry points share one predicate:
#   --base REF                      production path: fetch REF, diff it against HEAD, classify
#   --files F [--gradle-diff G]     fixture path: classify a given file list, no git, no network
#
# The fixture path exists because this verdict is the only thing standing between a release PR and a full
# Gradle pass, and it is 90 lines of shell that no reviewer can be sure of by reading. The rehearsal in
# test-classify-diff.sh pins both directions on every case: a lane that should stay full must not turn
# fast, and a lane that should be fast must not silently fall back.
#
# The failure direction is deliberate everywhere here: anything unexpected prints "full". The expensive
# mistake in this repository is a missed defect, not an extra Gradle pass.
set -uo pipefail

# A version bump touches exactly two kinds of line, and a count ("at most 2 lines") would wave through
# minSdk, isMinifyEnabled or a signing block -- each of them edits 1 add + 1 delete. So the content is
# whitelisted line by line instead.
readonly VERSION_RE='^versionName[[:space:]]*=[[:space:]]*"[0-9]+\.[0-9]+\.[0-9]+"$'
readonly DATE_RE='^buildConfigField\("String",[[:space:]]*"KOIL_RELEASE_DATE",[[:space:]]*"\\"[0-9]{4}-[0-9]{2}-[0-9]{2}\\""\)$'

# Annotations only inside a workflow: the rehearsal reads these on a terminal, where "::notice::" would be noise.
# This is how the old inline block's warning and notice lines survived the move.
ann() { printf '::%s::%s\n' "$1" "$2" >&2; }
say() { if [ "${GITHUB_ACTIONS:-}" = "true" ]; then ann notice "$*"; else printf '%s\n' "$*" >&2; fi; }
warn() { if [ "${GITHUB_ACTIONS:-}" = "true" ]; then ann warning "$*"; else printf '%s\n' "$*" >&2; fi; }

# The whole verdict. $1 = changed paths, one per line; $2 = `git diff -U0` of app/build.gradle.kts (may be empty
# when that file is not part of the diff). Knows nothing about git, which is what makes it testable.
classify() {
    local files=$1 gradle_diff=$2
    local f docs_only=1 outside=0

    if ! grep -q . "$files"; then
        # An empty list is not "nothing to build": it is a comparison that learned nothing (HEAD already at
        # base, a stale base, a diff computed against the wrong ref). Treat it like any other unknown.
        say "no changed files; running the full build"
        echo full
        return 0
    fi

    # Docs-only: every changed path ends in .md. Nothing to compile, so Gradle is skipped -- but the workflow
    # still has to run, because a docs PR needs the required PR Check to report a conclusion.
    # Only the *.md suffix counts. A directory prefix would be wrong: docs/ also holds a .csv, and "docs/**"
    # would wave that (and any future binary or fixture under docs/) through the same unconditional skip.
    # `|| [ -n "$f" ]`: a list whose last line has no newline (a hand-written fixture, an editor that drops it)
    # otherwise skips that line entirely, and a dropped path is a path that cannot veto the lane.
    while IFS= read -r f || [ -n "$f" ]; do
        if [ -z "$f" ]; then continue; fi
        case "$f" in
            *.md) ;;
            *) docs_only=0 ;;
        esac
    done < "$files"
    if [ "$docs_only" = 1 ]; then
        say "every changed file is markdown: nothing to compile"
        echo docs-only
        return 0
    fi

    while IFS= read -r f || [ -n "$f" ]; do
        if [ -z "$f" ]; then continue; fi
        case "$f" in
            CHANGELOG.md | app/build.gradle.kts) ;;
            *)
                say "$f is outside a release diff; running the full build"
                outside=1
                ;;
        esac
    done < "$files"
    if [ "$outside" = 1 ]; then
        echo full
        return 0
    fi

    if grep -qx 'app/build.gradle.kts' "$files"; then
        local parsed=0 bad=0 line text
        while IFS= read -r line; do
            if [ -z "$line" ]; then continue; fi
            text=$(printf '%s' "$line" | sed -e 's/^[+-]//' -e 's/^[[:space:]]*//' -e 's/[[:space:]]*$//')
            if [ -z "$text" ]; then continue; fi
            parsed=$((parsed + 1))
            # A here-string, not a pipe: under pipefail a `grep -q` that exits after the first match can kill
            # `printf` with SIGPIPE and turn a real match into a failure -- the one direction this must not fail in.
            if grep -Eq "$VERSION_RE" <<< "$text"; then continue; fi
            if grep -Eq "$DATE_RE" <<< "$text"; then continue; fi
            say "app/build.gradle.kts changed a line that is not a version line: $text"
            bad=1
            break
        done < <(grep -E '^[+-]' "$gradle_diff" | grep -vE '^(\+\+\+|---)' || true)
        if [ "$bad" = 1 ]; then
            echo full
            return 0
        fi
        # A mode-only change (`chmod +x`) shows up with "old mode"/"new mode" and no +/- lines at all.
        # An empty parse means nothing was confirmed about the content, so it does not get to be a version bump.
        if [ "$parsed" = 0 ]; then
            say "app/build.gradle.kts changed without a single content line; running the full build"
            echo full
            return 0
        fi
    fi

    say "release-only diff: Gradle compile/test/lint can be skipped"
    echo release-only
}

from_fixture() {
    local files=$1 gradle_diff=${2:-/dev/null}
    if [ ! -f "$files" ]; then
        say "fixture $files does not exist; running the full build"
        echo full
        return 0
    fi
    classify "$files" "$gradle_diff"
}

from_git() {
    local base_ref=$1 base work
    base="origin/${base_ref}"
    work=$(mktemp -d) || { say "mktemp failed; running the full build"; echo full; return 0; }
    # shellcheck disable=SC2064  # expand work now, at trap time it is gone
    trap "rm -rf '$work'" RETURN

    # Every uncertain answer falls back to the full build (invariant: one unknown means no shortcut). A swallowed
    # `|| true` would leave the list empty, and the run would take the fast lane on the strength of a failed command.
    if ! git fetch --no-tags origin "refs/heads/${base_ref}:refs/remotes/origin/${base_ref}"; then
        if git rev-parse --verify --quiet "$base" > /dev/null; then
            warn "fetching ${base_ref} failed; judging against the copy this run checked out"
        else
            say "cannot resolve ${base}; running the full build"
            echo full
            return 0
        fi
    fi

    # --no-renames: rename detection reports only the destination, so `git mv app/Main.kt docs/notes.md` would arrive
    # here as a single .md path and take the docs lane while deleting source. With it off both paths appear, and the
    # old one falls outside every whitelist -- which is the answer we want.
    if ! git diff --no-renames --name-only "${base}...HEAD" > "$work/changed"; then
        say "git diff against ${base} failed; running the full build"
        echo full
        return 0
    fi
    say "changed files:"
    cat "$work/changed" >&2

    : > "$work/gradle.diff"
    if grep -qx 'app/build.gradle.kts' "$work/changed"; then
        if ! git diff --no-renames -U0 "${base}...HEAD" -- app/build.gradle.kts > "$work/gradle.diff"; then
            say "git diff of app/build.gradle.kts failed; running the full build"
            echo full
            return 0
        fi
    fi

    classify "$work/changed" "$work/gradle.diff"
}

main() {
    local base_ref="" files="" gradle_diff=""
    while [ $# -gt 0 ]; do
        case "$1" in
            --base | --files | --gradle-diff)
                if [ $# -lt 2 ]; then
                    say "$1 needs an argument; running the full build"
                    echo full
                    exit 0
                fi
                case "$1" in
                    --base) base_ref=$2 ;;
                    --files) files=$2 ;;
                    --gradle-diff) gradle_diff=$2 ;;
                esac
                shift 2
                ;;
            *) say "unknown argument: $1"; echo full; exit 0 ;;
        esac
    done
    if [ -n "$files" ]; then
        from_fixture "$files" "${gradle_diff:-/dev/null}"
    elif [ -n "$base_ref" ]; then
        from_git "$base_ref"
    else
        say "either --base or --files is required; running the full build"
        echo full
    fi
}

main "$@"
