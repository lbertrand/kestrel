#!/bin/bash

set -euo pipefail

SCRIPT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
ROOT_DIR=$(cd "${SCRIPT_DIR}/.." && pwd)

JFR_FILE=""
GATLING_LOG=""
MODE="aot"
PROFILE="jdbc"
USE_LEYDEN="true"
MIN_SCORE="70"
MAX_P99_MS="50"
MAX_PINNED_20MS="0"
MAX_GC_PAUSE_MS="100"

while [[ $# -gt 0 ]]; do
  case "$1" in
    --jfr)
      JFR_FILE="$2"
      shift 2
      ;;
    --gatling-log)
      GATLING_LOG="$2"
      shift 2
      ;;
    --mode)
      MODE="$2"
      shift 2
      ;;
    --profile)
      PROFILE="$2"
      shift 2
      ;;
    --no-leyden)
      USE_LEYDEN="false"
      shift
      ;;
    --min-score)
      MIN_SCORE="$2"
      shift 2
      ;;
    --max-p99-ms)
      MAX_P99_MS="$2"
      shift 2
      ;;
    --max-pinned-20ms)
      MAX_PINNED_20MS="$2"
      shift 2
      ;;
    --max-gc-pause-ms)
      MAX_GC_PAUSE_MS="$2"
      shift 2
      ;;
    *)
      echo "Unknown option: $1" >&2
      exit 1
      ;;
  esac
done

if [[ -n "${JFR_FILE}" ]]; then
  if [[ ! -d "${ROOT_DIR}/kestrel-performance-tests/target/classes" ]]; then
    (cd "${ROOT_DIR}" && ./mvnw compile -pl kestrel-performance-tests -q)
  fi
  args=(
    --jfr "${JFR_FILE}"
    --min-score "${MIN_SCORE}"
    --max-p99-ms "${MAX_P99_MS}"
    --max-pinned-20ms "${MAX_PINNED_20MS}"
    --max-gc-pause-ms "${MAX_GC_PAUSE_MS}"
    --fail-on-regression
  )
  if [[ -n "${GATLING_LOG}" ]]; then
    args+=(--gatling-log "${GATLING_LOG}")
  fi
  exec java -cp "${ROOT_DIR}/kestrel-performance-tests/target/classes" \
    io.kestrel.perf.audit.PerformanceAuditCli "${args[@]}"
fi

cmd=("${SCRIPT_DIR}/run-performance-tests.sh" --mode "${MODE}" --profile "${PROFILE}" --guard)
if [[ "${USE_LEYDEN}" == "true" ]]; then
  cmd+=(--leyden)
fi
exec "${cmd[@]}"
