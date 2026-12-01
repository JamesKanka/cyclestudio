#!/usr/bin/env bash
# Double-click on macOS to install CycleStudio onto your Peloton Bike!
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
"$SCRIPT_DIR/install-peloton.sh" "$@"
echo ""
read -r -p "Press ENTER to close this window..."
