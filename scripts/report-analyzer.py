import sys
import os
import re
import json
from datetime import datetime
import textwrap
import subprocess

def parse_gatling_console_output(console_output_path):
    """Parses Gatling console output to extract key metrics."""
    stats = {
        "total_requests": 0,
        "ok_requests": 0,
        "ko_requests": 0,
        "min_response_time": 0,
        "max_response_time": 0,
        "mean_response_time": 0,
        "p50_response_time": 0,
        "p75_response_time": 0,
        "p95_response_time": 0,
        "p99_response_time": 0,
        "mean_tps": 0.0,
        "errors": {}
    }

    with open(console_output_path, 'r', encoding='utf-8', errors='ignore') as f:
        content = f.read()

    # Regex patterns to extract data from the entire content (rely on re.search finding the last match)

    # Request counts (handling commas in numbers and possible hyphens)
    request_counts_match = re.search(r'request count\s+\|\s+([\d,]+)\s+\|\s+([\d,]+)\s+\|\s+([\d,-]+)', content)
    if request_counts_match:
        stats["total_requests"] = int(request_counts_match.group(1).replace(',', ''))
        stats["ok_requests"] = int(request_counts_match.group(2).replace(',', ''))
        # Handle KO which might be '-'
        ko_str = request_counts_match.group(3).replace(',', '')
        stats["ko_requests"] = int(ko_str) if ko_str != '-' else 0
    
    # Response times (OK column values, handling commas in numbers and possible hyphens)
    # The Gatling output shows "OK" column for min, max, mean, percentiles.
    min_rt_match = re.search(r'min response time \(ms\)\s+\|\s+[\d,\-]+\s+\|\s+([\d,]+)', content)
    if min_rt_match: stats["min_response_time"] = int(min_rt_match.group(1).replace(',', ''))

    max_rt_match = re.search(r'max response time \(ms\)\s+\|\s+[\d,\-]+\s+\|\s+([\d,]+)', content)
    if max_rt_match: stats["max_response_time"] = int(max_rt_match.group(1).replace(',', ''))

    mean_rt_match = re.search(r'mean response time \(ms\)\s+\|\s+[\d,\-]+\s+\|\s+([\d,]+)', content)
    if mean_rt_match: stats["mean_response_time"] = int(mean_rt_match.group(1).replace(',', ''))

    p50_rt_match = re.search(r'response time 50th percentile \(ms\)\s+\|\s+[\d,\-]+\s+\|\s+([\d,]+)', content)
    if p50_rt_match: stats["p50_response_time"] = int(p50_rt_match.group(1).replace(',', ''))

    p75_rt_match = re.search(r'response time 75th percentile \(ms\)\s+\|\s+[\d,\-]+\s+\|\s+([\d,]+)', content)
    if p75_rt_match: stats["p75_response_time"] = int(p75_rt_match.group(1).replace(',', ''))

    p95_rt_match = re.search(r'response time 95th percentile \(ms\)\s+\|\s+[\d,\-]+\s+\|\s+([\d,]+)', content)
    if p95_rt_match: stats["p95_response_time"] = int(p95_rt_match.group(1).replace(',', ''))

    p99_rt_match = re.search(r'response time 99th percentile \(ms\)\s+\|\s+[\d,\-]+\s+\|\s+([\d,]+)', content)
    if p99_rt_match: stats["p99_response_time"] = int(p99_rt_match.group(1).replace(',', ''))

    # Mean Throughput (Global) - can be float, no comma replacement needed, but might be '-'
    mean_tps_match = re.search(r'mean throughput \(rps\)\s+\|\s+([\d.]+)', content) # Take the 'Total' throughput
    if mean_tps_match: stats["mean_tps"] = float(mean_tps_match.group(1))

    # Parse errors section
    errors_section_match = re.search(r'---- Errors ----\s*(.*?)(?=\n={20,})', content, re.DOTALL)
    if errors_section_match:
        errors_text = errors_section_match.group(1)
        error_lines = errors_text.strip().split('\n')
        for line in error_lines:
            error_match = re.match(r'>(.*?)\s+([\d,]+)\s+\(\d+%\)', line.strip()) # Also handle comma in error count
            if error_match:
                error_message = error_match.group(1).strip()
                error_count = int(error_match.group(2).replace(',', ''))
                stats["errors"][error_message] = error_count
    return stats

def extract_jfr_metrics(jfr_file_path):
    """Extracts virtual thread, CPU, and memory related metrics from a JFR file."""
    jfr_metrics = {
        "virtual_threads_created": 0,
        "virtual_threads_pinned_count": 0,
        "virtual_threads_pinned_duration_ms": 0.0,
        "min_virtual_threads_pinned_duration_ms": float('inf'),
        "max_virtual_threads_pinned_duration_ms": 0.0,
        "virtual_threads_parked_count": 0,
        "virtual_threads_parked_duration_ms": 0.0,
        "min_virtual_threads_parked_duration_ms": float('inf'),
        "max_virtual_threads_parked_duration_ms": 0.0,
        "jvm_cpu_load_avg": 0.0,
        "min_jvm_cpu_load": float('inf'),
        "max_jvm_cpu_load": 0.0,
        "system_cpu_load_avg": 0.0,
        "min_system_cpu_load": float('inf'),
        "max_system_cpu_load": 0.0,
        "heap_used_avg_mb": 0.0,
        "min_heap_used_mb": float('inf'),
        "max_heap_used_mb": 0.0,
        "gc_pause_total_ms": 0.0,
        "min_gc_pause_ms": float('inf'),
        "max_gc_pause_ms": 0.0,
        "gc_count": 0,
    }

    if not os.path.exists(jfr_file_path):
        return jfr_metrics

    try:
        command = ["jfr", "print", "--json", jfr_file_path]
        result = subprocess.run(command, capture_output=True, text=True, check=True)
        jfr_data = json.loads(result.stdout)
        
        events = jfr_data.get("recording", {}).get("events", []) 

        cpu_loads_jvm = []
        cpu_loads_system = []
        heap_used_values = []
        thread_cpu_loads_user = []
        thread_cpu_loads_system = []

        for event in events:
            event_name = event.get("type")

            # Virtual Thread Metrics
            if event_name == "jdk.VirtualThreadStart":
                jfr_metrics["virtual_threads_created"] += 1
            elif event_name == "jdk.VirtualThreadPinned":
                jfr_metrics["virtual_threads_pinned_count"] += 1
                duration_ns = event.get("values", {}).get("duration", 0)
                duration_ms = duration_ns / 1_000_000
                jfr_metrics["virtual_threads_pinned_duration_ms"] += duration_ms
                jfr_metrics["min_virtual_threads_pinned_duration_ms"] = min(jfr_metrics["min_virtual_threads_pinned_duration_ms"], duration_ms)
                jfr_metrics["max_virtual_threads_pinned_duration_ms"] = max(jfr_metrics["max_virtual_threads_pinned_duration_ms"], duration_ms)
            elif event_name == "jdk.ThreadPark":
                thread_type = event.get("values", {}).get("thread", {}).get("type")
                if thread_type == "VIRTUAL":
                    jfr_metrics["virtual_threads_parked_count"] += 1
                    duration_ns = event.get("values", {}).get("duration", 0)
                    duration_ms = duration_ns / 1_000_000
                    jfr_metrics["virtual_threads_parked_duration_ms"] += duration_ms
                    jfr_metrics["min_virtual_threads_parked_duration_ms"] = min(jfr_metrics["min_virtual_threads_parked_duration_ms"], duration_ms)
                    jfr_metrics["max_virtual_threads_parked_duration_ms"] = max(jfr_metrics["max_virtual_threads_parked_duration_ms"], duration_ms)
            
            # CPU Metrics
            elif event_name == "jdk.CPULoad":
                # We will use ThreadCPULoad for JVM CPU load, this is for overall system load
                system_load = event.get("values", {}).get("machineTotal", 0.0)
                cpu_loads_system.append(system_load)
                jfr_metrics["min_system_cpu_load"] = min(jfr_metrics["min_system_cpu_load"], system_load)
                jfr_metrics["max_system_cpu_load"] = max(jfr_metrics["max_system_cpu_load"], system_load)
            elif event_name == "jdk.ThreadCPULoad":
                user_load = event.get("values", {}).get("user", 0.0)
                system_load = event.get("values", {}).get("system", 0.0)
                thread_cpu_loads_user.append(user_load)
                thread_cpu_loads_system.append(system_load)

            # Memory Metrics
            elif event_name == "jdk.GCHeapMemoryUsage":
                heap_used = event.get("values", {}).get("used", 0) # bytes
                heap_used_mb = heap_used / (1024 * 1024)
                heap_used_values.append(heap_used_mb)
                jfr_metrics["min_heap_used_mb"] = min(jfr_metrics["min_heap_used_mb"], heap_used_mb)
                jfr_metrics["max_heap_used_mb"] = max(jfr_metrics["max_heap_used_mb"], heap_used_mb)
                
            # GC Metrics (using GCPhasePause for pause times)
            elif event_name == "jdk.GCPhasePause":
                duration_str = event.get("values", {}).get("duration", "0S")
                # Extract numeric part from ISO 8601 duration string (e.g., PT0.000002834S -> 0.000002834)
                match = re.match(r'PT([\d.]+)([SMH])', duration_str)
                if match:
                    value = float(match.group(1))
                    unit = match.group(2)
                    if unit == 'S':
                        duration_ns = int(value * 1_000_000_000)
                    elif unit == 'M':
                        duration_ns = int(value * 60 * 1_000_000_000)
                    elif unit == 'H':
                        duration_ns = int(value * 3600 * 1_000_000_000)
                    else:
                        duration_ns = 0
                else:
                    duration_ns = 0

                gc_pause_duration_ms = duration_ns / 1_000_000
                jfr_metrics["gc_pause_total_ms"] += gc_pause_duration_ms
                jfr_metrics["min_gc_pause_ms"] = min(jfr_metrics["min_gc_pause_ms"], gc_pause_duration_ms)
                jfr_metrics["max_gc_pause_ms"] = max(jfr_metrics["max_gc_pause_ms"], gc_pause_duration_ms)
            elif event_name == "jdk.GarbageCollection":
                # This event signifies a GC cycle, so we can use it to count GCs
                jfr_metrics["gc_count"] += 1

        if thread_cpu_loads_user: jfr_metrics["jvm_cpu_load_avg"] = (sum(thread_cpu_loads_user) + sum(thread_cpu_loads_system)) / len(thread_cpu_loads_user)
        if cpu_loads_system: jfr_metrics["system_cpu_load_avg"] = sum(cpu_loads_system) / len(cpu_loads_system)
        if heap_used_values: jfr_metrics["heap_used_avg_mb"] = sum(heap_used_values) / len(heap_used_values)

        # Handle cases where min/max might still be inf/0.0 if no events were found
        if jfr_metrics["min_jvm_cpu_load"] == float('inf'): jfr_metrics["min_jvm_cpu_load"] = 0.0
        if jfr_metrics["min_system_cpu_load"] == float('inf'): jfr_metrics["min_system_cpu_load"] = 0.0
        if jfr_metrics["min_heap_used_mb"] == float('inf'): jfr_metrics["min_heap_used_mb"] = 0.0
        if jfr_metrics["min_gc_pause_ms"] == float('inf'): jfr_metrics["min_gc_pause_ms"] = 0.0
        if jfr_metrics["min_virtual_threads_pinned_duration_ms"] == float('inf'): jfr_metrics["min_virtual_threads_pinned_duration_ms"] = 0.0
        if jfr_metrics["min_virtual_threads_parked_duration_ms"] == float('inf'): jfr_metrics["min_virtual_threads_parked_duration_ms"] = 0.0

    except (subprocess.CalledProcessError, json.JSONDecodeError) as e:
        print(f"Error processing JFR file {jfr_file_path}: {e}")
    
    return jfr_metrics

def generate_html_report(output_dir, gatling_stats, jfr_file_path, gatling_html_report_path, jfr_metrics):
    """Generates a simple HTML report."""
    report_html_path = os.path.join(output_dir, "performance_report.html")
    
    # Format errors for display
    errors_html = ""
    if gatling_stats["errors"]:
        errors_html = "<h3>Errors:</h3><ul>"
        for error, count in gatling_stats["errors"].items():
            errors_html += f"<li>{error}: {count} times</li>"
        errors_html += "</ul>"

    error_rate = 0.0
    if gatling_stats["total_requests"] > 0:
        error_rate = (gatling_stats["ko_requests"] / gatling_stats["total_requests"]) * 100

    html_content = textwrap.dedent(f"""
    <!DOCTYPE html>
    <html lang="en">
    <head>
        <meta charset="UTF-8">
        <meta name="viewport" content="width=device-width, initial-scale=1.0">
        <title>Performance Test Report - {datetime.now().strftime("%Y-%m-%d %H:%M:%S")}</title>
        <style>
            body {{ font-family: Arial, sans-serif; margin: 20px; }}
            h1 {{ color: #333; }}
            h2 {{ color: #555; border-bottom: 1px solid #ccc; padding-bottom: 5px; margin-top: 20px; }}
            table {{ width: 100%; border-collapse: collapse; margin-top: 10px; }}
            th, td {{ border: 1px solid #ddd; padding: 8px; text-align: left; }}
            th {{ background-color: #f2f2f2; }}
            .summary {{ background-color: #e6ffe6; padding: 15px; border-radius: 5px; margin-bottom: 20px; }}
            .error {{ color: red; font-weight: bold; }}
        </style>
    </head>
    <body>
        <h1>Performance Test Report</h1>
        <div class="summary">
            <p><strong>Date:</strong> {datetime.now().strftime("%Y-%m-%d %H:%M:%S")}</p>
            <p><strong>Output Directory:</strong> {output_dir}</p>
        </div>

        <h2>Gatling Summary</h2>
        <table>
            <tr><th>Metric</th><th>Value</th></tr>
            <tr><td>Total Requests</td><td>{gatling_stats["total_requests"]}</td></tr>
            <tr><td>Successful Requests</td><td>{gatling_stats["ok_requests"]}</td></tr>
            <tr><td>Failed Requests</td><td>{gatling_stats["ko_requests"]}</td></tr>
            <tr><td>Error Rate</td><td>{error_rate:.4f}%</td></tr>
            <tr><td>Min Response Time (ms)</td><td>{gatling_stats["min_response_time"]:.4f}</td></tr>
            <tr><td>Max Response Time (ms)</td><td>{gatling_stats["max_response_time"]:.4f}</td></tr>
            <tr><td>Mean Response Time (ms)</td><td>{gatling_stats["mean_response_time"]:.4f}</td></tr>
            <tr><td>p50 Response Time (ms)</td><td>{gatling_stats["p50_response_time"]:.4f}</td></tr>
            <tr><td>p75 Response Time (ms)</td><td>{gatling_stats["p75_response_time"]:.4f}</td></tr>
            <tr><td>p95 Response Time (ms)</td><td>{gatling_stats["p95_response_time"]:.4f}</td></tr>
            <tr><td>p99 Response Time (ms)</td><td>{gatling_stats["p99_response_time"]:.4f}</td></tr>
            <tr><td>Mean Throughput (req/s)</td><td>{gatling_stats["mean_tps"]:.4f}</td></tr>
        </table>
        {errors_html}

        <h2>JFR Insights</h2>
        <table>
            <tr><th>Metric</th><th>Value</th></tr>
            <tr><td>Virtual Threads Created</td><td>{jfr_metrics["virtual_threads_created"]}</td></tr>
            <tr><td>Virtual Threads Pinned Count</td><td>{jfr_metrics["virtual_threads_pinned_count"]}</td></tr>
            <tr><td>Virtual Threads Pinned Duration (ms)</td><td>{jfr_metrics["virtual_threads_pinned_duration_ms"]:.4f}</td></tr>
            <tr><td>Virtual Threads Pinned Duration (Min ms)</td><td>{jfr_metrics["min_virtual_threads_pinned_duration_ms"]:.4f}</td></tr>
            <tr><td>Virtual Threads Pinned Duration (Max ms)</td><td>{jfr_metrics["max_virtual_threads_pinned_duration_ms"]:.4f}</td></tr>
            <tr><td>Virtual Threads Parked Count</td><td>{jfr_metrics["virtual_threads_parked_count"]}</td></tr>
            <tr><td>Virtual Threads Parked Duration (ms)</td><td>{jfr_metrics["virtual_threads_parked_duration_ms"]:.4f}</td></tr>
            <tr><td>Virtual Threads Parked Duration (Min ms)</td><td>{jfr_metrics["min_virtual_threads_parked_duration_ms"]:.4f}</td></tr>
            <tr><td>Virtual Threads Parked Duration (Max ms)</td><td>{jfr_metrics["max_virtual_threads_parked_duration_ms"]:.4f}</td></tr>
            <tr><td>JVM CPU Load (Avg)</td><td>{jfr_metrics["jvm_cpu_load_avg"]:.4f}%</td></tr>
            <tr><td>JVM CPU Load (Min)</td><td>{jfr_metrics["min_jvm_cpu_load"]:.4f}%</td></tr>
            <tr><td>JVM CPU Load (Max)</td><td>{jfr_metrics["max_jvm_cpu_load"]:.4f}%</td></tr>
            <tr><td>System CPU Load (Avg)</td><td>{jfr_metrics["system_cpu_load_avg"]:.4f}%</td></tr>
            <tr><td>System CPU Load (Min)</td><td>{jfr_metrics["min_system_cpu_load"]:.4f}%</td></tr>
            <tr><td>System CPU Load (Max)</td><td>{jfr_metrics["max_system_cpu_load"]:.4f}%</td></tr>
            <tr><td>Heap Used (Avg MB)</td><td>{jfr_metrics["heap_used_avg_mb"]:.4f}</td></tr>
            <tr><td>Heap Used (Min MB)</td><td>{jfr_metrics["min_heap_used_mb"]:.4f}</td></tr>
            <tr><td>Heap Used (Max MB)</td><td>{jfr_metrics["max_heap_used_mb"]:.4f}</td></tr>
            <tr><td>GC Count</td><td>{jfr_metrics["gc_count"]}</td></tr>
            <tr><td>GC Pause Total (ms)</td><td>{jfr_metrics["gc_pause_total_ms"]:.4f}</td></tr>
            <tr><td>GC Pause (Min ms)</td><td>{jfr_metrics["min_gc_pause_ms"]:.4f}</td></tr>
            <tr><td>GC Pause (Max ms)</td><td>{jfr_metrics["max_gc_pause_ms"]:.4f}</td></tr>
        </table>

        <h2>Artifacts</h2>
        <ul>
            <li><a href="{os.path.relpath(gatling_html_report_path, output_dir)}" target="_blank">Full Gatling HTML Report</a></li>
            <li><a href="{os.path.relpath(jfr_file_path, output_dir)}" target="_blank">JFR Recording (for analysis with JDK Mission Control)</a></li>
        </ul>

    </body>
    </html>
    """
    )
    with open(report_html_path, 'w') as f:
        f.write(html_content)
    print(f"HTML report generated: {report_html_path}")

def main():
    if len(sys.argv) < 3:
        print("Usage: python3 report-analyzer.py <output_directory> <gatling_console_output_log>")
        sys.exit(1)

    output_dir = sys.argv[1]
    gatling_console_output_log = sys.argv[2]
    gatling_results_dir = os.path.join(output_dir, "gatling")
    jfr_file_path = os.path.join(output_dir, "kestrel-jfr-recording.jfr")

    # Find the latest Gatling simulation report directory
    latest_gatling_report = None
    if os.path.exists(gatling_results_dir):
        subdirs = [os.path.join(gatling_results_dir, d) for d in os.listdir(gatling_results_dir) if os.path.isdir(os.path.join(gatling_results_dir, d))]
        if subdirs:
            latest_gatling_report = max(subdirs, key=os.path.getmtime)
            print(f"Found latest Gatling report directory: {latest_gatling_report}")
    
    if not latest_gatling_report:
        print(f"Error: No Gatling report found in {gatling_results_dir}")
        sys.exit(1)

    gatling_html_report_index = os.path.join(latest_gatling_report, "index.html")

    if not os.path.exists(gatling_console_output_log):
        print(f"Error: Gatling console output log not found at {gatling_console_output_log}")
        sys.exit(1)

    print(f"Parsing Gatling stats from console output: {gatling_console_output_log}")
    gatling_stats = parse_gatling_console_output(gatling_console_output_log)

    jfr_metrics = extract_jfr_metrics(jfr_file_path)

    generate_html_report(output_dir, gatling_stats, jfr_file_path, gatling_html_report_index, jfr_metrics)

if __name__ == "__main__":
    main()
