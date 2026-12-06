package io.kestrel.concurrency;

import java.util.Objects;

import io.kestrel.TraceContext;

import org.jspecify.annotations.Nullable;

/** Captures Java 25 {@link ScopedValue} bindings from the caller for child virtual threads. */
final class ScopedBindings {

  private ScopedValue.@Nullable Carrier carrier;

  ScopedBindings() {
    capture(TraceContext.CURRENT);
  }

  <V> void capture(ScopedValue<V> key) {
    Objects.requireNonNull(key, "scopedValue must not be null");
    if (key.isBound()) {
      V value = key.get();
      this.carrier =
          this.carrier == null ? ScopedValue.where(key, value) : this.carrier.where(key, value);
    }
  }

  void runInScope(Runnable action) {
    if (carrier == null) {
      action.run();
      return;
    }
    carrier.run(action);
  }
}
