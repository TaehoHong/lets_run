#!/bin/bash
# Forced command on the dedicated deployment key. Never evaluate caller-supplied shell text.
set -euo pipefail
if [[ ${SSH_ORIGINAL_COMMAND:-} =~ ^deploy\ ([0-9a-f]{40})\ ([0-9a-f]{64})$ ]]; then
    exec /usr/bin/sudo -n -- /home/taeho/app-dev/blue-green-deploy.sh "${BASH_REMATCH[1]}" "${BASH_REMATCH[2]}"
fi
exit 2
