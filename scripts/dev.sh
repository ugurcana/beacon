#!/bin/sh
# Runs a command in the fork's development container, so the checks and the
# git hooks need nothing installed on the host but Docker:
#
#   scripts/dev.sh pnpm lint
#   scripts/dev.sh sh -c 'cd connect && uv run pytest'
#   scripts/dev.sh                  # a shell
#
# The checkout is mounted at /repo. node_modules, connect/.venv and every
# cache (pnpm's store, uv's, Chromium, corepack) are Docker volumes, so
# nothing of theirs lands in the checkout or anywhere else on the host. The
# image is rebuilt when .devcontainer/ or the Python version changes. Inside
# the container already, the command just runs.
set -e

if [ -n "${BEACON_DEV_CONTAINER:-}" ]; then
  if [ $# -eq 0 ]; then exec bash; fi
  exec "$@"
fi

root=$(git -C "$(dirname "$0")/.." rev-parse --show-toplevel)
python=$(cat "$root/connect/.python-version")
recipe=$(cat "$root/.devcontainer/Dockerfile" "$root/.devcontainer/entrypoint.sh" | sha256sum | cut -c1-12)
image="beacon-dev:$recipe-py$python"

if ! docker image inspect "$image" > /dev/null 2>&1; then
  echo "beacon-dev: building the development container…" >&2
  docker build -q --build-arg PYTHON_VERSION="$python" -t "$image" "$root/.devcontainer" > /dev/null
fi

# Docker creates a volume's mount point inside the checkout if it is not
# there, owned by root. Made here first, as the user (both are gitignored).
mkdir -p "$root/node_modules" "$root/connect/.venv"

# The same directory inside as outside, when outside is in the checkout.
case $PWD in
  "$root"/*) workdir="/repo${PWD#"$root"}" ;;
  *) workdir=/repo ;;
esac

# -i always: a pre-push hook reads what is being pushed on stdin.
tty=""
if [ -t 0 ] && [ -t 1 ]; then tty=-t; fi

if [ $# -eq 0 ]; then set -- bash; fi
exec docker run --rm -i $tty \
  -e HOST_UID="$(id -u)" -e HOST_GID="$(id -g)" \
  -v "$root":/repo \
  -v beacon-dev-node-modules:/repo/node_modules \
  -v beacon-dev-venv:/repo/connect/.venv \
  -v beacon-dev-cache:/cache \
  -w "$workdir" \
  "$image" "$@"
