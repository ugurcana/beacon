#!/bin/sh
# Entry point of the development container (see Dockerfile, scripts/dev.sh).
set -e

uid=${HOST_UID:-0}
gid=${HOST_GID:-0}

# As root only long enough to hand the volumes to the host's user, then the
# rest runs as that user: whatever the command writes into the checkout
# (a prettier --write, an .eslintcache) belongs to them, not to root.
if [ "$(id -u)" = 0 ] && [ "$uid" != 0 ]; then
  mkdir -p /cache/home
  for dir in /cache /repo/node_modules /repo/connect/.venv; do
    if [ -d "$dir" ] && [ "$(stat -c %u "$dir")" != "$uid" ]; then
      chown -R "$uid:$gid" "$dir"
    fi
  done
  exec setpriv --reuid="$uid" --regid="$gid" --clear-groups "$0" "$@"
fi

cd /repo

# The dependencies follow the lockfile: installed again only when it changed,
# which keeps a hook run to the check itself. Progress goes to stderr, so a
# command's own output stays clean.
lock=$(sha256sum pnpm-lock.yaml | cut -c1-16)
if [ "$(cat node_modules/.beacon-dev-lock 2>/dev/null)" != "$lock" ]; then
  echo "beacon-dev: installing dependencies for this lockfile…" >&2
  pnpm install --frozen-lockfile >&2
  # Chromium for the layout tests, the build the repo's Playwright expects.
  pnpm exec playwright install chromium >&2
  echo "$lock" > node_modules/.beacon-dev-lock
fi

# oxlint's prebuilt binary needs AVX2 since 1.95 and dies with "Illegal
# instruction" on a CPU without it. Node runs it under qemu-user then, which
# emulates the missing instructions: a lint of the whole repo still takes
# about two seconds. node_modules/.bin/oxlint is what lint-staged and
# `pnpm lint` call, and pnpm rewrites it on every install, hence every run.
if ! grep -qw avx2 /proc/cpuinfo && [ -e node_modules/oxlint/bin/oxlint ]; then
  cat > node_modules/.bin/oxlint <<'EOF'
#!/bin/sh
exec qemu-x86_64 -cpu max "$(command -v node)" /repo/node_modules/oxlint/bin/oxlint "$@"
EOF
  chmod +x node_modules/.bin/oxlint
fi

exec "$@"
