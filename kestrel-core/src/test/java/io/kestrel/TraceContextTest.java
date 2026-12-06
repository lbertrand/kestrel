package io.kestrel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.locks.LockSupport;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class TraceContextTest {

  @Test
  void createGeneratesValidW3cIdsAndUnboundReturnsNone() {
    assertThat(TraceContext.current()).isEmpty();
    assertThat(TraceContext.currentTraceId()).isEqualTo(TraceContext.NONE);

    TraceContext ctx = TraceContext.create();
    assertThat(ctx.traceId()).matches("[0-9a-f]{32}").isNotEqualTo("0".repeat(32));
    assertThat(ctx.spanId()).matches("[0-9a-f]{16}").isNotEqualTo("0".repeat(16));
    assertThat(ctx.parentSpanId()).isNull();
    assertThat(ctx.toTraceparent()).isEqualTo("00-" + ctx.traceId() + "-" + ctx.spanId() + "-01");
    assertThat(ctx.toLogContext())
        .containsExactlyInAnyOrderEntriesOf(
            Map.of("traceId", ctx.traceId(), "spanId", ctx.spanId()));
  }

  @Test
  void fromTraceparentParsesValidHeaderAndRejectsMalformedOnes() {
    String traceId = "4bf92f3577b34da6a3ce929d0e0e4736";
    String parentId = "00f067aa0ba902b7";
    TraceContext parsed =
        TraceContext.fromTraceparent("  00-" + traceId + "-" + parentId + "-01  ").orElseThrow();

    assertThat(parsed.traceId()).isEqualTo(traceId);
    assertThat(parsed.parentSpanId()).isEqualTo(parentId);
    assertThat(parsed.spanId()).matches("[0-9a-f]{16}").isNotEqualTo(parentId);
    assertThat(parsed.toLogContext())
        .containsEntry("traceId", traceId)
        .containsEntry("spanId", parsed.spanId())
        .containsEntry("parentSpanId", parentId);

    assertThat(TraceContext.fromTraceparent(null)).isEmpty();
    assertThat(TraceContext.fromTraceparent("   ")).isEmpty();
    assertThat(TraceContext.fromTraceparent("00-abc")).isEmpty();
    assertThat(TraceContext.fromTraceparent("ff-" + traceId + "-" + parentId + "-01")).isEmpty();
    assertThat(TraceContext.fromTraceparent("00-" + "0".repeat(32) + "-" + parentId + "-01"))
        .isEmpty();
    assertThat(TraceContext.fromTraceparent("00-" + traceId + "-" + "0".repeat(16) + "-01"))
        .isEmpty();
    assertThat(TraceContext.fromTraceparent("00-" + "z".repeat(32) + "-" + parentId + "-01"))
        .isEmpty();
    assertThat(TraceContext.fromTraceparent("00-" + traceId + "-" + parentId + "-0z")).isEmpty();
    assertThat(TraceContext.fromTraceparent("0g-" + traceId + "-" + parentId + "-01")).isEmpty();
  }

  @Test
  void fromTraceIdHandlesBlankAndValidHeaders() {
    assertThat(TraceContext.fromTraceId(null)).isEmpty();
    assertThat(TraceContext.fromTraceId("   ")).isEmpty();

    TraceContext ctx = TraceContext.fromTraceId("  req-123  ").orElseThrow();
    assertThat(ctx.traceId()).isEqualTo("req-123");
    assertThat(ctx.parentSpanId()).isNull();
    assertThat(ctx.spanId()).matches("[0-9a-f]{16}");
  }

  @Test
  void constructorValidatesRequiredFields() {
    assertThatThrownBy(() -> new TraceContext(null, "1234567890abcdef", null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new TraceContext("  ", "1234567890abcdef", null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new TraceContext("abc", null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new TraceContext("abc", "   ", null))
        .isInstanceOf(IllegalArgumentException.class);

    TraceContext normalized = new TraceContext(" abc ", " def ", "   ");
    assertThat(normalized.traceId()).isEqualTo("abc");
    assertThat(normalized.spanId()).isEqualTo("def");
    assertThat(normalized.parentSpanId()).isNull();
  }

  @Test
  void runAndCallBindScopedValueAndIsolateAcrossVirtualThreads() throws Exception {
    TraceContext parent = TraceContext.fromTraceId("parent-trace").orElseThrow();
    parent.run(
        () -> {
          assertThat(TraceContext.current()).contains(parent);
          assertThat(TraceContext.currentTraceId()).isEqualTo("parent-trace");
        });
    assertThat(TraceContext.current()).isEmpty();

    String result = parent.call(() -> TraceContext.currentTraceId());
    assertThat(result).isEqualTo("parent-trace");
    assertThat(TraceContext.current()).isEmpty();

    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      List<Future<String>> futures = new ArrayList<>();
      for (int i = 0; i < 64; i++) {
        String id = "vt-trace-" + i;
        TraceContext ctx = TraceContext.fromTraceId(id).orElseThrow();
        futures.add(
            executor.submit(
                () ->
                    ctx.call(
                        () -> {
                          LockSupport.parkNanos(1_000L);
                          return TraceContext.currentTraceId();
                        })));
      }
      for (int i = 0; i < 64; i++) {
        assertThat(futures.get(i).get()).isEqualTo("vt-trace-" + i);
      }
    }
  }

  @Test
  void fromHeadersAndInjectIfPresentFollowPrecedence() {
    String tp = "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";
    TraceContext fromTp =
        TraceContext.fromHeaders(
            name -> "traceparent".equalsIgnoreCase(name) ? tp : "ignored-trace-id");
    assertThat(fromTp.traceId()).isEqualTo("0af7651916cd43dd8448eb211c80319c");

    TraceContext fromCustom =
        TraceContext.fromHeaders(name -> "X-Trace-Id".equalsIgnoreCase(name) ? "custom-99" : null);
    assertThat(fromCustom.traceId()).isEqualTo("custom-99");

    TraceContext generated = TraceContext.fromHeaders(name -> null);
    assertThat(generated.traceId()).hasSize(32);

    java.util.Map<String, String> outbound = new java.util.LinkedHashMap<>();
    fromCustom.run(
        () -> {
          TraceContext.injectIfPresent(outbound::containsKey, outbound::put);
          assertThat(outbound).containsKey("traceparent");
          outbound.put("traceparent", "explicit");
          TraceContext.injectIfPresent(outbound::containsKey, outbound::put);
          assertThat(outbound).containsEntry("traceparent", "explicit");
        });
  }
}
