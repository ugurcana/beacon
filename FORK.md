# This fork

`ugurcana/beacon` is a fork of [`mihaitom/beacon`](https://github.com/mihaitom/beacon)
with its own releases: the Windows desktop app, an Android app
(`android/`) and the Docker image `ghcr.io/ugurcana/beacon`. CLAUDE.md
describes the project itself. This file covers what is different here and
what must survive every merge from upstream.

## Branches and remotes

- **`development`**: day-to-day work. CI runs on every push, and nothing
  is released from it.
- **`main`**: releases only. `development` is merged into it when a batch
  is worth shipping.
- Upstream is `https://github.com/mihaitom/beacon`, usually the git remote
  `origin` in a local checkout. Pushing there is refused. The fork itself
  is `https://github.com/ugurcana/beacon`, the remote `fork` locally.

## Catching up with upstream

Merge **upstream's `main`** (its released code), not its `development`.
Exceptions are single fixes picked deliberately, with `git cherry-pick -x`,
so that a later merge recognises them.

Do the merge on a branch off `development` (`upstream-sync/<upstream
version>`), and open a pull request into `development` instead of pushing
to it. The pull request says what upstream brought, how each conflict was
resolved, and what needs a person's judgement.

Where upstream has built something the fork also has, **upstream's version
wins**: take it and remove the fork's own. Remove its tests too, unless
they check something upstream's do not. Then look for what the fork's
other code assumed about the replaced version: a setting or a function
upstream removed still compiles in a file that merged cleanly. Most of the
real damage in a merge has been there, not in the conflicts.

### What must stay the fork's own

| Where                                                                           | Fork's value                                                                                 | Why                                                                                                                          |
| ------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------- |
| `connect/lyrics/shared.py` `USER_AGENT`                                         | names `https://github.com/ugurcana/beacon`                                                   | Upstream's maintainer asked that the fork not present itself as upstream to third-party services                             |
| `connect/core/fanart.py` `_PROJECT_KEY`                                         | the fork's own Fanart.tv project key                                                         | Same request; upstream's key identifies upstream                                                                             |
| `electron-builder.yml` `publish.owner`                                          | `ugurcana`                                                                                   | The desktop app updates from the fork's releases                                                                             |
| `src/renderer/src/services/project.ts` `GITHUB_REPO`                            | `ugurcana/beacon`                                                                            | The update check and the links in the app                                                                                    |
| `src/main/index.ts` `RELEASE_DOWNLOADS`                                         | `https://github.com/ugurcana/beacon/releases/download`                                       | The updater downloads the tag the renderer found on the fork; upstream's URL would install upstream's build, or fail         |
| `.github/workflows/_ensure-release.yml`                                         | the draft PATCH also sends `tag_name`                                                        | Without it a rebuilt version's draft loses its tag and the builds create duplicate drafts. Drop once upstream has a fix      |
| `.github/workflows/test-package.yml`, `test-ffmpeg.yml`                         | no macOS leg                                                                                 | The fork ships no macOS build, and a macOS runner GitHub cannot provide in time cancels the job and fails the run            |
| `.github/workflows/publish-fork.yml`, `publish-android.yml`, `_publish-android.yml` | the fork's own                                                                           | Publish Fork is how the fork releases: one draft, then Windows, Android and Docker                                           |
| `android/`                                                                      | the fork's own                                                                               | Upstream has no Android app. Its WebView side is `services/nativeAudioEngine.ts`, which must implement every `PlaybackEngine` member |
| `CHANGELOG.md`                                                                  | the fork's sections stay alongside upstream's                                                | Each release's notes are its own section (`scripts/release-notes.sh`)                                                        |

Other mentions of `mihaitom` stay as they are: links to upstream's
documentation, its issue templates, its credits. Only what identifies the
running app to someone else, or decides where updates come from, is the
fork's.

### Versions

A merge does not release anything, and leaves the version as it is. A
fork release takes upstream's version and increments the patch: upstream
1.15.0 became fork 1.15.1. It is always a plain `x.y.z`, because the
desktop updater offers no pre-release to a stable install. The version
lives in four files, which `scripts/release-notes.sh` checks: `package.json`,
`connect/pyproject.toml`, the `beacon-connect` entry in `connect/uv.lock`,
and `CONNECT_VERSION` in `connect/lyrics/shared.py`.

## The development container

Nothing for the checks is installed on the development host: no Node, pnpm,
uv, Python or Go. Everything runs in a container that `scripts/dev.sh` builds
from `.devcontainer/`, and only Docker is needed:

```bash
scripts/dev.sh pnpm lint                      # any command, in the checkout
scripts/dev.sh                                # a shell
git config core.hooksPath .githooks           # once per clone: hooks through it
```

`node_modules`, `connect/.venv` and every cache are Docker volumes, not
files in the checkout, and the container works as the host's user, so
nothing it writes belongs to root. `.githooks/` runs upstream's
`.husky/pre-commit` and `pre-push` in it unchanged. On a push it then
lints the whole repo, because nothing else does: CI does not lint, and
lint-staged only sees staged files under `src/`. On a CPU without AVX2,
whose oxlint binary dies with "Illegal instruction", the container runs it
under QEMU (`.devcontainer/entrypoint.sh`).

## Checks

The same as CLAUDE.md's, and all of them before a pull request:
`pnpm format:check`, `pnpm lint`, `pnpm type-check`, `pnpm test:unit`, and in
`connect/`, `uv run --group dev ruff format --check .`, `ruff check .` and
`uv run pytest`. A type error in `nativeAudioEngine.ts` after a merge means
upstream added a member to the engine interface. Implement it on Android
too, or say plainly that it is not implemented there yet.

## Releasing

This is the maintainer's step, never done by an automated catch-up. Merge
`development` into `main`, set the version in the four files, and turn
the CHANGELOG's `[Unreleased]` section into a dated `[x.y.z]` one. Then run
**Publish Fork (Manual)** on `main`, check that its single draft has the
`.exe`, `.blockmap`, `latest.yml` and the `.apk`, and publish it.
