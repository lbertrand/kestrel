#!/bin/bash

set -euo pipefail

SCRIPT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
ROOT_DIR=$(cd "${SCRIPT_DIR}/.." && pwd)

MODE="both"
PORT="8080"
JVM_OPTS="${KESTREL_JVM_OPTS:--Xms256m -Xmx256m}"
COMPACT_HEADERS="true"
ITERATIONS="120"
BUILD_JARS="false"

usage() {
  cat <<EOF
Usage: $(basename "$0") [options]
  --mode programmatic|aot|both   Target mode(s) to train (default: both)
  --port <port>                  Server port during training (default: 8080)
  --jvm-opts "<opts>"            Base JVM flags (default: "\${KESTREL_JVM_OPTS:--Xms256m -Xmx256m}")
  --no-compact-headers           Disable -XX:+UseCompactObjectHeaders
  --iterations <n>               Number of warmup smoke iterations (default: 120)
  --build                        Build fat JARs with ./mvnw package before training
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --mode)
      MODE="$2"
      shift 2
      ;;
    --port)
      PORT="$2"
      shift 2
      ;;
    --jvm-opts)
      JVM_OPTS="$2"
      shift 2
      ;;
    --no-compact-headers)
      COMPACT_HEADERS="false"
      shift
      ;;
    --iterations)
      ITERATIONS="$2"
      shift 2
      ;;
    --build)
      BUILD_JARS="true"
      shift
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      echo "Unknown option: $1" >&2
      usage >&2
      exit 1
      ;;
  esac
done

check_java_25() {
  if ! command -v java >/dev/null 2>&1; then
    echo "ERROR: 'java' not found on PATH." >&2
    exit 1
  fi
  local major
  major=$(java -XshowSettings:properties -version 2>&1 | command grep -E 'java\.specification\.version' | awk -F= '{print $2}' | tr -d '[:space:]' | cut -d. -f1)
  if [[ -z "${major}" ]] || (( major < 25 )); then
    echo "ERROR: Java 25+ is required for Project Leyden (-XX:AOTCacheOutput). Found specification version '${major:-unknown}'." >&2
    java -version >&2 || true
    exit 1
  fi
}

kill_process_on_port() {
  local port="$1"
  local pids
  pids=$(lsof -t -i:"${port}" 2>/dev/null || true)
  if [[ -n "${pids}" ]]; then
    echo "Killing stale process(es) on port ${port}: ${pids}"
    kill -9 ${pids} 2>/dev/null || true
    sleep 0.3
  fi
}

build_jars_if_needed() {
  local kestrel_version="${KESTREL_VERSION:-$(python3 -c 'import xml.etree.ElementTree as ET, sys; root=ET.parse(sys.argv[1]).getroot(); ns={"m":"http://maven.apache.org/POM/4.0.0"}; v=root.findtext("m:version", namespaces=ns); print(root.findtext("m:properties/m:revision", namespaces=ns) if v=="${revision}" else v)' "${ROOT_DIR}/pom.xml")}"
  local need_prog="$1"
  local need_aot="$2"
  local modules=()

  if [[ "${BUILD_JARS}" == "true" ]]; then
    [[ "${need_prog}" == "true" ]] && modules+=("kestrel-example")
    [[ "${need_aot}" == "true" ]] && modules+=("kestrel-aot-example")
  else
    if [[ "${need_prog}" == "true" ]] && [[ ! -f "${ROOT_DIR}/kestrel-example/target/kestrel-example-${kestrel_version}-jar-with-dependencies.jar" ]]; then
      modules+=("kestrel-example")
    fi
    if [[ "${need_aot}" == "true" ]] && [[ ! -f "${ROOT_DIR}/kestrel-aot-example/target/kestrel-aot-example-${kestrel_version}-jar-with-dependencies.jar" ]]; then
      modules+=("kestrel-aot-example")
    fi
  fi

  if [[ ${#modules[@]} -gt 0 ]]; then
    local joined
    joined=$(IFS=,; echo "${modules[*]}")
    echo "Building fat JAR(s) for ${joined}..."
    (cd "${ROOT_DIR}" && ./mvnw package -pl "${joined}" -am -DskipTests -q)
  fi
}

run_training_warmup() {
  local port="$1"
  local iterations="$2"
  python3 - "$port" "$iterations" <<'PY'
import http.client
import json
import sys

port = int(sys.argv[1])
iterations = int(sys.argv[2])

conn = http.client.HTTPConnection("127.0.0.1", port, timeout=10)

def request(method, path, body=None, headers=None, expected=(200,)):
    hdrs = dict(headers or {})
    payload = None
    if body is not None:
        payload = json.dumps(body).encode("utf-8")
        hdrs.setdefault("Content-Type", "application/json")
    conn.request(method, path, body=payload, headers=hdrs)
    resp = conn.getresponse()
    resp.read()
    if resp.status not in expected:
        raise RuntimeError(f"{method} {path} returned {resp.status}, expected {expected}")

for _ in range(iterations):
    request("GET", "/hello", expected=(200,))
    request("GET", "/hello/Leyden", expected=(200,))
    request("GET", "/products/1", expected=(200,))
    request("GET", "/products/response/1", expected=(200,))
    request("GET", "/config/info", expected=(200,))
    request("GET", "/config/live", expected=(200,))
    request("GET", "/observe/health", expected=(200, 204))
    request("GET", "/observe/health/ready", expected=(200, 204))
    request("GET", "/index.html", expected=(200,))
    request("GET", "/test.txt", expected=(200,))
    request(
        "OPTIONS",
        "/products",
        headers={
            "Origin": "https://app.example.com",
            "Access-Control-Request-Method": "GET",
        },
        expected=(204,),
    )
    request(
        "POST",
        "/products/validated",
        body={"name": "", "price": -1},
        expected=(400,),
    )
    request("GET", "/products/problem/99", expected=(404,))

for _ in range(5):
    request("GET", "/products", expected=(200,))
    request("GET", "/observe/metrics", headers={"Accept": "application/json"}, expected=(200,))
    request(
        "POST",
        "/products/validated",
        body={"name": "Leyden Widget", "price": 42.5},
        expected=(200, 201),
    )

conn.close()
print(f"Warmup pass complete ({iterations} core iterations + 5 heavy iterations).")
PY
}

train_mode() {
  local mode="$1"
  local module
  if [[ "${mode}" == "aot" ]]; then
    module="kestrel-aot-example"
  else
    module="kestrel-example"
  fi

  local kestrel_version="${KESTREL_VERSION:-$(python3 -c 'import xml.etree.ElementTree as ET, sys; root=ET.parse(sys.argv[1]).getroot(); ns={"m":"http://maven.apache.org/POM/4.0.0"}; v=root.findtext("m:version", namespaces=ns); print(root.findtext("m:properties/m:revision", namespaces=ns) if v=="${revision}" else v)' "${ROOT_DIR}/pom.xml")}"
  local target_dir="${ROOT_DIR}/${module}/target"
  local jar_path="${target_dir}/${module}-${kestrel_version}-jar-with-dependencies.jar"
  local cache_path="${target_dir}/${module}-${kestrel_version}.aot"
  local log_path="${target_dir}/leyden-training.log"

  if [[ ! -f "${jar_path}" ]]; then
    echo "ERROR: Fat JAR not found at ${jar_path}" >&2
    exit 1
  fi

  local effective_jvm_opts="${JVM_OPTS}"
  if [[ "${COMPACT_HEADERS}" == "true" ]] && [[ "${effective_jvm_opts}" != *"UseCompactObjectHeaders"* ]]; then
    effective_jvm_opts="${effective_jvm_opts} -XX:+UseCompactObjectHeaders"
  fi

  command rm -f "${cache_path}"
  kill_process_on_port "${PORT}"

  echo "=== Training Project Leyden AOT cache for ${mode} (${module}) ==="
  echo "JVM options: ${effective_jvm_opts}"
  echo "Cache output: ${cache_path}"

  local pid=""
  trap 'if [[ -n "${pid}" ]] && kill -0 "${pid}" 2>/dev/null; then kill "${pid}" 2>/dev/null || true; wait "${pid}" 2>/dev/null || true; fi' RETURN

  # shellcheck disable=SC2086
  java ${effective_jvm_opts} \
    -XX:AOTCacheOutput="${cache_path}" \
    -Dkestrel.port="${PORT}" \
    -jar "${jar_path}" > "${log_path}" 2>&1 &
  pid=$!

  local ready="false"
  for _ in $(seq 1 150); do
    if ! kill -0 "${pid}" 2>/dev/null; then
      echo "ERROR: ${module} exited prematurely during training!" >&2
      tail -n 30 "${log_path}" >&2 || true
      exit 1
    fi
    if curl -s --fail "http://127.0.0.1:${PORT}/hello" >/dev/null 2>&1; then
      ready="true"
      break
    fi
    sleep 0.2
  done

  if [[ "${ready}" != "true" ]]; then
    echo "ERROR: ${module} did not become ready on port ${PORT} within 30s." >&2
    tail -n 30 "${log_path}" >&2 || true
    exit 1
  fi

  run_training_warmup "${PORT}" "${ITERATIONS}"

  echo "Stopping ${module} gracefully (SIGTERM) to finalize AOT cache..."
  kill "${pid}"
  wait "${pid}" 2>/dev/null || true
  pid=""
  trap - RETURN

  if [[ ! -s "${cache_path}" ]]; then
    echo "ERROR: Leyden AOT cache file was not generated or is empty: ${cache_path}" >&2
    tail -n 40 "${log_path}" >&2 || true
    exit 1
  fi

  if command grep -Eqi "Unable to use AOT cache|error has occurred while processing the AOT cache|AOTCacheOutput.*failed" "${log_path}"; then
    echo "ERROR: Fatal AOT error detected in ${log_path}:" >&2
    command cat "${log_path}" >&2
    exit 1
  fi

  local size_mb
  size_mb=$(python3 -c "import os; print(f'{os.path.getsize(\"${cache_path}\") / (1024 * 1024):.2f}')")
  echo "Generated ${cache_path} (${size_mb} MB)"
}

check_java_25

case "${MODE}" in
  programmatic)
    build_jars_if_needed "true" "false"
    train_mode "programmatic"
    ;;
  aot)
    build_jars_if_needed "false" "true"
    train_mode "aot"
    ;;
  both)
    build_jars_if_needed "true" "true"
    train_mode "programmatic"
    train_mode "aot"
    ;;
  *)
    echo "ERROR: Invalid --mode '${MODE}'. Expected programmatic, aot, or both." >&2
    exit 1
    ;;
esac
