package io.kestrel.testing;

import io.kestrel.Kestrel;

/** A provider for Kestrel applications to be used in tests. */
public interface KestrelAppProvider {

  /**
   * Creates a new Kestrel application instance.
   *
   * @return A new Kestrel application instance.
   */
  Kestrel createApp();
}
