package io.kestrel.concurrency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import io.kestrel.TraceContext;

import org.junit.jupiter.api.Test;

class TaskScopeTest {

  private static final ScopedValue<String> TENANT = ScopedValue.newInstance();

  @Test
  void allTwoThreeAndFourExecuteConcurrentlyAndReturnTypedTuples() {
    var t2 = TaskScope.all(() -> "a", () -> 42);
    assertThat(t2.first()).isEqualTo("a");
    assertThat(t2.second()).isEqualTo(42);

    var t3 = TaskScope.all(Duration.ofSeconds(2), () -> "x", () -> "y", () -> "z");
    assertThat(t3.first()).isEqualTo("x");
    assertThat(t3.second()).isEqualTo("y");
    assertThat(t3.third()).isEqualTo("z");

    var t3NoTimeout = TaskScope.all(() -> 10, () -> 20, () -> 30);
    assertThat(t3NoTimeout.first()).isEqualTo(10);
    assertThat(t3NoTimeout.second()).isEqualTo(20);
    assertThat(t3NoTimeout.third()).isEqualTo(30);

    var t4 = TaskScope.all(() -> 1, () -> 2, () -> 3, () -> 4);
    assertThat(t4.first()).isEqualTo(1);
    assertThat(t4.second()).isEqualTo(2);
    assertThat(t4.third()).isEqualTo(3);
    assertThat(t4.fourth()).isEqualTo(4);
  }

  @Test
  void allFailFastCancelsSiblingAndPropagatesRuntimeException() throws InterruptedException {
    CountDownLatch siblingStarted = new CountDownLatch(1);
    CountDownLatch siblingInterrupted = new CountDownLatch(1);

    assertThatThrownBy(
            () ->
                TaskScope.all(
                    () -> {
                      siblingStarted.await();
                      throw new IllegalStateException("boom");
                    },
                    () -> {
                      siblingStarted.countDown();
                      try {
                        Thread.sleep(Duration.ofSeconds(10));
                        return "unreachable";
                      } catch (InterruptedException e) {
                        siblingInterrupted.countDown();
                        throw e;
                      }
                    }))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("boom");

    assertThat(siblingInterrupted.await(2, TimeUnit.SECONDS)).isTrue();
  }

  @Test
  void allWrapsCheckedExceptionInScopeExceptionAndThrowsOnTimeout() {
    assertThatThrownBy(
            () ->
                TaskScope.all(
                    () -> "ok",
                    () -> {
                      throw new Exception("checked failure");
                    }))
        .isInstanceOf(ScopeException.class)
        .hasCauseInstanceOf(Exception.class);

    assertThatThrownBy(
            () ->
                TaskScope.all(
                    Duration.ofMillis(40),
                    () -> {
                      Thread.sleep(Duration.ofSeconds(5));
                      return "slow1";
                    },
                    () -> {
                      Thread.sleep(Duration.ofSeconds(5));
                      return "slow2";
                    }))
        .isInstanceOf(ScopeTimeoutException.class)
        .satisfies(
            ex ->
                assertThat(((ScopeTimeoutException) ex).timeout())
                    .isEqualTo(Duration.ofMillis(40)));
  }

  @Test
  void raceReturnsFirstSuccessAndCancelsLosers() throws InterruptedException {
    CountDownLatch loserStarted = new CountDownLatch(1);
    CountDownLatch loserCancelled = new CountDownLatch(1);

    String winner =
        TaskScope.race(
            Duration.ofSeconds(2),
            List.of(
                () -> {
                  loserStarted.countDown();
                  try {
                    Thread.sleep(Duration.ofSeconds(10));
                    return "slow";
                  } catch (InterruptedException e) {
                    loserCancelled.countDown();
                    throw e;
                  }
                },
                () -> {
                  loserStarted.await();
                  return "fast";
                }));

    assertThat(winner).isEqualTo("fast");
    assertThat(loserCancelled.await(2, TimeUnit.SECONDS)).isTrue();
    String onlyWinner = TaskScope.race(List.of(() -> "only"));
    assertThat(onlyWinner).isEqualTo("only");
  }

  @Test
  void raceAllFailedAggregatesSuppressedExceptions() {
    assertThatThrownBy(
            () ->
                TaskScope.race(
                    List.of(
                        () -> {
                          throw new IllegalArgumentException("err1");
                        },
                        () -> {
                          throw new IllegalStateException("err2");
                        })))
        .isInstanceOf(ScopeException.class)
        .hasMessageContaining("All subtasks in race failed")
        .satisfies(ex -> assertThat(ex.getSuppressed()).hasSize(2));

    assertThatThrownBy(() -> TaskScope.race(List.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void mapAllPreservesOrderAndRespectsConcurrencyLimit() {
    AtomicInteger active = new AtomicInteger();
    AtomicInteger peak = new AtomicInteger();

    List<Integer> inputs = List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
    List<Integer> outputs =
        TaskScope.mapAll(
            inputs,
            3,
            Duration.ofSeconds(5),
            item -> {
              int current = active.incrementAndGet();
              peak.accumulateAndGet(current, Math::max);
              try {
                Thread.sleep(15);
                return item * 10;
              } finally {
                active.decrementAndGet();
              }
            });

    assertThat(outputs).containsExactly(10, 20, 30, 40, 50, 60, 70, 80, 90, 100);
    assertThat(peak.get()).isLessThanOrEqualTo(3);
    assertThat(TaskScope.mapAll(List.of(1, 2, 3), 2, x -> x + 1)).containsExactly(2, 3, 4);
    assertThat(TaskScope.mapAll(List.of(), 2, x -> x)).isEmpty();
    assertThatThrownBy(() -> TaskScope.mapAll(List.of(1), 0, x -> x))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void explicitScopePropagatesTraceContextAndCustomScopedValues() {
    TraceContext parentTrace = TraceContext.create();

    ScopedValue.where(TraceContext.CURRENT, parentTrace)
        .where(TENANT, "acme-corp")
        .run(
            () -> {
              try (var scope = TaskScope.allOrFail().inherit(TENANT)) {
                Subtask<String> traceTask =
                    scope.fork(
                        () -> {
                          assertThat(Thread.currentThread().isVirtual()).isTrue();
                          return TraceContext.currentTraceId();
                        });
                Subtask<String> tenantTask = scope.fork(() -> TENANT.get());
                scope.join();

                assertThat(traceTask.state()).isEqualTo(Subtask.State.SUCCESS);
                assertThat(traceTask.exception()).isEmpty();
                assertThat(traceTask.get()).isEqualTo(parentTrace.traceId());
                assertThat(tenantTask.get()).isEqualTo("acme-corp");
              }
            });
  }

  @Test
  void explicitScopeLifecycleGuardsAndUnjoinedCloseCancellation() throws InterruptedException {
    CountDownLatch started = new CountDownLatch(1);
    CountDownLatch cancelled = new CountDownLatch(1);

    try (var scope = TaskScope.allOrFail()) {
      Subtask<String> pending =
          scope.fork(
              () -> {
                started.countDown();
                try {
                  Thread.sleep(Duration.ofSeconds(10));
                  return "done";
                } catch (InterruptedException e) {
                  cancelled.countDown();
                  throw e;
                }
              });
      assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
      assertThat(pending.state()).isEqualTo(Subtask.State.RUNNING);
      assertThatThrownBy(pending::get).isInstanceOf(IllegalStateException.class);
      assertThatThrownBy(() -> scope.inherit(TENANT)).isInstanceOf(IllegalStateException.class);
    }
    assertThat(cancelled.await(2, TimeUnit.SECONDS)).isTrue();

    try (var scope = TaskScope.allOrFail()) {
      Subtask<String> ok = scope.fork(() -> "ok");
      scope.join();
      assertThat(ok.get()).isEqualTo("ok");
      assertThatThrownBy(() -> scope.fork(() -> "late")).isInstanceOf(IllegalStateException.class);
    }

    var closedScope = TaskScope.allOrFail();
    closedScope.close();
    closedScope.close(); // idempotent
    assertThatThrownBy(() -> closedScope.inherit(TENANT)).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> closedScope.fork(() -> "x")).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(closedScope::join).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void joinInterruptionCancelsSubtasksAndPreservesInterruptFlag() throws InterruptedException {
    CountDownLatch started = new CountDownLatch(1);
    CountDownLatch cancelled = new CountDownLatch(1);
    AtomicBoolean callerInterrupted = new AtomicBoolean();
    AtomicBoolean threwScopeException = new AtomicBoolean();

    Thread waiter =
        Thread.ofVirtual()
            .start(
                () -> {
                  try (var scope = TaskScope.allOrFail()) {
                    scope.fork(
                        () -> {
                          started.countDown();
                          try {
                            Thread.sleep(Duration.ofSeconds(10));
                            return "done";
                          } catch (InterruptedException e) {
                            cancelled.countDown();
                            throw e;
                          }
                        });
                    scope.join();
                  } catch (ScopeException e) {
                    threwScopeException.set(true);
                    callerInterrupted.set(Thread.currentThread().isInterrupted());
                  }
                });

    assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
    waiter.interrupt();
    waiter.join(2000);
    assertThat(threwScopeException).isTrue();
    assertThat(callerInterrupted).isTrue();
    assertThat(cancelled.await(2, TimeUnit.SECONDS)).isTrue();
  }

  @Test
  void invalidTimeoutRejected() {
    assertThatThrownBy(() -> TaskScope.allOrFail(Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> TaskScope.firstSuccess(Duration.ofMillis(-1)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void subtaskExceptionAndCancelledGetters() {
    try (var scope = TaskScope.firstSuccess()) {
      Subtask<String> fast = scope.fork(() -> "fast");
      Subtask<String> slow =
          scope.fork(
              () -> {
                Thread.sleep(Duration.ofSeconds(5));
                return "slow";
              });
      scope.join();
      assertThat(fast.get()).isEqualTo("fast");
      assertThat(slow.state()).isNotEqualTo(Subtask.State.SUCCESS);
      assertThatThrownBy(slow::get).isInstanceOf(ScopeException.class);
    }

    AtomicBoolean ran = new AtomicBoolean();
    try (var scope = TaskScope.allOrFail()) {
      Subtask<String> failed =
          scope.fork(
              () -> {
                ran.set(true);
                throw new Exception("checked");
              });
      assertThatThrownBy(scope::join).isInstanceOf(ScopeException.class);
      assertThat(ran).isTrue();
      assertThat(failed.state()).isEqualTo(Subtask.State.FAILED);
      assertThat(failed.exception()).isPresent();
      assertThatThrownBy(failed::get).isInstanceOf(ScopeException.class);
    }
  }

  @Test
  void closeAndTimeoutGuaranteeThreadsExitBeforeReturningAndIgnorePostCancelReturn()
      throws InterruptedException {
    CountDownLatch started = new CountDownLatch(1);
    AtomicBoolean exited = new AtomicBoolean();
    try (var scope = TaskScope.allOrFail()) {
      scope.fork(
          () -> {
            started.countDown();
            try {
              Thread.sleep(Duration.ofSeconds(10));
            } catch (InterruptedException ignored) {
              Thread.sleep(30);
              exited.set(true);
            }
            return "cleaned";
          });
      assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
    }
    assertThat(exited).isTrue();

    CountDownLatch timeoutCancelled = new CountDownLatch(1);
    assertThatThrownBy(
            () ->
                TaskScope.all(
                    Duration.ofMillis(30),
                    () -> {
                      try {
                        Thread.sleep(Duration.ofSeconds(5));
                        return "late";
                      } catch (InterruptedException e) {
                        timeoutCancelled.countDown();
                        throw e;
                      }
                    },
                    () -> "fast"))
        .isInstanceOf(ScopeTimeoutException.class);
    assertThat(timeoutCancelled.await(2, TimeUnit.SECONDS)).isTrue();

    CountDownLatch failed = new CountDownLatch(1);
    try (var scope = TaskScope.allOrFail()) {
      scope.fork(
          () -> {
            failed.countDown();
            throw new IllegalStateException("boom");
          });
      assertThat(failed.await(2, TimeUnit.SECONDS)).isTrue();
      Thread.sleep(20);
      Subtask<String> skipped = scope.fork(() -> "never");
      assertThat(skipped.state()).isEqualTo(Subtask.State.CANCELLED);
      assertThatThrownBy(scope::join).isInstanceOf(IllegalStateException.class);
    }
  }
}
