#!/usr/bin/env bash
set -euo pipefail
# Local uploads used the production directory. Dispatch the isolated job instead.
exec gh workflow run backend-develop.yml --repo TaehoHong/lets_run --ref develop
