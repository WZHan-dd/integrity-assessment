#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$root"
test -z "$(git status --porcelain)"
revision="$(git rev-parse --short HEAD)"
npm ci
npm run build
bash scripts/build-service.sh clean package
artifact=backend/target/integrity-service-0.1.0-SNAPSHOT.jar
listing=$(jar tf "$artifact")
if [[ "$listing" == *LocalDevelopmentIdentity.class* || "$listing" == *LocalMockMessageTransport.class* || "$listing" == *LocalBallotController.class* || "$listing" == *LocalBallots.class* || "$listing" == *LocalMockInbox.class* || "$listing" == *LocalSmsCanary.class* ]]; then
  printf '拒绝打包包含本地适配器的制品\n' >&2
  exit 1
fi
stage=$(mktemp -d)
trap 'rm -rf "$stage"' EXIT
mkdir -p "$stage/integrity-$revision/web" "$stage/integrity-$revision/install"
cp "$artifact" "$stage/integrity-$revision/service.jar"
cp -R dist/. "$stage/integrity-$revision/web/"
cp deploy/linux/{integrity.env.example,integrity.service,nginx.conf.example,database.sql.example,activate.sh,backup.sh,restore.sh} "$stage/integrity-$revision/install/"
cp docs/{production-deployment,message-deployment,real-service-cutover,anonymous-design}.md "$stage/integrity-$revision/install/"

{
  printf 'commit=%s\n' "$(git rev-parse HEAD)"
  printf 'release=integrity-%s\n' "$revision"
} > "$stage/integrity-$revision/VERSION"
mkdir -p .local/releases
tar -czf ".local/releases/integrity-$revision.tar.gz" -C "$stage" "integrity-$revision"
(
  cd .local/releases
  if command -v sha256sum >/dev/null; then
    sha256sum "integrity-$revision.tar.gz"
  else
    shasum -a 256 "integrity-$revision.tar.gz"
  fi > "integrity-$revision.tar.gz.sha256"
)
printf '%s\n' ".local/releases/integrity-$revision.tar.gz"
