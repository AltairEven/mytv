#!/bin/sh
# Change the upstream files this fork patches, or carry the patch onto a newer upstream commit.
#   tools/upstream-patch.sh edit   check out the pinned upstream plus launcher/upstream.patch in ../work/upstream-edit;
#                                  after moving the submodule, resolve the conflict markers a 3-way apply leaves
#   tools/upstream-patch.sh save   write that checkout back to launcher/upstream.patch and remove it
set -eu
cd "$(dirname "$0")/.."
edit="$(dirname "$PWD")/work/upstream-edit"
patch="$PWD/launcher/upstream.patch"
case "${1-}" in
edit) git -C upstream worktree add --detach "$edit"
      git -C "$edit" apply --3way --directory=launcher/app/src "$patch" ;;
save) # Only tracked files under launcher/app/src reach the patch; anything else would vanish with the checkout.
      lost=$(git -C "$edit" status --porcelain | grep -v '^[^?]. launcher/app/src/' || true)
      [ -z "$lost" ] || { printf 'Not saved, these would be lost (new files belong in launcher/app/src of this repository):\n%s\n' "$lost" >&2; exit 1; }
      git -C "$edit" diff HEAD --check  # refuses leftover conflict markers
      git -C "$edit" diff HEAD --relative=launcher/app/src > "$patch"
      git -C upstream worktree remove --force "$edit" ;;
*) echo "usage: $0 edit|save" >&2; exit 2 ;;
esac
