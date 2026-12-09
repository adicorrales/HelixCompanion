# Auto-version

The app version lives in [`version.properties`](../version.properties) (repo root) and is read by Gradle.
`versionName = VERSION_MAJOR.VERSION_MINOR`, and Android shows it prefixed with `V`.

## Rules

| Branch pushed          | versionName        | versionCode |
|------------------------|--------------------|-------------|
| `main` / `master`      | major + 1, minor=0 | +1          |
| `Development` (`dev`)  | minor + 1          | unchanged   |
| anything else          | unchanged          | unchanged   |

The bump happens **once per push cycle**: the first commit after the previous push gets the new
version, later commits reuse it until the branch is pushed again. That is tracked with a marker
inside `.git/`, so it never shows up in the repository.

Building does **not** change the version: it is only bumped when committing (or merging). Two
release builds for different devices from the same commit therefore keep exactly the same
`versionName` / `versionCode`.

## Install (once per clone)

```sh
sh .githooks/install.sh
```

Then enable **Settings → Version Control → Git → Run Git hooks** in Android Studio, otherwise IDE
commits will not execute the hook (the Commit window gear button also offers *Run Git hooks*).

## Manual control

```sh
# Change the version by hand: edit version.properties and commit it.
# The hook respects a manually edited/staged version.properties.

# Skip the automatic bump for one commit:
SKIP_VERSION_BUMP=1 git commit -m "..."

# Skip a single commit entirely (bypasses all hooks):
git commit --no-verify -m "..."
```

## Suggested flow

1. Commit/push on `Development` → minor keeps growing (5.3, 5.4, …).
2. Merge `Development` into `main` and push → version becomes 6.0 with `versionCode` 6.
3. Merge `main` back into `Development` to continue from 6.x.

Notes:
- Automatic merge commits are handled by the `post-merge` hook (installed by the script), so
  merging into `main` also bumps the major/versionCode, and merging `main` into `Development`
  continues from the released `X.0` with `X.1`.
- Hooks are local: commits made from other machines or from GitHub's web UI/squash-merge do not
  bump the version. Run `sh .githooks/install.sh` on every clone.
- Avoid editing `version.properties` by hand unless you really want to override the automation.
