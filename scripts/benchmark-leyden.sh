#!/bin/bash

set -euo pipefail

SCRIPT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
ROOT_DIR=$(cd "${SCRIPT_DIR}/.." && pwd)

RUNS="5"
MODE="both"
PORT="8080"
JVM_OPTS="${KESTREL_JVM_OPTS:--Xms256m -Xmx256m}"
REBUILD_CACHE="false"

usage() {
  cat <<EOF
Usage: $(basename "$0") [options]
  --runs <n>                     Iterations per JVM configuration (default: 5)
  --mode programmatic|aot|both   Target mode(s) to benchmark (default: both)
  --port <port>                  Server port during benchmark (default: 8080)
  --jvm-opts "<opts>"            Base JVM flags (default: "\${KESTREL_JVM_OPTS:--Xms256m -Xmx256m}")
  --rebuild-cache                Force rebuild of .aot caches before benchmarking
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --runs)
      RUNS="$2"
      shift 2
      ;;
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
    --rebuild-cache)
      REBUILD_CACHE="true"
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

ensure_ready() {
  local kestrel_version="${KESTREL_VERSION:-$(python3 -c 'import xml.etree.ElementTree as ET, sys; root=ET.parse(sys.argv[1]).getroot(); ns={"m":"http://maven.apache.org/POM/4.0.0"}; v=root.findtext("m:version", namespaces=ns); print(root.findtext("m:properties/m:revision", namespaces=ns) if v=="${revision}" else v)' "${ROOT_DIR}/pom.xml")}"
  local need_rebuild="${REBUILD_CACHE}"
  if [[ "${MODE}" == "programmatic" || "${MODE}" == "both" ]]; then
    if [[ ! -s "${ROOT_DIR}/kestrel-example/target/kestrel-example-${kestrel_version}.aot" ]]; then
      need_rebuild="true"
    fi
  fi
  if [[ "${MODE}" == "aot" || "${MODE}" == "both" ]]; then
    if [[ ! -s "${ROOT_DIR}/kestrel-aot-example/target/kestrel-aot-example-${kestrel_version}.aot" ]]; then
      need_rebuild="true"
    fi
  fi
  if [[ "${need_rebuild}" == "true" ]]; then
    "${SCRIPT_DIR}/build-leyden-cache.sh" --mode "${MODE}" --port "${PORT}" --jvm-opts "${JVM_OPTS}"
  fi
}

ensure_ready

KESTREL_VERSION="${KESTREL_VERSION:-$(python3 -c 'import xml.etree.ElementTree as ET, sys; root=ET.parse(sys.argv[1]).getroot(); ns={"m":"http://maven.apache.org/POM/4.0.0"}; v=root.findtext("m:version", namespaces=ns); print(root.findtext("m:properties/m:revision", namespaces=ns) if v=="${revision}" else v)' "${ROOT_DIR}/pom.xml")}"
python3 - "${ROOT_DIR}" "${MODE}" "${PORT}" "${RUNS}" "${JVM_OPTS}" "${KESTREL_VERSION}" <<'PY'
import http.client
import math
import os
import shlex
import socket
import statistics
import subprocess
import sys
import time

root_dir = sys.argv[1]
mode_arg = sys.argv[2]
port = int(sys.argv[3])
runs = int(sys.argv[4])
base_jvm_opts = shlex.split(sys.argv[5])

modes = ["programmatic", "aot"] if mode_arg == "both" else [mode_arg]

AOT_ERROR_MARKERS = (
    "Unable to use AOT cache",
    "An error has occurred while processing the AOT cache",
    "AOT cache",
)

def kill_port(target_port):
    res = subprocess.run(["lsof", "-t", f"-i:{target_port}"], capture_output=True, text=True)
    for pid_str in res.stdout.strip().splitlines():
        try:
            os.kill(int(pid_str), 9)
        except OSError:
            pass
    time.sleep(0.15)

def percentile(sorted_vals, pct):
    if not sorted_vals:
        return 0.0
    idx = max(0, min(len(sorted_vals) - 1, math.ceil(pct * len(sorted_vals)) - 1))
    return sorted_vals[idx]

def get_rss_mb(pid):
    res = subprocess.run(["ps", "-o", "rss=", "-p", str(pid)], capture_output=True, text=True)
    kb = int(res.stdout.strip())
    return kb / 1024.0

def measure_once(jar_path, extra_flags, check_aot):
    kill_port(port)
    cmd = ["java", *base_jvm_opts, *extra_flags, f"-Dkestrel.port={port}", "-jar", jar_path]
    t0 = time.perf_counter()
    proc = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    try:
        ttfr_hello_ms = None
        deadline = t0 + 30.0
        while time.perf_counter() < deadline:
            if proc.poll() is not None:
                out = proc.stdout.read()
                raise RuntimeError(f"Server exited prematurely ({proc.returncode}):\n{out}")
            try:
                conn = http.client.HTTPConnection("127.0.0.1", port, timeout=1.0)
                conn.request("GET", "/hello")
                resp = conn.getresponse()
                resp.read()
                conn.close()
                if resp.status == 200:
                    ttfr_hello_ms = (time.perf_counter() - t0) * 1000.0
                    break
            except (OSError, http.client.HTTPException):
                time.sleep(0.005)
        if ttfr_hello_ms is None:
            raise RuntimeError("Timed out waiting for /hello")

        # First JSON request after /hello ready
        conn = http.client.HTTPConnection("127.0.0.1", port, timeout=5.0)
        t_json0 = time.perf_counter()
        conn.request("GET", "/products/1")
        resp = conn.getresponse()
        resp.read()
        if resp.status != 200:
            raise RuntimeError(f"GET /products/1 returned {resp.status}")
        t_json1 = time.perf_counter()
        ttfr_json_ms = (t_json1 - t0) * 1000.0
        first_json_ms = (t_json1 - t_json0) * 1000.0

        # 200-request early-window warmup burst
        latencies_ms = []
        burst_start = time.perf_counter()
        for _ in range(200):
            req_start = time.perf_counter()
            conn.request("GET", "/products/1")
            r = conn.getresponse()
            r.read()
            if r.status != 200:
                raise RuntimeError(f"Warmup GET /products/1 returned {r.status}")
            latencies_ms.append((time.perf_counter() - req_start) * 1000.0)
        warmup_burst_ms = (time.perf_counter() - burst_start) * 1000.0
        conn.close()

        warmup_p99_ms = percentile(sorted(latencies_ms), 0.99)
        rss_mb = get_rss_mb(proc.pid)
    finally:
        if proc.poll() is None:
            proc.terminate()
            try:
                proc.wait(timeout=5)
            except subprocess.TimeoutExpired:
                proc.kill()
                proc.wait()

    stdout_output = proc.stdout.read() if proc.stdout else ""
    if check_aot:
        for line in stdout_output.splitlines():
            if "Unable to use AOT cache" in line or "error has occurred while processing the AOT cache" in line:
                raise RuntimeError(f"AOT cache error detected: {line}")

    return {
        "ttfr_hello_ms": ttfr_hello_ms,
        "ttfr_json_ms": ttfr_json_ms,
        "first_json_ms": first_json_ms,
        "warmup_burst_ms": warmup_burst_ms,
        "warmup_p99_ms": warmup_p99_ms,
        "rss_mb": rss_mb,
    }

for mode in modes:
    module = "kestrel-aot-example" if mode == "aot" else "kestrel-example"
    ver = sys.argv[6]
    jar_path = os.path.join(root_dir, module, "target", f"{module}-{ver}-jar-with-dependencies.jar")
    cache_path = os.path.join(root_dir, module, "target", f"{module}-{ver}.aot")

    configs = [
        ("baseline", [], False),
        ("compact-headers", ["-XX:+UseCompactObjectHeaders"], False),
        ("leyden-compact", ["-XX:+UseCompactObjectHeaders", f"-XX:AOTCache={cache_path}"], True),
    ]

    results = {}
    for cfg_name, flags, check_aot in configs:
        samples = []
        for r in range(runs):
            samples.append(measure_once(jar_path, flags, check_aot))
        results[cfg_name] = samples

    print(f"\n=== Startup, Warmup & RSS Benchmark: {mode.upper()} ({module}, runs={runs}) ===")
    print(f"| {'Config':<16} | {'TTFR /hello (med/mean ms)':<26} | {'TTFR JSON (med/mean ms)':<26} | {'200-Req Burst (med ms)':<22} | {'Burst p99 (med ms)':<18} | {'RSS (med MB)':<12} |")
    print(f"|{'-'*18}|{'-'*28}|{'-'*28}|{'-'*24}|{'-'*20}|{'-'*14}|")

    baseline_hello_med = statistics.median([s["ttfr_hello_ms"] for s in results["baseline"]])
    baseline_rss_med = statistics.median([s["rss_mb"] for s in results["baseline"]])

    for cfg_name, _, _ in configs:
        s_list = results[cfg_name]
        h_med = statistics.median([s["ttfr_hello_ms"] for s in s_list])
        h_mean = statistics.mean([s["ttfr_hello_ms"] for s in s_list])
        j_med = statistics.median([s["ttfr_json_ms"] for s in s_list])
        j_mean = statistics.mean([s["ttfr_json_ms"] for s in s_list])
        b_med = statistics.median([s["warmup_burst_ms"] for s in s_list])
        p99_med = statistics.median([s["warmup_p99_ms"] for s in s_list])
        rss_med = statistics.median([s["rss_mb"] for s in s_list])

        print(
            f"| {cfg_name:<16} | "
            f"{h_med:7.1f} / {h_mean:7.1f} ms       | "
            f"{j_med:7.1f} / {j_mean:7.1f} ms       | "
            f"{b_med:8.1f} ms            | "
            f"{p99_med:7.2f} ms         | "
            f"{rss_med:6.1f} MB    |"
        )

    leyden_hello_med = statistics.median([s["ttfr_hello_ms"] for s in results["leyden-compact"]])
    leyden_rss_med = statistics.median([s["rss_mb"] for s in results["leyden-compact"]])
    hello_delta = ((leyden_hello_med - baseline_hello_med) / baseline_hello_med) * 100.0
    rss_delta = ((leyden_rss_med - baseline_rss_med) / baseline_rss_med) * 100.0
    print(f"Summary ({mode}): Leyden+Compact TTFR /hello delta vs baseline: {hello_delta:+.1f}%, RSS delta vs baseline: {rss_delta:+.1f}%")
PY
