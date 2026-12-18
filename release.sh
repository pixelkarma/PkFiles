#!/usr/bin/env bash
set -euo pipefail

case "${1:-}" in
    "") resume=0 ;;
    --resume) resume=1 ;;
    -h|--help)
        printf '%s\n' 'Usage: ./release.sh [--resume]' \
            'Publish the next PkFiles patch release and remove older stable versioned releases.' \
            'Use --resume from the release commit to finish publication or cleanup.'
        exit 0
        ;;
    *) printf 'Usage: ./release.sh [--resume]\n' >&2; exit 2 ;;
esac
[[ "$#" -le 1 ]] || { printf 'Usage: ./release.sh [--resume]\n' >&2; exit 2; }

cd "$(dirname "$0")"

die() { printf 'release: %s\n' "$1" >&2; exit 1; }

for tool in git gh shasum; do
    command -v "$tool" >/dev/null || die "$tool is required"
done

remote="$(git remote get-url origin)" || die "Set origin to the PkFiles GitHub repository"
if [[ "$remote" =~ ^(https://github\.com/|git@github\.com:|ssh://git@github\.com/)([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+)$ ]]; then
    repository="${BASH_REMATCH[2]%.git}"
else
    die "origin must point to a github.com repository"
fi

branch="$(git symbolic-ref --quiet --short HEAD)" || die "Check out a branch before releasing"
[[ -z "$(git status --porcelain)" ]] || die "Commit or stash changes before releasing"
gh auth status --hostname github.com >/dev/null 2>&1 || die "Sign in with gh auth login"

# Use the same limits as the Android versionCode calculation.
version_pattern='(0|[1-9][0-9]{0,2})\.(0|[1-9][0-9]{0,2})\.(0|[1-9][0-9]{0,2})'
current="$(cat VERSION)"
[[ "$current" =~ ^$version_pattern$ ]] || die "VERSION must be MAJOR.MINOR.PATCH with parts from 0 to 999"
major="${BASH_REMATCH[1]}"
minor="${BASH_REMATCH[2]}"
patch="${BASH_REMATCH[3]}"

release_state() {
    gh api --paginate "repos/$repository/releases?per_page=100" \
        --jq ".[] | select(.tag_name == \"$1\") | .draft"
}

subject="$(git log -1 --format=%s)"
if [[ "$resume" == 1 ]]; then
    [[ "$subject" == "Release v$current" ]] || die "Resume from the release commit for v$current"
    version="$current"
else
    if [[ "$subject" == "Release v$current" ]]; then
        state="$(release_state "v$current")"
        [[ "$state" == false ]] || die "Run ./release.sh --resume to finish v$current"
    fi
    [[ "$patch" -lt 999 ]] || die "Patch version reached 999. Set the next minor or major version before releasing"
    version="$major.$minor.$((patch + 1))"
fi

tag="v$version"
apk_name="PkFiles-$tag.apk"
checksum_name="SHA256SUMS.txt"
output_dir="$PWD/app/build/release"
state="$(release_state "$tag")"

if [[ "$resume" == 0 ]]; then
    [[ -z "$state" ]] || die "Release $tag already exists"
    if git show-ref --verify --quiet "refs/tags/$tag"; then
        die "Local tag $tag already exists"
    fi
    remote_tag="$(git ls-remote --refs origin "refs/tags/$tag")"
    [[ -z "$remote_tag" ]] || die "Remote tag $tag already exists"
fi

version_changed=0
committed="$resume"
finish() {
    local status=$?
    if [[ "$status" != 0 ]]; then
        if [[ "$committed" == 1 ]]; then
            printf 'Resume %s with ./release.sh --resume\n' "$tag" >&2
        elif [[ "$version_changed" == 1 ]]; then
            git restore --source=HEAD --staged --worktree -- VERSION
        fi
    fi
}
trap finish EXIT

if [[ "$state" != false ]]; then
    if [[ "$resume" == 0 ]]; then
        version_changed=1
        printf '%s\n' "$version" > VERSION
    fi

    ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
    mkdir -p "$output_dir"
    cp app/build/outputs/apk/debug/app-debug.apk "$output_dir/$apk_name"
    (cd "$output_dir" && shasum -a 256 "$apk_name" > "$checksum_name")

    if [[ "$resume" == 0 ]]; then
        git add VERSION
        git commit -m "Release $tag"
        committed=1
    fi

    if git show-ref --verify --quiet "refs/tags/$tag"; then
        [[ "$(git rev-parse "refs/tags/$tag^{commit}")" == "$(git rev-parse HEAD)" ]] ||
            die "Local tag $tag points to a different commit"
    else
        git tag -a "$tag" -m "PkFiles $tag"
    fi
    git push --atomic origin "HEAD:refs/heads/$branch" "refs/tags/$tag"

    if [[ -z "$state" ]]; then
        gh release create "$tag" --repo "$repository" --verify-tag --draft \
            --title "PkFiles $tag" --generate-notes
    fi
    gh release upload "$tag" "$output_dir/$apk_name" "$output_dir/$checksum_name" \
        --repo "$repository" --clobber
    gh release edit "$tag" --repo "$repository" --draft=false --latest
fi

# Only clean up once the new release is public, complete, and still the latest release.
ready="$(gh release view "$tag" --repo "$repository" --json isDraft,isPrerelease,assets \
    --jq "(.isDraft == false and .isPrerelease == false) and
        (([.assets[] | select(.size > 0) | .name] | index(\"$apk_name\")) != null) and
        (([.assets[] | select(.size > 0) | .name] | index(\"$checksum_name\")) != null)")"
[[ "$ready" == true ]] || die "Verify the published APK and checksum for $tag before cleanup"
latest="$(gh release view --repo "$repository" --json tagName --jq .tagName)"
[[ "$latest" == "$tag" ]] || die "$tag is no longer the latest release. Older releases were kept"

[[ "$version" =~ ^$version_pattern$ ]]
release_code=$((BASH_REMATCH[1] * 1000000 + BASH_REMATCH[2] * 1000 + BASH_REMATCH[3]))
published="$(gh api --paginate "repos/$repository/releases?per_page=100" \
    --jq '.[] | select(.draft == false and .prerelease == false and .published_at != null) | .tag_name')"
while IFS= read -r old_tag; do
    [[ "$old_tag" =~ ^v?$version_pattern$ ]] || continue
    old_code=$((BASH_REMATCH[1] * 1000000 + BASH_REMATCH[2] * 1000 + BASH_REMATCH[3]))
    if [[ "$old_code" -lt "$release_code" ]]; then
        gh release delete "$old_tag" --repo "$repository" --yes
        printf 'Removed older release %s\n' "$old_tag"
    fi
done <<< "$published"

printf 'Published https://github.com/%s/releases/tag/%s\n' "$repository" "$tag"
