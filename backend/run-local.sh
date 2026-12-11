#!/bin/sh
set -eu
backend_dir=$(CDPATH='' cd -- "$(dirname -- "$0")" && pwd)
exec java --source 17 "$backend_dir/src/main/java/com/integrity/bootstrap/LocalFoundation.java"
