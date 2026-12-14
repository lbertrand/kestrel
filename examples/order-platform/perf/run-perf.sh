#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PLATFORM_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
ROOT_DIR="$(cd "${PLATFORM_DIR}/../.." && pwd)"

if [[ -n "${JAVA_HOME:-}" && -x "${JAVA_HOME}/bin/java" ]]; then
  JAVA_BIN="${JAVA_HOME}/bin/java"
  JFR_BIN="${JAVA_HOME}/bin/jfr"
else
  JAVA_BIN="$(command -v java)"
  JFR_BIN="$(command -v jfr || true)"
fi

MODE="local"
SKIP_STARTUP="false"
PASS_ARGS=()

for arg in "$@"; do
  case "$arg" in
    --compose|--external)
      MODE="external"
      ;;
    --skip-startup)
      SKIP_STARTUP="true"
      ;;
    *)
      PASS_ARGS+=("$arg")
      ;;
  esac
done

if [[ "${MODE}" == "external" ]]; then
  echo "Running benchmark against external/Compose stack (localhost:8081-8083)..."
  exec "${JAVA_BIN}" "${SCRIPT_DIR}/OrderPlatformBenchmark.java" --e2e-kafka "${PASS_ARGS[@]}"
fi

INVENTORY_JAR="${PLATFORM_DIR}/inventory-service/target/inventory-service-1.0.0-SNAPSHOT-all.jar"
ORDER_JAR="${PLATFORM_DIR}/order-service/target/order-service-1.0.0-SNAPSHOT-all.jar"
NOTIFICATION_JAR="${PLATFORM_DIR}/notification-service/target/notification-service-1.0.0-SNAPSHOT-all.jar"

if [[ ! -f "${INVENTORY_JAR}" || ! -f "${ORDER_JAR}" || ! -f "${NOTIFICATION_JAR}" ]]; then
  echo "Building order-platform shaded JARs..."
  "${ROOT_DIR}/mvnw" -f "${PLATFORM_DIR}/pom.xml" package -DskipTests
fi

WORK_DIR="/tmp/kestrel-order-platform-perf"
rm -rf "${WORK_DIR}"
mkdir -p "${WORK_DIR}"

PIDS=()
cleanup() {
  for pid in "${PIDS[@]:-}"; do
    if kill -0 "${pid}" 2>/dev/null; then
      kill "${pid}" 2>/dev/null || true
      wait "${pid}" 2>/dev/null || true
    fi
  done
}
trap cleanup EXIT

now_ms() {
  python3 -c 'import time; print(int(time.time() * 1000))'
}

wait_ready() {
  local port="$1"
  for _ in $(seq 1 120); do
    if curl -sf "http://127.0.0.1:${port}/observe/health/ready" >/dev/null 2>&1; then
      return 0
    fi
    sleep 0.05
  done
  return 1
}

measure_startup_mode() {
  local svc="$1" jar="$2" port="$3" mode="$4" extra_prop="$5"
  local aot_file="${WORK_DIR}/${svc}.aot"
  local log_file="${WORK_DIR}/${svc}-${mode}.log"
  local jvm_flags=()

  if [[ "${mode}" == "compact-headers" ]]; then
    jvm_flags+=("-XX:+UseCompactObjectHeaders")
  elif [[ "${mode}" == "leyden-aot" ]]; then
    # Train Project Leyden AOT cache
    local train_flags=("-XX:+UseCompactObjectHeaders" "-XX:AOTCacheOutput=${aot_file}" "-Dserver.port=${port}")
    if [[ -n "${extra_prop}" ]]; then
      train_flags+=("${extra_prop}")
    fi
    "${JAVA_BIN}" "${train_flags[@]}" -jar "${jar}" >"${WORK_DIR}/${svc}-train.log" 2>&1 &
    local tpid=$!
    PIDS+=("${tpid}")
    wait_ready "${port}"
    curl -sf "http://127.0.0.1:${port}/observe/health/ready" >/dev/null || true
    kill "${tpid}" 2>/dev/null || true
    wait "${tpid}" 2>/dev/null || true
    jvm_flags+=("-XX:+UseCompactObjectHeaders" "-XX:AOTCache=${aot_file}")
  fi

  local run_flags=()
  if [[ ${#jvm_flags[@]} -gt 0 ]]; then
    run_flags+=("${jvm_flags[@]}")
  fi
  run_flags+=("-Dserver.port=${port}")
  if [[ -n "${extra_prop}" ]]; then
    run_flags+=("${extra_prop}")
  fi

  local t0 t1 rss_kb rss_mb
  t0="$(now_ms)"
  "${JAVA_BIN}" "${run_flags[@]}" -jar "${jar}" >"${log_file}" 2>&1 &
  local pid=$!
  PIDS+=("${pid}")
  wait_ready "${port}"
  t1="$(now_ms)"
  rss_kb="$(ps -o rss= -p "${pid}" | tr -d ' ')"
  rss_mb="$(python3 -c "print(f'{${rss_kb}/1024:.1f}')")"
  kill "${pid}" 2>/dev/null || true
  wait "${pid}" 2>/dev/null || true
  echo "${svc}|${mode}|$((t1 - t0))|${rss_mb}"
}

if [[ "${SKIP_STARTUP}" != "true" ]]; then
  echo "=== Startup & Memory Footprint (Default vs. Compact Headers vs. Leyden AOT Cache) ==="
  echo "| Service | JVM Mode | Ready Time (ms) | RSS (MB) |"
  echo "|---|---|---:|---:|"
  for spec in \
    "inventory-service|${INVENTORY_JAR}|18091|" \
    "order-service|${ORDER_JAR}|18092|-Dservices.inventory.base-url=http://127.0.0.1:18091" \
    "notification-service|${NOTIFICATION_JAR}|18093|"; do
    IFS='|' read -r svc jar port extra <<<"${spec}"
    for mode in default compact-headers leyden-aot; do
      IFS='|' read -r s m ms rss <<<"$(measure_startup_mode "${svc}" "${jar}" "${port}" "${mode}" "${extra}")"
      echo "| ${s} | ${m} | ${ms} | ${rss} |"
    done
  done
  echo ""
fi

echo "=== Starting 3-Service Stack with JFR Profiling ==="
"${JAVA_BIN}" -XX:+UseCompactObjectHeaders \
  -XX:StartFlightRecording="filename=${WORK_DIR}/inventory-service.jfr,settings=profile,dumponexit=true" \
  -Dserver.port=18081 \
  -jar "${INVENTORY_JAR}" >"${WORK_DIR}/inventory-live.log" 2>&1 &
INV_PID=$!
PIDS+=("${INV_PID}")

"${JAVA_BIN}" -XX:+UseCompactObjectHeaders \
  -XX:StartFlightRecording="filename=${WORK_DIR}/order-service.jfr,settings=profile,dumponexit=true" \
  -Dserver.port=18082 \
  -Dservices.inventory.base-url=http://127.0.0.1:18081 \
  -jar "${ORDER_JAR}" >"${WORK_DIR}/order-live.log" 2>&1 &
ORD_PID=$!
PIDS+=("${ORD_PID}")

"${JAVA_BIN}" -XX:+UseCompactObjectHeaders \
  -XX:StartFlightRecording="filename=${WORK_DIR}/notification-service.jfr,settings=profile,dumponexit=true" \
  -Dserver.port=18083 \
  -jar "${NOTIFICATION_JAR}" >"${WORK_DIR}/notification-live.log" 2>&1 &
NOTIF_PID=$!
PIDS+=("${NOTIF_PID}")

wait_ready 18081
wait_ready 18082
wait_ready 18083

"${JAVA_BIN}" "${SCRIPT_DIR}/OrderPlatformBenchmark.java" \
  --inventory-url=http://127.0.0.1:18081 \
  --order-url=http://127.0.0.1:18082 \
  --notification-url=http://127.0.0.1:18083 \
  "${PASS_ARGS[@]}"

echo ""
echo "=== Post-Load Footprint & Health ==="
for entry in "inventory-service:${INV_PID}:18081" "order-service:${ORD_PID}:18082" "notification-service:${NOTIF_PID}:18083"; do
  IFS=':' read -r svc pid port <<<"${entry}"
  rss_kb="$(ps -o rss= -p "${pid}" | tr -d ' ')"
  rss_mb="$(python3 -c "print(f'{${rss_kb}/1024:.1f}')")"
  health="$(curl -s "http://127.0.0.1:${port}/observe/health/ready")"
  echo "- ${svc}: RSS=${rss_mb} MB | health=${health}"
done

# Graceful shutdown so JFR dumps cleanly
for pid in "${INV_PID}" "${ORD_PID}" "${NOTIF_PID}"; do
  kill "${pid}" 2>/dev/null || true
  wait "${pid}" 2>/dev/null || true
done

if [[ -n "${JFR_BIN}" && -x "${JFR_BIN}" ]]; then
  echo ""
  echo "=== JFR Virtual-Thread Pinning & GC Summary ==="
  echo "| Service | VirtualThreadPinned Events | GarbageCollection Events | JFR Size |"
  echo "|---|---:|---:|---:|"
  for svc in inventory-service order-service notification-service; do
    jfr_file="${WORK_DIR}/${svc}.jfr"
    pinned="$("${JFR_BIN}" print --events jdk.VirtualThreadPinned "${jfr_file}" 2>/dev/null | grep -c "jdk.VirtualThreadPinned" || true)"
    gc_count="$("${JFR_BIN}" print --events jdk.GarbageCollection "${jfr_file}" 2>/dev/null | grep -c "jdk.GarbageCollection" || true)"
    size_h="$(du -h "${jfr_file}" | awk '{print $1}')"
    echo "| ${svc} | ${pinned} | ${gc_count} | ${size_h} |"
  done
fi
