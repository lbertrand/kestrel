package io.kestrel.concurrency;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import io.kestrel.TraceContext;

/** Captures Java 25 {@link ScopedValue} bindings from the caller for child virtual threads. */
final class ScopedBindings {

  private final List<Binding<?>> bindings = new ArrayList<>();

  ScopedBindings() {
    capture(TraceContext.CURRENT);
  }

  <V> void capture(ScopedValue<V> key) {
    Objects.requireNonNull(key, "scopedValue must not be null");
    if (key.isBound()) {
      bindings.add(new Binding<>(key, key.get()));
    }
  }

  void runInScope(Runnable action) {
    if (bindings.isEmpty()) {
      action.run();
      return;
    }
    ScopedValue.Carrier carrier = firstBinding(bindings.getFirst());
    for (int i = 1; i < bindings.size(); i++) {
      carrier = appendBinding(carrier, bindings.get(i));
    }
    carrier.run(action);
  }

  private static <V> ScopedValue.Carrier firstBinding(Binding<V> binding) {
    return ScopedValue.where(binding.key(), binding.value());
  }

  private static <V> ScopedValue.Carrier appendBinding(
      ScopedValue.Carrier carrier, Binding<V> binding) {
    return carrier.where(binding.key(), binding.value());
  }

  private record Binding<V>(ScopedValue<V> key, V value) {}
}
