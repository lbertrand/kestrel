package io.kestrel;

public final class Defaults {

  private Defaults() {
    // Prevent instantiation
  }

  // Default server configuration values
  public static final int DEFAULT_PORT = 8080;
  public static final String DEFAULT_HOST = "localhost";
  public static final long DEFAULT_SHUTDOWN_TIMEOUT_SECONDS = 10;

  // Configuration keys for server properties
  public static final String PROFILE_KEY = "kestrel.profile";
  public static final String SERVER_PORT_KEY = "server.port";
  public static final String SERVER_HOST_KEY = "server.host";
  public static final String SERVER_SHUTDOWN_TIMEOUT_KEY = "server.shutdown-timeout-seconds";
}
