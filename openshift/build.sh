#!/usr/bin/env bash
# Builds all images inside OpenShift (no local Docker needed) from the local sources and writes
# the file that "skaffold deploy -p openshift --build-artifacts" reads.
# Usage: openshift/build.sh [output-file]
set -euo pipefail
cd "$(dirname "$0")/.."
NS=apps
OUT=${1:-target/openshift-images.json}
REGISTRY=image-registry.openshift-image-registry.svc:5000
IMAGES=(event-service booking-service account-service gateway frontend)

oc get namespace "$NS" >/dev/null 2>&1 || oc create namespace "$NS"
oc -n "$NS" get secret account-jwt >/dev/null 2>&1 ||
  oc -n "$NS" create secret generic account-jwt \
    --from-literal=ACCOUNT_JWT_SECRET="$(openssl rand -base64 48)"

build_config() {
  local image=$1 dockerfile=Dockerfile.java module=services/$1
  case $image in
    gateway) module=gateway ;;
    frontend) dockerfile=Dockerfile.frontend module=frontend ;;
  esac
  cat <<YAML
---
apiVersion: image.openshift.io/v1
kind: ImageStream
metadata: {name: $image, namespace: $NS}
---
apiVersion: build.openshift.io/v1
kind: BuildConfig
metadata: {name: $image, namespace: $NS}
spec:
  source: {type: Binary, binary: {}}
  strategy:
    type: Docker
    dockerStrategy:
      dockerfilePath: openshift/$dockerfile
      buildArgs: [{name: MODULE, value: $module}]
  output:
    to: {kind: ImageStreamTag, name: "$image:latest"}
  resources:
    requests: {cpu: 500m, memory: 1Gi}
    limits: {memory: 4Gi}
YAML
}

SRC=$(mktemp -d)
trap 'rm -rf "$SRC"' EXIT
# Tracked and new files only, so target/, node_modules/ and ignored secrets are not uploaded.
git ls-files -co --exclude-standard -z | while IFS= read -r -d '' f; do
  if [ -e "$f" ]; then printf '%s\0' "$f"; fi
done | tar --null -T - -cf - | tar -xf - -C "$SRC"

for i in "${IMAGES[@]}"; do build_config "$i"; done | oc apply -f -

# Upload the sources and start all builds at the same time.
LOGS=$(mktemp -d)
trap 'rm -rf "$SRC" "$LOGS"' EXIT
pids=()
for i in "${IMAGES[@]}"; do
  oc -n "$NS" start-build "$i" --from-dir="$SRC" -o name >"$LOGS/$i" &
  pids+=($!)
done
for p in "${pids[@]}"; do wait "$p"; done
builds=()
for i in "${IMAGES[@]}"; do builds+=("$(cat "$LOGS/$i")"); done

entries=()
for n in "${!IMAGES[@]}"; do
  b=${builds[$n]} i=${IMAGES[$n]}
  echo "Waiting for $b"
  while :; do
    phase=$(oc -n "$NS" get "$b" -o jsonpath='{.status.phase}')
    case $phase in
      Complete) break ;;
      Failed | Error | Cancelled) echo "$b: $phase, see: oc -n $NS logs $b" >&2; exit 1 ;;
    esac
    sleep 2
  done
  digest=$(oc -n "$NS" get "$b" -o jsonpath='{.status.output.to.imageDigest}')
  entries+=("{\"imageName\":\"$i\",\"tag\":\"$REGISTRY/$NS/$i:latest@$digest\"}")
done
mkdir -p "$(dirname "$OUT")"
(IFS=,; echo "{\"builds\":[${entries[*]}]}") >"$OUT"
echo "Wrote $OUT"
