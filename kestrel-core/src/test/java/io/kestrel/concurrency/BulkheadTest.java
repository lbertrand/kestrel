package io.kestrel.concurrency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import io.kestrel.ProblemDetailMapper;
import io.kestrel.TestKestrelFakes;

import org.junit.jupiter.api.Test;

class BulkheadTest {

  @Test
  void validatesFactoryArguments() {
    assertThatThrownBy(() -> Bulkhead.of(" ", 2)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Bulkhead.of("ok", 0)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Bulkhead.of("ok", 1, Duration.ofMillis(-1)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void enforcesConcurrencyLimitAndReleasesOnException() throws Exception {
    Bulkhead bulkhead = Bulkhead.of("db-pool", 1);
    assertThat(bulkhead.name()).isEqualTo("db-pool");
    assertThat(bulkhead.maxConcurrent()).isEqualTo(1);
    assertThat(bulkhead.maxWait()).isEqualTo(Duration.ZERO);
    assertThat(bulkhead.availablePermits()).isEqualTo(1);
    assertThat(bulkhead.activeCount()).isZero();

    CountDownLatch entered = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    Thread holder =
        Thread.ofVirtual()
            .start(
                () ->
                    bulkhead.executeVoid(
                        () -> {
                          entered.countDown();
                          try {
                            release.await(5, TimeUnit.SECONDS);
                          } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                          }
                        }));

    assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
    assertThat(bulkhead.activeCount()).isEqualTo(1);
    assertThat(bulkhead.availablePermits()).isZero();

    assertThatThrownBy(() -> bulkhead.execute(() -> "rejected"))
        .isInstanceOf(BulkheadFullException.class)
        .satisfies(
            ex -> {
              BulkheadFullException bfe = (BulkheadFullException) ex;
              assertThat(bfe.bulkheadName()).isEqualTo("db-pool");
              assertThat(bfe.maxConcurrent()).isEqualTo(1);
            });
    assertThat(bulkhead.rejectedCount()).isEqualTo(1L);

    release.countDown();
    holder.join(5000);
    assertThat(bulkhead.activeCount()).isZero();
    assertThat(bulkhead.availablePermits()).isEqualTo(1);

    // Releases permit on runtime and checked exceptions
    assertThatThrownBy(
            () ->
                bulkhead.execute(
                    () -> {
                      throw new IllegalStateException("boom");
                    }))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(
            () ->
                bulkhead.execute(
                    () -> {
                      throw new Exception("checked");
                    }))
        .isInstanceOf(RuntimeException.class)
        .hasMessageContaining("checked");
    assertThat(bulkhead.availablePermits()).isEqualTo(1);
    assertThat(bulkhead.execute(() -> "ok")).isEqualTo("ok");
  }

  @Test
  void supportsBoundedWaitAndTimeout() throws Exception {
    Bulkhead bulkhead = Bulkhead.of("waiter", 1, Duration.ofMillis(120));
    CountDownLatch entered = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    Thread holder =
        Thread.ofVirtual()
            .start(
                () ->
                    bulkhead.executeVoid(
                        () -> {
                          entered.countDown();
                          try {
                            release.await(5, TimeUnit.SECONDS);
                          } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                          }
                        }));
    assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();

    // Waiter times out while permit is held
    assertThatThrownBy(() -> bulkhead.executeVoid(() -> {}))
        .isInstanceOf(BulkheadFullException.class);

    // Waiter succeeds when permit is released before maxWait
    AtomicBoolean ran = new AtomicBoolean();
    Thread.ofVirtual()
        .start(
            () -> {
              try {
                Thread.sleep(25);
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              }
              release.countDown();
            });
    bulkhead.executeVoid(() -> ran.set(true));
    assertThat(ran.get()).isTrue();
    holder.join(5000);
  }

  @Test
  void problemDetailMapperMapsBulkheadFullTo503() {
    ProblemDetailMapper mapper = ProblemDetailMapper.defaults();
    var req = new TestKestrelFakes.FakeRequest();
    var res = new TestKestrelFakes.FakeResponse();
    boolean handled = mapper.handle(new BulkheadFullException("api", 4), req, res);
    assertThat(handled).isTrue();
    assertThat(res.statusCode()).isEqualTo(503);
    assertThat(res.outputStream().toString()).contains("Service Unavailable");
  }

  @Test
  void interruptedWaitThrowsScopeExceptionWithoutCountingRejection() throws Exception {
    Bulkhead bulkhead = Bulkhead.of("interrupt-test", 1, Duration.ofSeconds(5));
    CountDownLatch held = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    Thread holder =
        Thread.ofVirtual()
            .start(
                () ->
                    bulkhead.executeVoid(
                        () -> {
                          held.countDown();
                          try {
                            release.await();
                          } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                          }
                        }));
    held.await();

    Thread.currentThread().interrupt();
    try {
      assertThatThrownBy(() -> bulkhead.executeVoid(() -> {}))
          .isInstanceOf(ScopeException.class)
          .hasMessageContaining("Interrupted");
      assertThat(Thread.currentThread().isInterrupted()).isTrue();
      assertThat(bulkhead.rejectedCount()).isZero();
    } finally {
      Thread.interrupted();
      release.countDown();
      holder.join(5000);
    }
  }
}
