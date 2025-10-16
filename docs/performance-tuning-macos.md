# macOS Performance Tuning for Kestrel Performance Tests

When running high-concurrency performance tests for Kestrel applications on macOS (Darwin), you might encounter `java.net.BindException: Can't assign requested address` errors. This typically indicates that the operating system is running out of available ephemeral ports for outgoing connections, or that TCP connections are remaining in a `TIME_WAIT` state for too long, preventing port reuse.

To alleviate these issues and allow for more robust client-side load generation, you can apply the following operating system-level tunings. Please be aware that modifying system `sysctl` settings should be done with caution, and changes are often temporary for the current session unless made persistent.

## Ephemeral Port Range

The operating system has a limited range of ephemeral ports it can use for outgoing connections. Increasing this range provides more ports for the load generator (Gatling) to use.

**Problem:** Default range might be too small for high-concurrency tests.
**Solution:** Increase the `net.inet.ip.portrange.first` value to expand the available port range.

**Command:**
```bash
sudo sysctl -w net.inet.ip.portrange.first=1024 net.inet.ip.portrange.last=65535
```

*   **Explanation:** This command sets the starting port for the ephemeral port range to `1024` and the ending port to `65535`. This provides a much larger pool of ports for outgoing connections.
*   **Verification:** You can check the current range with `sysctl net.inet.ip.portrange.first` and `sysctl net.inet.ip.portrange.last`.
*   **Persistence:** These changes are typically temporary for the current boot session. For persistent changes, you would need to add these lines to a `sysctl` configuration file (e.g., `/etc/sysctl.conf` or a custom `.conf` file in `/etc/sysctl.d/`, depending on your macOS version and setup).

## TCP `FIN_WAIT_2` Timeout

When a TCP connection closes, it enters various states, including `FIN_WAIT_2`, and eventually `TIME_WAIT`. Ports remaining in these states for too long can prevent their reuse, leading to exhaustion. Reducing the `FIN_WAIT_2` timeout can help free up ports faster.

**Problem:** Ports are stuck in `FIN_WAIT_2` state, delaying reuse.
**Solution:** Decrease the `net.inet.tcp.fin_timeout` value.

**Command:**
```bash
sudo sysctl -w net.inet.tcp.fin_timeout=1000
```

*   **Explanation:** This command reduces the `FIN_WAIT_2` timeout to `1000` milliseconds (1 second). The default is often `60000` ms (60 seconds).
*   **Verification:** Check the current value with `sysctl net.inet.tcp.fin_timeout`.
*   **Caution:** Reducing TCP timeouts too aggressively can potentially lead to network instability in certain environments. For load testing, a reduced value is generally acceptable, but understand the trade-offs.
*   **Persistence:** Similar to `portrange`, this change is temporary unless added to a `sysctl` configuration file.

## File Descriptor Limits

Each open network connection consumes a file descriptor. High-concurrency tests can quickly exhaust the default per-process file descriptor limits.

**Problem:** Default per-process file descriptor limit is too low.
**Solution:** Increase the soft limit for file descriptors.

**Command (for current shell session):**
```bash
ulimit -n 65535
```

*   **Explanation:** This command sets the soft limit for the number of open file descriptors to `65535` for the current shell session.
*   **Verification:** Check the current soft limit with `ulimit -n`.
*   **Persistence:** For persistent changes across shell sessions or system-wide, you would typically modify system-wide configuration files like `/etc/security/limits.conf` (on Linux) or use `launchctl` configurations (on macOS). For development and testing, setting it in the terminal session where you run your performance tests is often sufficient.

By applying these tunings, you should observe a significant reduction or elimination of `j.n.BindException` errors during high-concurrency performance testing on macOS.
