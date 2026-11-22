#!/bin/sh
# Resolve the real path, so a symlink to this file (the workspace's release/tv-deploy.command) works too.
cd "$(/usr/bin/dirname "$(/bin/realpath "$0")")/.." || exit 1
exec /usr/bin/python3 tools/tv-deploy.py console
