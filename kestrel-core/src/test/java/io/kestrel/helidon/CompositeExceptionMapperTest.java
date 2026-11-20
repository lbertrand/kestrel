package io.kestrel.helidon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.kestrel.ExceptionHandler;
import io.kestrel.ExceptionMapper;
import io.kestrel.KestrelRequest;
import io.kestrel.KestrelResponse;

import org.junit.jupiter.api.Test;

class CompositeExceptionMapperTest {

  private final KestrelRequest req = mock(KestrelRequest.class);
  private final KestrelResponse res = mock(KestrelResponse.class);

  @Test
  void shouldPrioritizeSubclassOverSuperclassRegardlessOfRegistrationOrder() {
    List<String> invoked = new ArrayList<>();
    Map<Class<? extends Throwable>, ExceptionHandler<? extends Throwable>> handlers =
        new LinkedHashMap<>();
    handlers.put(RuntimeException.class, (ex, r, s) -> invoked.add("runtime:" + ex.getMessage()));
    handlers.put(
        IllegalArgumentException.class, (ex, r, s) -> invoked.add("illegal:" + ex.getMessage()));
    handlers.put(
        NumberFormatException.class, (ex, r, s) -> invoked.add("number:" + ex.getMessage()));

    var mapper = new CompositeExceptionMapper(List.of(), handlers);

    assertThat(mapper.handle(new NumberFormatException("bad-int"), req, res)).isTrue();
    assertThat(mapper.handle(new IllegalArgumentException("bad-arg"), req, res)).isTrue();
    assertThat(mapper.handle(new IllegalStateException("bad-state"), req, res)).isTrue();

    assertThat(invoked).containsExactly("number:bad-int", "illegal:bad-arg", "runtime:bad-state");
  }

  @Test
  void shouldTryCustomMappersInOrderBeforeTypedHandlers() {
    List<String> order = new ArrayList<>();
    ExceptionMapper first =
        (t, r, s) -> {
          order.add("first");
          return false;
        };
    ExceptionMapper second =
        (t, r, s) -> {
          order.add("second");
          return t instanceof IllegalStateException;
        };
    Map<Class<? extends Throwable>, ExceptionHandler<? extends Throwable>> handlers =
        Map.of(IllegalStateException.class, (ex, r, s) -> order.add("typed"));

    var mapper = new CompositeExceptionMapper(List.of(first, second), handlers);

    assertThat(mapper.handle(new IllegalStateException("boom"), req, res)).isTrue();
    assertThat(order).containsExactly("first", "second");

    order.clear();
    assertThat(mapper.handle(new IllegalArgumentException("other"), req, res)).isFalse();
    assertThat(order).containsExactly("first", "second");
  }

  @Test
  void shouldReturnFalseWhenThrowableIsNullOrUnmatched() {
    var mapper =
        new CompositeExceptionMapper(
            List.of(), Map.of(IllegalArgumentException.class, (ex, r, s) -> {}));

    assertThat(mapper.handle(null, req, res)).isFalse();
    assertThat(mapper.handle(new UnsupportedOperationException("nope"), req, res)).isFalse();
  }
}
