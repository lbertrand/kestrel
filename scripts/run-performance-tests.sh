#!/bin/bash

# Exit immediately if a command exits with a non-zero status.
set -e

SCRIPT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)

# --- Configuration ---
KESTREL_EXAMPLE_PROG_MODULE="kestrel-example"
KESTREL_EXAMPLE_AOT_MODULE="kestrel-aot-example"
PERF_TESTS_MODULE="kestrel-performance-tests"
KESTREL_PORT="8080"
TIMESTAMP=$(date +"%Y%m%d_%H%M%S")

# --- Functions ---

# Function to parse a Gatling log file
parse_gatling_log() {
    local log_file=$1
    local metric_name=$2
    local result=$(grep "$metric_name" "$log_file" | tail -1 | awk -F'|' '{print $3}' | xargs)
    if [ -z "$result" ]; then
        echo "N/A"
    else
        echo "$result"
    fi
}

# Function to parse total requests from a Gatling log file
parse_gatling_total_requests() {
    local log_file=$1
    local result=$(grep "request count" "$log_file" | tail -1 | awk -F'|' '{print $2}' | xargs)
    if [ -z "$result" ]; then
        echo "0"
    else
        echo "$result"
    fi
}

# Function to parse errors (KO) from a Gatling log file
parse_gatling_errors() {
    local log_file=$1
    local result=$(grep "request count" "$log_file" | tail -1 | awk -F'|' '{print $4}' | xargs)
    if [ -z "$result" ]; then
        echo "0"
    else
        echo "$result"
    fi
}

cleanup() {
    echo "--- Cleaning up processes ---"
    if [ -n "${KESTREL_PID}" ]; then
        if ps -p "${KESTREL_PID}" > /dev/null; then
           echo "Stopping Kestrel application (PID: ${KESTREL_PID})..."
           kill "${KESTREL_PID}"
           wait "${KESTREL_PID}" 2>/dev/null || true
           echo "Kestrel application stopped."
        else
           echo "Kestrel application (PID: ${KESTREL_PID}) is not running."
        fi
    fi
}

kill_process_on_port() {
    local port=$1
    echo "Checking for processes on port ${port}..."
    PID=$(lsof -t -i:${port} || true)
    if [ -n "${PID}" ]; then
        echo "Found process on port ${port} with PID: ${PID}. Killing it..."
        kill -9 "${PID}"
        wait "${PID}" 2>/dev/null || true # Wait for the process to fully terminate
        echo "Process killed."
    else
        echo "No process found on port ${port}."
    fi
}

check_macos_tuning() {
    if [ "$(uname -s)" == "Darwin" ]; then
        local somaxconn
        somaxconn=$(sysctl -n kern.ipc.somaxconn 2>/dev/null || echo 1024)
        if [ "${somaxconn}" -lt 1024 ]; then
            echo "WARNING: macOS kern.ipc.somaxconn is ${somaxconn} (< 1024); high-RPS bursts may see Connection reset by peer. Run: sudo sysctl -w kern.ipc.somaxconn=1024 (see docs/performance-tuning-macos.md)"
        fi
    fi
}

run_test_iteration() {
    local mode=$1
    local simulation_profile=$2

    echo "--- Running test iteration for MODE=${mode}, PROFILE=${simulation_profile} ---"

    local output_dir="$(dirname "${SCRIPT_DIR}")/performance-reports/${TIMESTAMP}_${simulation_profile}_${mode}"
    local jfr_file="${output_dir}/kestrel-jfr-recording.jfr"

    # Select module and JAR based on the mode
    local root_dir
    root_dir="$(dirname "${SCRIPT_DIR}")"
    local kestrel_version="${KESTREL_VERSION:-$(python3 -c 'import xml.etree.ElementTree as ET, sys; root=ET.parse(sys.argv[1]).getroot(); ns={"m":"http://maven.apache.org/POM/4.0.0"}; v=root.findtext("m:version", namespaces=ns); print(root.findtext("m:properties/m:revision", namespaces=ns) if v=="${revision}" else v)' "${root_dir}/pom.xml")}"
    if [ "${mode}" == "aot" ]; then
        local module="${KESTREL_EXAMPLE_AOT_MODULE}"
        local jar="${module}-${kestrel_version}-jar-with-dependencies.jar"
    else
        local module="${KESTREL_EXAMPLE_PROG_MODULE}"
        local jar="${module}-${kestrel_version}-jar-with-dependencies.jar"
    fi
    local jar_path="${root_dir}/${module}/target/${jar}"

    echo "Creating output directory: ${output_dir}"
    mkdir -p "${output_dir}"

    if [ ! -f "${jar_path}" ]; then
        echo "Error: Kestrel example JAR not found at ${jar_path}"
        exit 1
    fi

    kill_process_on_port "${KESTREL_PORT}"

    local base_jvm_opts="${KESTREL_JVM_OPTS:--Xms256m -Xmx256m}"
    local jvm_opts="${base_jvm_opts}"
    if [ "${USE_COMPACT_HEADERS}" == "true" ] && [[ "${jvm_opts}" != *"UseCompactObjectHeaders"* ]]; then
        jvm_opts="${jvm_opts} -XX:+UseCompactObjectHeaders"
    fi
    if [ "${USE_LEYDEN}" == "true" ]; then
        local cache_path="${root_dir}/${module}/target/${module}-${kestrel_version}.aot"
        if [ ! -f "${cache_path}" ]; then
            echo "Leyden AOT cache not found at ${cache_path}; building cache..."
            "${SCRIPT_DIR}/build-leyden-cache.sh" --mode "${mode}" --port "${KESTREL_PORT}" --jvm-opts "${base_jvm_opts}"
        fi
        jvm_opts="${jvm_opts} -XX:AOTCache=${cache_path}"
    fi
    echo "Starting Kestrel application (${mode}) on port ${KESTREL_PORT} with JFR (${jvm_opts})..."
    if [ "${USE_LEYDEN:-false}" == "true" ]; then
        java ${jvm_opts} \
             -Dkestrel.port="${KESTREL_PORT}" \
             -jar "${jar_path}" > "${output_dir}/kestrel-app-${mode}-stdout.log" 2>&1 &
    else
        java ${jvm_opts} \
             -Dkestrel.port="${KESTREL_PORT}" \
             -XX:StartFlightRecording=filename="${jfr_file}",jdk.VirtualThreadStart#enabled=true,jdk.VirtualThreadEnd#enabled=true,jdk.VirtualThreadPinned#enabled=true,jdk.VirtualThreadPinned#threshold=20ms,jdk.ThreadPark#enabled=true,jdk.ThreadPark#threshold=1ms,jdk.ObjectAllocationSample#enabled=true,jdk.GCHeapMemoryUsage#enabled=true,jdk.GCHeapSummary#enabled=true,jdk.CPULoad#enabled=true,jdk.GCPhasePause#enabled=true,jdk.GarbageCollection#enabled=true,jdk.ThreadCPULoad#enabled=true \
             -jar "${jar_path}" > "${output_dir}/kestrel-app-${mode}-stdout.log" 2>&1 &
    fi
    KESTREL_PID=$!
    echo "Kestrel application started with PID: ${KESTREL_PID}"
    # Capture the VM command line to verify the executed main class
    jcmd "${KESTREL_PID}" VM.command_line > "${output_dir}/kestrel-app-${mode}-jcmd-commandline.log"


    echo "Waiting for Kestrel application to start on port ${KESTREL_PORT}..."
    timeout_seconds=60
    start_time=$(date +%s)
    while ! curl -s --fail http://localhost:${KESTREL_PORT}/hello > /dev/null; do
        # If the process is gone, it crashed. Don't keep waiting.
        if ! kill -0 "${KESTREL_PID}" 2>/dev/null; then
            echo "ERROR: Kestrel process (PID: ${KESTREL_PID}) died during startup!"
            echo "Checking logs..."
            tail -n 20 "${output_dir}/kestrel-app-${mode}-stdout.log"
            cleanup
            exit 1
        fi
        if (( $(date +%s) - start_time > timeout_seconds )); then
            echo "Error: Kestrel application did not start within ${timeout_seconds} seconds."
            curl http://localhost:${KESTREL_PORT}/hello
            cleanup
            exit 1
        fi
        echo "Kestrel not yet available, waiting 2 seconds..."
        sleep 2
    done
    echo "Kestrel application is up and running."

    if [ "${USE_LEYDEN:-false}" == "true" ]; then
        if command grep -Eqi "Unable to use AOT cache|error has occurred while processing the AOT cache" "${output_dir}/kestrel-app-${mode}-stdout.log"; then
            echo "ERROR: Project Leyden AOT cache failed to load! See ${output_dir}/kestrel-app-${mode}-stdout.log"
            tail -n 30 "${output_dir}/kestrel-app-${mode}-stdout.log"
            cleanup
            exit 1
        fi
        echo "Starting JFR recording dynamically via jcmd (PID: ${KESTREL_PID})..."
        jcmd "${KESTREL_PID}" JFR.start \
             name=kestrel-perf \
             filename="${jfr_file}" \
             jdk.VirtualThreadStart#enabled=true \
             jdk.VirtualThreadEnd#enabled=true \
             jdk.VirtualThreadPinned#enabled=true \
             jdk.VirtualThreadPinned#threshold=20ms \
             jdk.ThreadPark#enabled=true \
             jdk.ThreadPark#threshold=1ms \
             jdk.ObjectAllocationSample#enabled=true \
             jdk.GCHeapMemoryUsage#enabled=true \
             jdk.GCHeapSummary#enabled=true \
             jdk.CPULoad#enabled=true \
             jdk.GCPhasePause#enabled=true \
             jdk.GarbageCollection#enabled=true \
             jdk.ThreadCPULoad#enabled=true
    fi

    echo "Running Gatling simulations..."

    local mvn_cmd="mvn"
    if [ -x "${SCRIPT_DIR}/../mvnw" ]; then
        mvn_cmd="${SCRIPT_DIR}/../mvnw"
    fi

    local simulation_class
    if [ "${simulation_profile}" == "stress" ]; then
        simulation_class="io.kestrel.perf.simulations.StressSimulation"
    elif [ "${simulation_profile}" == "ramp" ]; then
        simulation_class="io.kestrel.perf.simulations.RampSimulation"
    elif [ "${simulation_profile}" == "json" ]; then
        simulation_class="io.kestrel.perf.simulations.JsonSimulation"
    elif [ "${simulation_profile}" == "string" ]; then
        simulation_class="io.kestrel.perf.simulations.StringSimulation"
    elif [ "${simulation_profile}" == "static" ]; then
        simulation_class="io.kestrel.perf.simulations.StaticFileSimulation"
    elif [ "${simulation_profile}" == "exception" ]; then
        simulation_class="io.kestrel.perf.simulations.ExceptionSimulation"
    elif [ "${simulation_profile}" == "response" ]; then
        simulation_class="io.kestrel.perf.simulations.ResponseSimulation"
    elif [ "${simulation_profile}" == "config" ]; then
        simulation_class="io.kestrel.perf.simulations.ConfigSimulation"
    elif [ "${simulation_profile}" == "config-live" ]; then
        simulation_class="io.kestrel.perf.simulations.LiveConfigSimulation"
    elif [ "${simulation_profile}" == "cors" ]; then
        simulation_class="io.kestrel.perf.simulations.CorsSimulation"
    elif [ "${simulation_profile}" == "jdbc" ]; then
        simulation_class="io.kestrel.perf.simulations.JdbcSimulation"
    elif [ "${simulation_profile}" == "validation" ]; then
        simulation_class="io.kestrel.perf.simulations.ValidationSimulation"
    elif [ "${simulation_profile}" == "observability" ]; then
        simulation_class="io.kestrel.perf.simulations.ObservabilitySimulation"
    elif [ "${simulation_profile}" == "inspect" ]; then
        simulation_class="io.kestrel.perf.simulations.HttpPrimitivesSimulation"
    elif [ "${simulation_profile}" == "http-client" ]; then
        simulation_class="io.kestrel.perf.simulations.HttpClientSimulation"
    elif [ "${simulation_profile}" == "security" ]; then
        simulation_class="io.kestrel.perf.simulations.SecuritySimulation"
    elif [ "${simulation_profile}" == "showcase" ]; then
        simulation_class="io.kestrel.perf.simulations.ShowcaseSimulation"
    elif [ "${simulation_profile}" == "all" ]; then
        echo "--- Running ALL profile ---"
        # Define simulations to iterate through
        local sims=("String" "Json" "StaticFile")

        for sim in "${sims[@]}"; do
            echo "--- Running ${sim}Simulation ---"
            local sim_class="io.kestrel.perf.simulations.${sim}Simulation"
            local sim_lower=$(echo "$sim" | tr '[:upper:]' '[:lower:]')
            local current_sim_output="${output_dir}/${sim_lower}"

            mkdir -p "${current_sim_output}"

            "${mvn_cmd}" gatling:test -pl "${PERF_TESTS_MODULE}" \
                -Dgatling.simulationToRun="${sim_class}" \
                -Dgatling.results.directory="${output_dir}/${sim_lower}/gatling" > "${output_dir}/gatling_${sim_lower}_console_output.log" 2>&1
        done

        echo "Dumping JFR recording from Kestrel application (PID: ${KESTREL_PID})..."
        jcmd "${KESTREL_PID}" JFR.dump filename="${jfr_file}"

        if [ -f "${SCRIPT_DIR}/report-analyzer.py" ]; then
            for sim in "${sims[@]}"; do
                local sim_lower=$(echo "$sim" | tr '[:upper:]' '[:lower:]')
                local current_sim_output="${output_dir}/${sim_lower}"
                local current_sim_log="${output_dir}/gatling_${sim_lower}_console_output.log"

                echo "--- Analyzing ${sim} results ---"
                python3 "${SCRIPT_DIR}/report-analyzer.py" "${current_sim_output}" "${current_sim_log}" "${jfr_file}"
            done
        fi
    else
        simulation_class="io.kestrel.perf.simulations.JsonSimulation"
    fi

    if [ "${simulation_profile}" != "all" ]; then
        "${mvn_cmd}" gatling:test -pl "${PERF_TESTS_MODULE}" \
            -Dgatling.simulationToRun="${simulation_class}" \
            -Dgatling.results.directory="${output_dir}/gatling" > "${output_dir}/gatling_console_output.log" 2>&1

        echo "Dumping JFR recording from Kestrel application (PID: ${KESTREL_PID})..."
        jcmd "${KESTREL_PID}" JFR.dump filename="${jfr_file}"

        local guard_flag=()
        if [ "${ENABLE_GUARD:-false}" == "true" ]; then
            guard_flag=(--fail-on-regression)
        fi
        java -cp "$(dirname "${SCRIPT_DIR}")/${PERF_TESTS_MODULE}/target/classes" \
            io.kestrel.perf.audit.PerformanceAuditCli \
            --jfr "${jfr_file}" \
            --gatling-log "${output_dir}/gatling_console_output.log" \
            --json-out "${output_dir}/audit-summary.json" \
            "${guard_flag[@]}"

        # RUN THE ANALYZER FOR THIS SPECIFIC SIMULATION
        echo "--- Generating local analysis for ${mode} ---"
        if [ -f "${SCRIPT_DIR}/report-analyzer.py" ]; then
            python3 "${SCRIPT_DIR}/report-analyzer.py" "${output_dir}" "${output_dir}/gatling_console_output.log" "${jfr_file}"
        fi
    fi

    echo "--- Test iteration for MODE=${mode} complete. Reports in ${output_dir} ---"
}

run_comparison() {
    local simulation_profile=$1
    echo "--- Running comparison for Programmatic vs AOT for profile: ${simulation_profile} ---"

    echo "Building both example modules..."
    # Build both modules and their shared dependencies in one go
    mvn clean install -pl "${KESTREL_EXAMPLE_PROG_MODULE},${KESTREL_EXAMPLE_AOT_MODULE}" -am -DskipTests > /dev/null 2>&1

    run_test_iteration "programmatic" "${simulation_profile}"
    run_test_iteration "aot" "${simulation_profile}"

    echo "--- Comparison complete, generating summary... ---"

    local prog_output_dir="$(dirname "${SCRIPT_DIR}")/performance-reports/${TIMESTAMP}_${simulation_profile}_programmatic"
    local aot_output_dir="$(dirname "${SCRIPT_DIR}")/performance-reports/${TIMESTAMP}_${simulation_profile}_aot"

    local mvn_cmd="mvn"
    if [ -x "${SCRIPT_DIR}/../mvnw" ]; then
        mvn_cmd="${SCRIPT_DIR}/../mvnw"
    fi

    if [ "${simulation_profile}" == "all" ]; then
        local simulations=("string" "json" "staticfile")
        printf "\n"
        printf "%-20s | %-20s | %-20s\n" "Metric" "Programmatic" "AOT"
        printf "%s\n" "------------------------------------------------------------------"

        for sim in "${simulations[@]}"; do
            printf "\n"
            printf "*** %s ***\n" "$sim"
            local prog_log="${prog_output_dir}/gatling_${sim}_console_output.log"
            local aot_log="${aot_output_dir}/gatling_${sim}_console_output.log"

            local prog_mean=$(parse_gatling_log "${prog_log}" "mean response time")
            local aot_mean=$(parse_gatling_log "${aot_log}" "mean response time")
            printf "%-20s | %-20s | %-20s\n" "Mean Response (ms)" "$prog_mean" "$aot_mean"

            local prog_p95=$(parse_gatling_log "${prog_log}" "response time 95th percentile")
            local aot_p95=$(parse_gatling_log "${aot_log}" "response time 95th percentile")
            printf "%-20s | %-20s | %-20s\n" "p95 Response (ms)" "$prog_p95" "$aot_p95"

            local prog_p99=$(parse_gatling_log "${prog_log}" "response time 99th percentile")
            local aot_p99=$(parse_gatling_log "${aot_log}" "response time 99th percentile")
            printf "%-20s | %-20s | %-20s\n" "p99 Response (ms)" "$prog_p99" "$aot_p99"

            local prog_rps=$(parse_gatling_log "${prog_log}" "mean throughput")
            local aot_rps=$(parse_gatling_log "${aot_log}" "mean throughput")
            printf "%-20s | %-20s | %-20s\n" "Mean RPS" "$prog_rps" "$aot_rps"

            local prog_total=$(parse_gatling_total_requests "${prog_log}")
            local aot_total=$(parse_gatling_total_requests "${aot_log}")
            printf "%-20s | %-20s | %-20s\n" "Total Requests" "$prog_total" "$aot_total"

            local prog_errors=$(parse_gatling_errors "${prog_log}")
            local aot_errors=$(parse_gatling_errors "${aot_log}")
            printf "%-20s | %-20s | %-20s\n" "Total Errors" "$prog_errors" "$aot_errors"
        done
        printf "\n"
    else
        local prog_log="${prog_output_dir}/gatling_console_output.log"
        local aot_log="${aot_output_dir}/gatling_console_output.log"

        local prog_mean=$(parse_gatling_log "${prog_log}" "mean response time")
        local prog_p95=$(parse_gatling_log "${prog_log}" "response time 95th percentile")
        local prog_p99=$(parse_gatling_log "${prog_log}" "response time 99th percentile")
        local prog_rps=$(parse_gatling_log "${prog_log}" "mean throughput")
        local prog_total=$(parse_gatling_total_requests "${prog_log}")
        local prog_errors=$(parse_gatling_errors "${prog_log}")

        local aot_mean=$(parse_gatling_log "${aot_log}" "mean response time")
        local aot_p95=$(parse_gatling_log "${aot_log}" "response time 95th percentile")
        local aot_p99=$(parse_gatling_log "${aot_log}" "response time 99th percentile")
        local aot_rps=$(parse_gatling_log "${aot_log}" "mean throughput")
        local aot_total=$(parse_gatling_total_requests "${aot_log}")
        local aot_errors=$(parse_gatling_errors "${aot_log}")

        printf "\n"
        printf "%-20s | %-20s | %-20s\n" "Metric" "Programmatic" "AOT"
        printf "%s\n" "------------------------------------------------------------------"
        printf "%-20s | %-20s | %-20s\n" "Total Requests" "$prog_total" "$aot_total"
        printf "%-20s | %-20s | %-20s\n" "Total Errors" "$prog_errors" "$aot_errors"
        printf "%-20s | %-20s | %-20s\n" "Mean RPS" "$prog_rps" "$aot_rps"
        printf "%-20s | %-20s | %-20s\n" "Mean Response (ms)" "$prog_mean" "$aot_mean"
        printf "%-20s | %-20s | %-20s\n" "p95 Response (ms)" "$prog_p95" "$aot_p95"
        printf "%-20s | %-20s | %-20s\n" "p99 Response (ms)" "$prog_p99" "$aot_p99"
        printf "\n"
    fi
}


# --- Main Script ---
trap cleanup EXIT

USE_COMPACT_HEADERS="false"
USE_LEYDEN="false"
ENABLE_GUARD="false"

while [[ $# -gt 0 ]]; do
  case $1 in
    --profile)
      SIMULATION_PROFILE="$2"
      shift
      shift
      ;;
    --mode)
      MODE="$2"
      shift
      shift
      ;;
    --compact-headers)
      USE_COMPACT_HEADERS="true"
      shift
      ;;
    --leyden)
      USE_LEYDEN="true"
      USE_COMPACT_HEADERS="true"
      shift
      ;;
    --guard)
      ENABLE_GUARD="true"
      shift
      ;;
    *)
      echo "Unknown option $1"
      exit 1
      ;;
  esac
done

SIMULATION_PROFILE=${SIMULATION_PROFILE:-json}
MODE=${MODE:-programmatic}

check_macos_tuning

if [ "${MODE}" == "comparison" ]; then
    run_comparison "${SIMULATION_PROFILE}"
else
    # Determine which single module to build
    if [ "${MODE}" == "aot" ]; then
        TARGET_BUILD_MODULE="${KESTREL_EXAMPLE_AOT_MODULE}"
    else
        TARGET_BUILD_MODULE="${KESTREL_EXAMPLE_PROG_MODULE}"
    fi

    echo "Building ${TARGET_BUILD_MODULE} and its dependencies..."
    # -pl specifies the project, -am ensures core/parent are built if needed
    mvn clean install -pl "${TARGET_BUILD_MODULE}" -am -DskipTests > /dev/null 2>&1

    run_test_iteration "${MODE}" "${SIMULATION_PROFILE}"
fi

echo "--- Performance test orchestration complete ---"

