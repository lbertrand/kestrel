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

def _parse_duration_ms(raw):
    """Parses a JFR duration from either numeric nanoseconds or an ISO-8601 duration string."""
    if raw is None:
        return 0.0
    if isinstance(raw, (int, float)):
        return float(raw) / 1_000_000.0
    if isinstance(raw, str):
        match = re.match(r'^PT([\d.]+)([SMH])$', raw.strip(), re.IGNORECASE)
        if match:
            value = float(match.group(1))
            unit = match.group(2).upper()
            if unit == 'S':
                return value * 1_000.0
            if unit == 'M':
                return value * 60_000.0
            if unit == 'H':
                return value * 3_600_000.0
        try:
            return float(raw) / 1_000_000.0
        except ValueError:
            return 0.0
    return 0.0

def extract_jfr_metrics(jfr_file_path, total_requests=0):
    """Extracts virtual thread, CPU, and memory related metrics from a JFR file."""
    jfr_metrics = {
        "virtual_threads_created": 0,
        "virtual_threads_pinned_count": 0,
        "virtual_threads_pinned_over_20ms": 0,
        "virtual_threads_pinned_duration_ms": 0.0,
        "min_virtual_threads_pinned_duration_ms": float('inf'),
        "max_virtual_threads_pinned_duration_ms": 0.0,
        "virtual_threads_parked_count": 0,
        "virtual_threads_parked_duration_ms": 0.0,
        "min_virtual_threads_parked_duration_ms": float('inf'),
        "max_virtual_threads_parked_duration_ms": 0.0,
        "allocation_sample_count": 0,
        "allocation_sampled_mb": 0.0,
        "thread_local_samples": 0,
        "top_allocations": [],
        "top_parking_hotspots": [],
        "jvm_cpu_load_avg": 0.0,
        "min_jvm_cpu_load": float('inf'),
        "max_jvm_cpu_load": 0.0,
        "system_cpu_load_avg": 0.0,
        "min_system_cpu_load": float('inf'),
        "max_system_cpu_load": 0.0,
        "heap_after_gc_avg_mb": 0.0,
        "heap_after_gc_min_mb": float('inf'),
        "heap_after_gc_max_mb": 0.0,
        "heap_before_gc_avg_mb": 0.0,
        "heap_before_gc_max_mb": 0.0,
        "heap_committed_max_mb": 0.0,
        "estimated_alloc_gb": 0.0,
        "estimated_alloc_kb_per_req": 0.0,
        "gc_pause_total_ms": 0.0,
        "min_gc_pause_ms": float('inf'),
        "max_gc_pause_ms": 0.0,
        "gc_count": 0,
    }

    if not jfr_file_path or not os.path.exists(jfr_file_path):
        for key in (
            "min_virtual_threads_pinned_duration_ms",
            "min_virtual_threads_parked_duration_ms",
            "min_jvm_cpu_load",
            "min_system_cpu_load",
            "heap_after_gc_min_mb",
            "min_gc_pause_ms",
        ):
            jfr_metrics[key] = 0.0
        return jfr_metrics

    try:
        command = ["jfr", "print", "--json", jfr_file_path]
        result = subprocess.run(command, capture_output=True, text=True, check=True)
        jfr_data = json.loads(result.stdout)

        events = jfr_data.get("recording", {}).get("events", [])

        cpu_loads_jvm = []
        cpu_loads_system = []
        heap_summary_by_gc = {}
        heaps_before_mb = []
        heaps_after_mb = []
        fallback_heap_mb = []
        fallback_committed_mb = []
        alloc_by_class = {}
        park_by_class = {}

        for event in events:
            event_name = event.get("type")
            values = event.get("values", {})

            # Virtual Thread Metrics
            if event_name == "jdk.VirtualThreadStart":
                jfr_metrics["virtual_threads_created"] += 1
            elif event_name == "jdk.VirtualThreadPinned":
                jfr_metrics["virtual_threads_pinned_count"] += 1
                duration_ms = _parse_duration_ms(values.get("duration", 0))
                if duration_ms >= 20.0:
                    jfr_metrics["virtual_threads_pinned_over_20ms"] += 1
                jfr_metrics["virtual_threads_pinned_duration_ms"] += duration_ms
                jfr_metrics["min_virtual_threads_pinned_duration_ms"] = min(jfr_metrics["min_virtual_threads_pinned_duration_ms"], duration_ms)
                jfr_metrics["max_virtual_threads_pinned_duration_ms"] = max(jfr_metrics["max_virtual_threads_pinned_duration_ms"], duration_ms)
            elif event_name == "jdk.ThreadPark":
                thread_type = (values.get("thread") or {}).get("type")
                if thread_type == "VIRTUAL":
                    jfr_metrics["virtual_threads_parked_count"] += 1
                    duration_ms = _parse_duration_ms(values.get("duration", 0))
                    jfr_metrics["virtual_threads_parked_duration_ms"] += duration_ms
                    jfr_metrics["min_virtual_threads_parked_duration_ms"] = min(jfr_metrics["min_virtual_threads_parked_duration_ms"], duration_ms)
                    jfr_metrics["max_virtual_threads_parked_duration_ms"] = max(jfr_metrics["max_virtual_threads_parked_duration_ms"], duration_ms)
                    parked_cls = ((values.get("parkedClass") or {}).get("name")) or "unknown"
                    entry = park_by_class.setdefault(parked_cls, [0, 0.0])
                    entry[0] += 1
                    entry[1] += duration_ms
            elif event_name in ("jdk.ObjectAllocationSample", "jdk.ObjectAllocationInNewTLAB"):
                jfr_metrics["allocation_sample_count"] += 1
                size_bytes = values.get("weight", values.get("tlabSize", 0)) or 0
                jfr_metrics["allocation_sampled_mb"] += size_bytes / (1024 * 1024)
                obj_cls = ((values.get("objectClass") or {}).get("name")) or "unknown"
                if "ThreadLocal" in obj_cls:
                    jfr_metrics["thread_local_samples"] += 1
                entry = alloc_by_class.setdefault(obj_cls, [0, 0])
                entry[0] += 1
                entry[1] += size_bytes

            # CPU Metrics (percentages)
            elif event_name == "jdk.CPULoad":
                jvm_load = (float(values.get("jvmUser", 0.0)) + float(values.get("jvmSystem", 0.0))) * 100.0
                system_load = float(values.get("machineTotal", 0.0)) * 100.0
                cpu_loads_jvm.append(jvm_load)
                cpu_loads_system.append(system_load)
                jfr_metrics["min_jvm_cpu_load"] = min(jfr_metrics["min_jvm_cpu_load"], jvm_load)
                jfr_metrics["max_jvm_cpu_load"] = max(jfr_metrics["max_jvm_cpu_load"], jvm_load)
                jfr_metrics["min_system_cpu_load"] = min(jfr_metrics["min_system_cpu_load"], system_load)
                jfr_metrics["max_system_cpu_load"] = max(jfr_metrics["max_system_cpu_load"], system_load)

            # Memory & Allocation Metrics (GCHeapSummary per GC cycle, with GCHeapMemoryUsage fallback)
            elif event_name == "jdk.GCHeapSummary":
                gc_id = values.get("gcId")
                when = values.get("when")
                heap_used_bytes = values.get("heapUsed", 0)
                committed_bytes = (values.get("heapSpace") or {}).get("committedSize", 0)
                if committed_bytes > 0:
                    jfr_metrics["heap_committed_max_mb"] = max(
                        jfr_metrics["heap_committed_max_mb"],
                        committed_bytes / (1024 * 1024),
                    )
                if gc_id is not None:
                    gc_entry = heap_summary_by_gc.setdefault(gc_id, {})
                    if when == "Before GC":
                        gc_entry["before"] = heap_used_bytes
                        heaps_before_mb.append(heap_used_bytes / (1024 * 1024))
                    elif when == "After GC":
                        gc_entry["after"] = heap_used_bytes
                        heaps_after_mb.append(heap_used_bytes / (1024 * 1024))
            elif event_name == "jdk.GCHeapMemoryUsage":
                fallback_heap_mb.append(values.get("used", 0) / (1024 * 1024))
                committed_bytes = values.get("committed", 0)
                if committed_bytes > 0:
                    fallback_committed_mb.append(committed_bytes / (1024 * 1024))

            # GC Metrics (using GCPhasePause for pause times)
            elif event_name == "jdk.GCPhasePause":
                gc_pause_duration_ms = _parse_duration_ms(values.get("duration", 0))
                jfr_metrics["gc_pause_total_ms"] += gc_pause_duration_ms
                jfr_metrics["min_gc_pause_ms"] = min(jfr_metrics["min_gc_pause_ms"], gc_pause_duration_ms)
                jfr_metrics["max_gc_pause_ms"] = max(jfr_metrics["max_gc_pause_ms"], gc_pause_duration_ms)
            elif event_name == "jdk.GarbageCollection":
                jfr_metrics["gc_count"] += 1

        if cpu_loads_jvm:
            jfr_metrics["jvm_cpu_load_avg"] = sum(cpu_loads_jvm) / len(cpu_loads_jvm)
        if cpu_loads_system:
            jfr_metrics["system_cpu_load_avg"] = sum(cpu_loads_system) / len(cpu_loads_system)

        if heaps_after_mb:
            jfr_metrics["heap_after_gc_avg_mb"] = sum(heaps_after_mb) / len(heaps_after_mb)
            jfr_metrics["heap_after_gc_min_mb"] = min(heaps_after_mb)
            jfr_metrics["heap_after_gc_max_mb"] = max(heaps_after_mb)
        elif fallback_heap_mb:
            jfr_metrics["heap_after_gc_avg_mb"] = sum(fallback_heap_mb) / len(fallback_heap_mb)
            jfr_metrics["heap_after_gc_min_mb"] = min(fallback_heap_mb)
            jfr_metrics["heap_after_gc_max_mb"] = max(fallback_heap_mb)
            if jfr_metrics["heap_committed_max_mb"] == 0.0 and fallback_committed_mb:
                jfr_metrics["heap_committed_max_mb"] = max(fallback_committed_mb)

        if heaps_before_mb:
            jfr_metrics["heap_before_gc_avg_mb"] = sum(heaps_before_mb) / len(heaps_before_mb)
            jfr_metrics["heap_before_gc_max_mb"] = max(heaps_before_mb)

        if heap_summary_by_gc:
            alloc_bytes = 0
            prev_after = 0
            for gc_id in sorted(heap_summary_by_gc):
                entry = heap_summary_by_gc[gc_id]
                before = entry.get("before", 0)
                after = entry.get("after", prev_after)
                if before > prev_after:
                    alloc_bytes += before - prev_after
                prev_after = after
            jfr_metrics["estimated_alloc_gb"] = alloc_bytes / (1024 ** 3)
            if total_requests > 0:
                jfr_metrics["estimated_alloc_kb_per_req"] = (alloc_bytes / total_requests) / 1024.0

        # Handle cases where min might still be inf if no events were found
        if jfr_metrics["min_jvm_cpu_load"] == float('inf'): jfr_metrics["min_jvm_cpu_load"] = 0.0
        if jfr_metrics["min_system_cpu_load"] == float('inf'): jfr_metrics["min_system_cpu_load"] = 0.0
        if jfr_metrics["heap_after_gc_min_mb"] == float('inf'): jfr_metrics["heap_after_gc_min_mb"] = 0.0
        if jfr_metrics["min_gc_pause_ms"] == float('inf'): jfr_metrics["min_gc_pause_ms"] = 0.0
        if jfr_metrics["min_virtual_threads_pinned_duration_ms"] == float('inf'): jfr_metrics["min_virtual_threads_pinned_duration_ms"] = 0.0
        if jfr_metrics["min_virtual_threads_parked_duration_ms"] == float('inf'): jfr_metrics["min_virtual_threads_parked_duration_ms"] = 0.0

        jfr_metrics["top_allocations"] = sorted(
            [(cls, stats[0], stats[1] / (1024 * 1024)) for cls, stats in alloc_by_class.items()],
            key=lambda x: x[2],
            reverse=True,
        )[:5]
        jfr_metrics["top_parking_hotspots"] = sorted(
            [(cls, stats[0], stats[1]) for cls, stats in park_by_class.items()],
            key=lambda x: x[2],
            reverse=True,
        )[:5]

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

    audit_html = ""
    audit_json_path = os.path.join(output_dir, "audit-summary.json")
    if os.path.exists(audit_json_path):
        with open(audit_json_path, "r", encoding="utf-8") as af:
            audit_data = json.load(af)
        audit_html = (
            f"<div class='summary'><strong>Kestrel Performance Score:</strong> "
            f"{audit_data.get('totalScore', 0.0)} / 100.0 "
            f"(Guardrails: {'PASS' if audit_data.get('passed') else 'FAIL'})</div>"
        )

    alloc_rows = "".join(
        f"<tr><td>{cls}</td><td>{cnt}</td><td>{mb:.2f} MB</td></tr>"
        for cls, cnt, mb in jfr_metrics["top_allocations"]
    ) or "<tr><td colspan='3'>No allocation samples recorded</td></tr>"

    park_rows = "".join(
        f"<tr><td>{cls}</td><td>{cnt}</td><td>{dur:.2f} ms</td></tr>"
        for cls, cnt, dur in jfr_metrics["top_parking_hotspots"]
    ) or "<tr><td colspan='3'>No virtual-thread parking hotspots recorded</td></tr>"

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
        {audit_html}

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
            <tr><td>Virtual Threads Pinned (>= 20ms)</td><td>{jfr_metrics["virtual_threads_pinned_over_20ms"]}</td></tr>
            <tr><td>Allocation Samples</td><td>{jfr_metrics["allocation_sample_count"]}</td></tr>
            <tr><td>Sampled Allocations (MB)</td><td>{jfr_metrics["allocation_sampled_mb"]:.2f}</td></tr>
            <tr><td>ThreadLocal Allocation Samples</td><td>{jfr_metrics["thread_local_samples"]}</td></tr>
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
            <tr><td>Live Heap After GC (Avg MB)</td><td>{jfr_metrics["heap_after_gc_avg_mb"]:.4f}</td></tr>
            <tr><td>Live Heap After GC (Min MB)</td><td>{jfr_metrics["heap_after_gc_min_mb"]:.4f}</td></tr>
            <tr><td>Live Heap After GC (Max MB)</td><td>{jfr_metrics["heap_after_gc_max_mb"]:.4f}</td></tr>
            <tr><td>Heap Before GC (Avg MB)</td><td>{jfr_metrics["heap_before_gc_avg_mb"]:.4f}</td></tr>
            <tr><td>Heap Before GC (Max MB)</td><td>{jfr_metrics["heap_before_gc_max_mb"]:.4f}</td></tr>
            <tr><td>Heap Committed (Max MB)</td><td>{jfr_metrics["heap_committed_max_mb"]:.4f}</td></tr>
            <tr><td>Estimated Total Allocated (GB)</td><td>{jfr_metrics["estimated_alloc_gb"]:.4f}</td></tr>
            <tr><td>Estimated Allocation per Request (KB)</td><td>{jfr_metrics["estimated_alloc_kb_per_req"]:.4f}</td></tr>
            <tr><td>GC Count</td><td>{jfr_metrics["gc_count"]}</td></tr>
            <tr><td>GC Pause Total (ms)</td><td>{jfr_metrics["gc_pause_total_ms"]:.4f}</td></tr>
            <tr><td>GC Pause (Min ms)</td><td>{jfr_metrics["min_gc_pause_ms"]:.4f}</td></tr>
            <tr><td>GC Pause (Max ms)</td><td>{jfr_metrics["max_gc_pause_ms"]:.4f}</td></tr>
        </table>

        <h2>Top Allocation Hotspots</h2>
        <table>
            <tr><th>Class</th><th>Samples</th><th>Sampled Volume</th></tr>
            {alloc_rows}
        </table>

        <h2>Virtual Thread Parking Hotspots</h2>
        <table>
            <tr><th>Parked Class</th><th>Parks</th><th>Total Duration</th></tr>
            {park_rows}
        </table>

        <h2>Artifacts</h2>
        <ul>
            <li><a href="{os.path.relpath(gatling_html_report_path, output_dir)}" target="_blank">Full Gatling HTML Report</a></li>
            <li><a href="{os.path.relpath(jfr_file_path, output_dir) if jfr_file_path else 'kestrel-jfr-recording.jfr'}" target="_blank">JFR Recording (for analysis with JDK Mission Control)</a></li>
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
        print("Usage: python3 report-analyzer.py <output_directory> <gatling_console_output_log> [jfr_file_path]")
        sys.exit(1)

    output_dir = sys.argv[1]
    gatling_console_output_log = sys.argv[2]
    gatling_results_dir = os.path.join(output_dir, "gatling")
    jfr_file_path = sys.argv[3] if len(sys.argv) >= 4 else os.path.join(output_dir, "kestrel-jfr-recording.jfr")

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

    jfr_metrics = extract_jfr_metrics(jfr_file_path, total_requests=gatling_stats["total_requests"])

    generate_html_report(output_dir, gatling_stats, jfr_file_path, gatling_html_report_index, jfr_metrics)

if __name__ == "__main__":
    main()
