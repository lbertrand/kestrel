package io.kestrel.example;

import io.kestrel.Kestrel;
import io.kestrel.testing.KestrelAppProvider;

/** A manual provider for the standard, reflection-based ExampleApp. */
public class ExampleAppProvider implements KestrelAppProvider {
  @Override
  public Kestrel createApp() {
    return ExampleApp.app();
  }
}
