package io.kestrel.jdbc;

import java.util.Objects;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;

/**
 * Java 25 {@link ScopedValue}-backed ambient transaction context supporting nested transactions
 * across multiple {@link Database} instances without {@link ThreadLocal} leakage.
 */
final class TransactionContext {

  private static final ScopedValue<ActiveTx> CURRENT = ScopedValue.newInstance();

  private TransactionContext() {}

  static @Nullable ActiveTx currentFor(Database owner) {
    if (!CURRENT.isBound()) {
      return null;
    }
    ActiveTx node = CURRENT.get();
    while (node != null) {
      if (Objects.equals(node.owner(), owner)) {
        return node;
      }
      node = node.parent();
    }
    return null;
  }

  static <T> T runBound(
      Database owner, JdbcTransaction transaction, boolean readOnly, Supplier<T> action) {
    ActiveTx parent = CURRENT.isBound() ? CURRENT.get() : null;
    ActiveTx active = new ActiveTx(owner, transaction, readOnly, parent);
    return ScopedValue.where(CURRENT, active).call(action::get);
  }

  record ActiveTx(
      Database owner, JdbcTransaction transaction, boolean readOnly, @Nullable ActiveTx parent) {}
}
