#!/bin/sh
# Installs Cleckers for the current user, with no root access needed:
#
#   ./install.sh              copies this folder to ~/.local/share/cleckers and adds
#                             Cleckers to the desktop's applications
#   ./install.sh --uninstall  removes both
#
# $XDG_DATA_HOME is used instead of ~/.local/share when it is set. The settings
# (~/.config/cleckers) are left alone either way.
set -eu

data="${XDG_DATA_HOME:-$HOME/.local/share}"
app="$data/cleckers"
entry="$data/applications/com.jonathanhuston.cleckers.desktop"
here="$(cd "$(dirname "$0")" && pwd -P)"

refresh() {
  if command -v update-desktop-database >/dev/null 2>&1; then
    update-desktop-database "$data/applications" >/dev/null 2>&1 || true
  fi
}

case "${1:-}" in
  --uninstall)
    rm -f "$entry"
    rm -rf "$app"
    refresh
    echo "Cleckers is removed."
    ;;
  "")
    if [ ! -x "$here/bin/Cleckers" ] || [ ! -f "$here/cleckers.desktop" ]; then
      echo "install.sh must stay in the Cleckers folder it came in." >&2
      exit 1
    fi
    case "$app" in
      *[\&\|\"\\]*) echo "Cannot install under a path with & | \" or \\ in it: $app" >&2; exit 1 ;;
    esac
    if [ "$here" != "$app" ]; then
      rm -rf "$app"
      mkdir -p "$data"
      cp -R "$here" "$app"
    fi
    mkdir -p "$data/applications"
    sed "s|@APP@|$app|g" "$app/cleckers.desktop" > "$entry"
    refresh
    echo "Cleckers is installed in $app and is in the applications list."
    echo "To remove it: $app/install.sh --uninstall"
    ;;
  *)
    echo "usage: $0 [--uninstall]" >&2
    exit 2
    ;;
esac
