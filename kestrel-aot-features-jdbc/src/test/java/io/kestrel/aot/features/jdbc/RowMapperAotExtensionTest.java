package io.kestrel.aot.features.jdbc;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import javax.tools.JavaFileObject;

import io.kestrel.aot.core.KestrelAotProcessor;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class RowMapperAotExtensionTest {

  @Test
  void generatesZeroReflectionRowMapperForSupportedRecordTypes() throws Exception {
    JavaFileObject source =
        JavaFileObjects.forSourceString(
            "com.example.OrderRecord",
            """
            package com.example;

            import io.kestrel.aot.jdbc.Column;
            import io.kestrel.aot.jdbc.RowMapped;
            import java.math.BigDecimal;
            import java.time.Instant;
            import java.time.LocalDate;
            import java.time.LocalDateTime;
            import java.util.Optional;
            import java.util.UUID;

            @RowMapped
            public record OrderRecord(
                long id,
                int qty,
                double totalAmount,
                float discountRatio,
                short priorityLevel,
                boolean confirmed,
                Integer nullableCount,
                @Column("custom_title") String title,
                BigDecimal amount,
                Instant createdAt,
                LocalDate dueDate,
                LocalDateTime updatedAt,
                UUID externalId,
                byte[] payload,
                State state,
                Optional<String> note,
                Optional<byte[]> attachment,
                Optional<State> secondaryState) {

              public enum State {
                OPEN,
                CLOSED
              }
            }
            """);

    Compilation compilation = javac().withProcessors(new KestrelAotProcessor()).compile(source);
    assertThat(compilation).succeeded();
    var generated =
        compilation.generatedSourceFile("com.example.OrderRecord_RowMapper").orElseThrow();
    String content = generated.getCharContent(false).toString();
    assertThat(content)
        .contains("implements RowMapper<OrderRecord>")
        .contains(
            "public static final OrderRecord_RowMapper INSTANCE = new OrderRecord_RowMapper();")
        .contains("row.getLong(\"id\")")
        .contains("row.getInt(\"qty\")")
        .contains("row.getDouble(\"total_amount\")")
        .contains("row.getFloat(\"discount_ratio\")")
        .contains("row.getShort(\"priority_level\")")
        .contains("row.getBoolean(\"confirmed\")")
        .contains("row.getNullableInt(\"nullable_count\")")
        .contains("row.getString(\"custom_title\")")
        .contains("row.getBigDecimal(\"amount\")")
        .contains("row.getInstant(\"created_at\")")
        .contains("row.getLocalDate(\"due_date\")")
        .contains("row.getLocalDateTime(\"updated_at\")")
        .contains("row.getUuid(\"external_id\")")
        .contains("row.getBytes(\"payload\")")
        .contains("OrderRecord.State.valueOf")
        .contains("row.getOptionalString(\"note\")")
        .contains("row.getOptionalBytes(\"attachment\")")
        .contains("row.getOptionalString(\"secondary_state\").map(OrderRecord.State::valueOf)")
        .doesNotContain("java.lang.reflect");
  }

  @Test
  void generatesRowMapperForNestedStaticRecord() throws Exception {
    JavaFileObject source =
        JavaFileObjects.forSourceString(
            "com.example.Outer",
            """
            package com.example;

            import io.kestrel.aot.jdbc.RowMapped;

            public class Outer {
              @RowMapped
              public record InnerItem(long itemId, String itemName) {}
            }
            """);

    Compilation compilation = javac().withProcessors(new KestrelAotProcessor()).compile(source);
    assertThat(compilation).succeeded();
    var generated =
        compilation.generatedSourceFile("com.example.Outer_InnerItem_RowMapper").orElseThrow();
    String content = new String(generated.openInputStream().readAllBytes(), StandardCharsets.UTF_8);
    assertThat(content)
        .contains("class Outer_InnerItem_RowMapper implements RowMapper<Outer.InnerItem>")
        .contains("row.getLong(\"item_id\")")
        .contains("row.getString(\"item_name\")");
  }

  @Test
  void rejectsInvalidRowMappedTargets() {
    JavaFileObject nonRecord =
        JavaFileObjects.forSourceString(
            "com.example.NotARecord",
            """
            package com.example;

            import io.kestrel.aot.jdbc.RowMapped;

            @RowMapped
            public class NotARecord {}
            """);
    Compilation nonRecordResult =
        javac().withProcessors(new KestrelAotProcessor()).compile(nonRecord);
    assertThat(nonRecordResult).failed();
    assertThat(nonRecordResult)
        .hadErrorContaining("@RowMapped is only supported on public records");

    JavaFileObject nonPublicRecord =
        JavaFileObjects.forSourceString(
            "com.example.PackagePrivateRecord",
            """
            package com.example;

            import io.kestrel.aot.jdbc.RowMapped;

            @RowMapped
            record PackagePrivateRecord(long id) {}
            """);
    Compilation nonPublicResult =
        javac().withProcessors(new KestrelAotProcessor()).compile(nonPublicRecord);
    assertThat(nonPublicResult).failed();
    assertThat(nonPublicResult)
        .hadErrorContaining("@RowMapped is only supported on public records");

    JavaFileObject blankColumn =
        JavaFileObjects.forSourceString(
            "com.example.BlankColRecord",
            """
            package com.example;

            import io.kestrel.aot.jdbc.Column;
            import io.kestrel.aot.jdbc.RowMapped;

            @RowMapped
            public record BlankColRecord(@Column("  ") String name) {}
            """);
    Compilation blankColResult =
        javac().withProcessors(new KestrelAotProcessor()).compile(blankColumn);
    assertThat(blankColResult).failed();
    assertThat(blankColResult).hadErrorContaining("@Column value must be a valid SQL identifier");

    JavaFileObject unsupportedField =
        JavaFileObjects.forSourceString(
            "com.example.BadFieldRecord",
            """
            package com.example;

            import io.kestrel.aot.jdbc.RowMapped;
            import java.util.List;

            @RowMapped
            public record BadFieldRecord(List<String> tags) {}
            """);
    Compilation unsupportedResult =
        javac().withProcessors(new KestrelAotProcessor()).compile(unsupportedField);
    assertThat(unsupportedResult).failed();
    assertThat(unsupportedResult).hadErrorContaining("Unsupported @RowMapped field type");

    JavaFileObject rawOptional =
        JavaFileObjects.forSourceString(
            "com.example.RawOptionalRecord",
            """
            package com.example;

            import io.kestrel.aot.jdbc.RowMapped;
            import java.util.Optional;

            @RowMapped
            public record RawOptionalRecord(Optional note) {}
            """);
    Compilation rawOptionalResult =
        javac().withProcessors(new KestrelAotProcessor()).compile(rawOptional);
    assertThat(rawOptionalResult).failed();
    assertThat(rawOptionalResult).hadErrorContaining("Raw Optional is not supported");

    JavaFileObject unsupportedOptionalInner =
        JavaFileObjects.forSourceString(
            "com.example.BadOptionalInnerRecord",
            """
            package com.example;

            import io.kestrel.aot.jdbc.RowMapped;
            import java.util.List;
            import java.util.Optional;

            @RowMapped
            public record BadOptionalInnerRecord(Optional<List<String>> tags) {}
            """);
    Compilation badOptResult =
        javac().withProcessors(new KestrelAotProcessor()).compile(unsupportedOptionalInner);
    assertThat(badOptResult).failed();
    assertThat(badOptResult).hadErrorContaining("Unsupported @RowMapped field type");

    JavaFileObject packageOuter =
        JavaFileObjects.forSourceString(
            "com.example.PkgOuter",
            """
            package com.example;

            import io.kestrel.aot.jdbc.RowMapped;

            class PkgOuter {
              @RowMapped
              public record Inner(long id) {}
            }
            """);
    Compilation pkgOuterResult =
        javac().withProcessors(new KestrelAotProcessor()).compile(packageOuter);
    assertThat(pkgOuterResult).failed();
    assertThat(pkgOuterResult).hadErrorContaining("@RowMapped is only supported on public records");

    JavaFileObject plainClass =
        JavaFileObjects.forSourceString(
            "com.example.PlainClass",
            """
            package com.example;

            public class PlainClass {}
            """);
    assertThat(javac().withProcessors(new KestrelAotProcessor()).compile(plainClass)).succeeded();
  }
}
