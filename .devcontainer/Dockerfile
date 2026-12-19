# The fork's development container: everything the checks and the git
# hooks need, so none of it has to be installed on the host. Built and run
# by scripts/dev.sh.
#
# Built with .devcontainer/ as its context, so the main image's
# .dockerignore never applies; the Python version comes in as a build
# argument from connect/.python-version.
#
# Mirrors CI (.github/workflows/test-*.yml): Node 24 with pnpm through
# corepack, uv with the Python connect/.python-version names, Go for
# library/, ffmpeg from
# the distribution as the backend suite expects, and Chromium for the
# browser layout tests. Debian 13 rather than 12 for ffmpeg 7: 5.1's FLAC
# HLS output fails five of the streaming tests CI passes.
FROM node:24-trixie

# qemu-user runs oxlint on hosts whose CPU lacks AVX2 - see entrypoint.sh.
RUN apt-get update \
    && apt-get install -y --no-install-recommends ffmpeg qemu-user \
    && rm -rf /var/lib/apt/lists/*

COPY --from=ghcr.io/astral-sh/uv:latest /uv /uvx /usr/local/bin/

# Go for library/ (Beacon's own library, upstream 2.0): the hooks vet and
# test it whenever it changes. The minor version follows library/go.mod.
COPY --from=golang:1.26-trixie /usr/local/go /usr/local/go

# Python lives in the image, so a fresh cache volume never downloads it
# again. Chromium itself has to match the repo's own Playwright version, so
# entrypoint.sh installs it into the cache; only its system libraries are
# here.
ARG PYTHON_VERSION
ENV UV_PYTHON_INSTALL_DIR=/opt/uv-python
RUN test -n "$PYTHON_VERSION" \
    && uv python install "$PYTHON_VERSION" \
    && chmod -R a+rX /opt/uv-python \
    && npx -y playwright@1 install-deps chromium \
    && rm -rf /var/lib/apt/lists/* /root/.npm \
    && corepack enable

# Caches go in the /cache volume, the dependencies in their own volumes
# over node_modules and connect/.venv (see scripts/dev.sh): nothing from
# them lands in the checkout. HUSKY=0 keeps `pnpm install` from pointing
# git's hooks at .husky/_, which would bypass the container (.githooks/).
ENV HOME=/cache/home \
    npm_config_store_dir=/cache/pnpm-store \
    COREPACK_HOME=/cache/corepack \
    UV_CACHE_DIR=/cache/uv \
    UV_LINK_MODE=copy \
    PLAYWRIGHT_BROWSERS_PATH=/cache/ms-playwright \
    PATH=/usr/local/go/bin:$PATH \
    GOPATH=/cache/go \
    GOCACHE=/cache/go-build \
    GOTOOLCHAIN=local \
    PYTHONPYCACHEPREFIX=/cache/pycache \
    RUFF_CACHE_DIR=/cache/ruff \
    PYTEST_ADDOPTS="-p no:cacheprovider" \
    HUSKY=0 \
    BEACON_DEV_CONTAINER=1

COPY entrypoint.sh /usr/local/bin/beacon-dev-entrypoint
ENTRYPOINT ["beacon-dev-entrypoint"]
CMD ["bash"]
