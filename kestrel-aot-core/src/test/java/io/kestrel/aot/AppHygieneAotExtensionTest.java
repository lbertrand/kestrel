package io.kestrel.aot;

import static com.google.testing.compile.CompilationSubject.assertThat;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.Compiler;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class AppHygieneAotExtensionTest {

  @Test
  void rejectsSynchronizedNonFinalFieldsAndLegacyMutableFieldTypesInStrictMode() {
    Compilation syncComp =
        compile(
            "com.example.SyncController",
            """
            package com.example;
            import io.kestrel.aot.annotations.*;
            @Path("/sync")
            public class SyncController {
              @Get public synchronized String ok() { return "ok"; }
            }
            """);
    assertThat(syncComp).failed();
    assertThat(syncComp).hadErrorContaining("synchronized");

    Compilation mutableInstanceComp =
        compile(
            "com.example.MutableService",
            """
            package com.example;
            import io.kestrel.aot.annotations.Singleton;
            @Singleton
            public class MutableService {
              private int counter;
            }
            """);
    assertThat(mutableInstanceComp).failed();
    assertThat(mutableInstanceComp).hadErrorContaining("must be final");

    Compilation nonFinalStaticComp =
        compile(
            "com.example.StaticHolder",
            """
            package com.example;
            import io.kestrel.aot.annotations.Kestrel;
            @Kestrel
            public class StaticHolder {
              private static int count;
            }
            """);
    assertThat(nonFinalStaticComp).failed();
    assertThat(nonFinalStaticComp).hadErrorContaining("Static field 'count' must be final");

    Compilation threadLocalComp =
        compile(
            "com.example.BadMapFilter",
            """
            package com.example;
            import io.kestrel.*;
            import io.kestrel.aot.annotations.Filter;
            import java.util.HashMap;
            import java.util.Map;
            @Filter
            public class BadMapFilter implements KestrelFilter {
              private final HashMap<String, String> cache = new HashMap<>();
              @Override public void filter(KestrelRequest req, KestrelResponse res, FilterChain c) {
                c.next();
              }
            }
            """);
    assertThat(threadLocalComp).failed();
    assertThat(threadLocalComp).hadErrorContaining("java.util.HashMap");
  }

  @Test
  void allowsThreadSafeFinalBeansAndRespectsWarnAndOffModes() {
    Compilation safeComp =
        compile(
            "com.example.SafeController",
            """
            package com.example;
            import io.kestrel.aot.annotations.*;
            import java.util.concurrent.ConcurrentHashMap;
            import java.util.concurrent.atomic.AtomicLong;
            @Path("/safe")
            public class SafeController {
              private static final String TAG = "v1";
              private final ConcurrentHashMap<String, String> cache = new ConcurrentHashMap<>();
              private final AtomicLong counter = new AtomicLong();
              @Get public String ok() { return TAG + counter.incrementAndGet(); }
            }
            """);
    assertThat(safeComp).succeeded();

    String badSource =
        """
        package com.example;
        import io.kestrel.aot.annotations.*;
        @Path("/warn")
        public class WarnController {
          private int count;
          @Get public String ok() { return "ok"; }
        }
        """;
    Compilation warnComp =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .withOptions("-Akestrel.guardrails=warn")
            .compile(JavaFileObjects.forSourceString("com.example.WarnController", badSource));
    assertThat(warnComp).succeeded();
    assertThat(warnComp).hadWarningContaining("must be final");

    Compilation offComp =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .withOptions("-Akestrel.guardrails=off")
            .compile(JavaFileObjects.forSourceString("com.example.WarnController", badSource));
    assertThat(offComp).succeeded();
    org.assertj.core.api.Assertions.assertThat(
            offComp.warnings().stream().map(d -> d.getMessage(java.util.Locale.ROOT)).toList())
        .noneMatch(msg -> msg.contains("must be final"));
  }

  @Test
  void rejectsOptionalFieldsNullableOptionalAndMutableDtosWhileAllowingConfigPrefix() {
    Compilation optionalFieldComp =
        compile(
            "com.example.OptionalFieldService",
            """
            package com.example;
            import io.kestrel.aot.annotations.Singleton;
            import java.util.Optional;
            @Singleton
            public class OptionalFieldService {
              private final Optional<String> maybeName = Optional.empty();
            }
            """);
    assertThat(optionalFieldComp).failed();
    assertThat(optionalFieldComp).hadErrorContaining("Avoid Optional field 'maybeName'");

    Compilation nullableOptionalComp =
        compile(
            "com.example.NullableOptionalController",
            """
            package com.example;
            import io.kestrel.aot.annotations.*;
            import java.util.Optional;
            import org.jspecify.annotations.Nullable;
            @Path("/opt")
            public class NullableOptionalController {
              @Get
              public @Nullable Optional<String> getItem(
                  @QueryParam("q") @Nullable Optional<String> q) {
                return q;
              }
            }
            """);
    assertThat(nullableOptionalComp).failed();
    assertThat(nullableOptionalComp).hadErrorContaining("Avoid @Nullable Optional");

    String jsonAnn = "package io.kestrel.json; public @interface Json {}";
    Compilation badDtoComp =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(
                JavaFileObjects.forSourceString("io.kestrel.json.Json", jsonAnn),
                JavaFileObjects.forSourceString(
                    "com.example.BadDto",
                    """
                    package com.example;
                    import io.kestrel.json.Json;
                    import java.util.ArrayList;
                    import java.util.Optional;
                    @Json
                    public record BadDto(ArrayList<String> items, Optional<String> note) {}
                    """));
    assertThat(badDtoComp).failed();
    assertThat(badDtoComp).hadErrorContaining("java.util.ArrayList");
    assertThat(badDtoComp).hadErrorContaining("Avoid Optional field 'note'");

    Compilation validComp =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(
                JavaFileObjects.forSourceString("io.kestrel.json.Json", jsonAnn),
                JavaFileObjects.forSourceString(
                    "com.example.GoodDto",
                    """
                    package com.example;
                    import io.kestrel.json.Json;
                    import java.time.Instant;
                    import java.util.List;
                    import org.jspecify.annotations.Nullable;
                    @Json
                    public record GoodDto(List<String> tags, Instant at, @Nullable String note) {}
                    """),
                JavaFileObjects.forSourceString(
                    "com.example.GoodConfig",
                    """
                    package com.example;
                    import io.kestrel.aot.annotations.ConfigPrefix;
                    import java.util.Optional;
                    @ConfigPrefix("app")
                    public record GoodConfig(Optional<String> region) {}
                    """));
    assertThat(validComp).succeeded();
  }

  private static Compilation compile(String fqcn, String source) {
    return Compiler.javac()
        .withProcessors(new KestrelAotProcessor())
        .compile(JavaFileObjects.forSourceString(fqcn, source));
  }
}
