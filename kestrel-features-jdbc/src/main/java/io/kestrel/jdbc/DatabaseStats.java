package io.kestrel.jdbc;

/**
 * Snapshot of connection pool utilization metrics.
 *
 * @param activeConnections Number of connections currently leased to callers.
 * @param idleConnections Number of idle connections ready in the pool.
 * @param totalConnections Total managed connections in the pool.
 * @param threadsAwaitingConnection Number of threads currently waiting for a connection.
 */
public record DatabaseStats(
    int activeConnections,
    int idleConnections,
    int totalConnections,
    int threadsAwaitingConnection) {}
