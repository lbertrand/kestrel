package io.kestrel.aot.features.validation;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;

import java.io.File;
import java.util.Arrays;
import java.util.stream.Collectors;
import javax.tools.JavaFileObject;

import io.kestrel.aot.core.KestrelAotProcessor;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class ValidationAotExtensionTest {

  private Iterable<File> getTestClasspath() {
    return Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
        .map(File::new)
        .collect(Collectors.toList());
  }

  @Test
  void shouldGenerateZeroReflectionValidatorForRecordAndNestedTypes() {
    JavaFileObject item =
        JavaFileObjects.forSourceLines(
            "com.example.OrderItem",
            "package com.example;",
            "import io.kestrel.aot.validation.*;",
            "import java.math.BigDecimal;",
            "public record OrderItem(",
            "    @NotBlank String sku,",
            "    @Positive int quantity,",
            "    @PositiveOrZero BigDecimal discount) {}");

    JavaFileObject order =
        JavaFileObjects.forSourceLines(
            "com.example.CreateOrder",
            "package com.example;",
            "import io.kestrel.aot.validation.*;",
            "import java.math.BigInteger;",
            "import java.util.List;",
            "import java.util.Map;",
            "@Valid",
            "public record CreateOrder(",
            "    @NotNull Long customerId,",
            "    @Email String email,",
            "    @Pattern(regexp = \"[A-Z]{2}-\\\\d+\") String code,",
            "    @NotEmpty @Size(min = 1, max = 5) @Valid List<OrderItem> items,",
            "    @NotEmpty @Size(min = 1, max = 10) Map<String, String> attrs,",
            "    @Size(min = 1, max = 3) String[] tags,",
            "    @Min(1) @Max(100) BigInteger priority,",
            "    @Valid OrderItem primary) {}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(item, order);

    assertThat(compilation).succeeded();
    var orderValidator =
        assertThat(compilation)
            .generatedSourceFile("com.example.CreateOrder_Validator")
            .contentsAsUtf8String();
    orderValidator.contains("implements Validator<CreateOrder>");
    orderValidator.contains(
        "OrderItem_Validator.validateInto(item, prefix + \"items[\" + idx + \"].\", violations)");
    orderValidator.contains(
        "OrderItem_Validator.validateInto(prop_primary, prefix + \"primary.\", violations)");
    orderValidator.contains("Validation.isValidEmail(prop_email)");
    orderValidator.contains("PATTERN_CODE.matcher(prop_code).matches()");
    orderValidator.contains("prop_priority.compareTo(BigInteger.valueOf(1L)) < 0");
  }

  @Test
  void shouldGenerateValidatorForPojoWithGettersAndRouteParameters() {
    JavaFileObject pojo =
        JavaFileObjects.forSourceLines(
            "com.example.CustomerPojo",
            "package com.example;",
            "import io.kestrel.aot.validation.*;",
            "public class CustomerPojo {",
            "  @NotBlank private String name;",
            "  @Positive private int age;",
            "  public String getName() { return name; }",
            "  public int getAge() { return age; }",
            "}");

    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.CustomerController",
            "package com.example;",
            "import io.kestrel.aot.annotations.*;",
            "import io.kestrel.aot.validation.*;",
            "import io.kestrel.json.Json;",
            "import java.util.Optional;",
            "@Path(\"/customers\")",
            "public class CustomerController {",
            "  @Post",
            "  @Json",
            "  public CustomerPojo create(",
            "      @Valid @Body CustomerPojo body,",
            "      @QueryParam(\"tag\") @NotBlank @Size(min = 2, max = 10) String tag,",
            "      @QueryParam(\"limit\") @Min(1) @NotNull Optional<Integer> limit) {",
            "    return body;",
            "  }",
            "  @Get(\"/{id}\")",
            "  public String getById(@PathParam(\"id\") @Positive long id, @QueryParam(\"code\") @Pattern(regexp = \"[a-z]+\") String code) {",
            "    return code;",
            "  }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(pojo, controller);

    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("com.example.CustomerPojo_Validator")
        .contentsAsUtf8String()
        .contains("String prop_name = value.getName();");

    var provider =
        assertThat(compilation)
            .generatedSourceFile("com.example.CustomerController_RouteProvider")
            .contentsAsUtf8String();
    provider.contains("CustomerPojo_Validator.INSTANCE.validateOrThrow(kestrelParam_body);");
    provider.contains("throw new KestrelConstraintException(kestrelParam_tagViolations);");
    provider.contains("if (kestrelParam_limit.isEmpty())");
    provider.contains("throw new KestrelConstraintException(kestrelParam_idViolations);");
  }

  @Test
  void shouldFailCompileValidationOnInvalidConstraintTargets() {
    assertError(
        "com.example.PrimNotNull",
        "package com.example; import io.kestrel.aot.validation.NotNull; public record PrimNotNull(@NotNull int x) {}",
        "@NotNull cannot be applied to primitive type");

    assertError(
        "com.example.NonStringBlank",
        "package com.example; import io.kestrel.aot.validation.NotBlank; public record NonStringBlank(@NotBlank int x) {}",
        "@NotBlank requires String type");

    assertError(
        "com.example.NonStringEmail",
        "package com.example; import io.kestrel.aot.validation.Email; public record NonStringEmail(@Email long x) {}",
        "@Email requires String type");

    assertError(
        "com.example.NonStringPattern",
        "package com.example; import io.kestrel.aot.validation.Pattern; public record NonStringPattern(@Pattern(regexp = \"a\") int x) {}",
        "@Pattern requires String type");

    assertError(
        "com.example.BadRegex",
        "package com.example; import io.kestrel.aot.validation.Pattern; public record BadRegex(@Pattern(regexp = \"[\") String x) {}",
        "@Pattern invalid regular expression");

    assertError(
        "com.example.BadSizeBounds",
        "package com.example; import io.kestrel.aot.validation.Size; public record BadSizeBounds(@Size(min = 5, max = 2) String x) {}",
        "@Size invalid bounds");

    assertError(
        "com.example.BadSizeType",
        "package com.example; import io.kestrel.aot.validation.Size; public record BadSizeType(@Size(min = 1) int x) {}",
        "@Size is not supported on type");

    assertError(
        "com.example.BadNotEmptyType",
        "package com.example; import io.kestrel.aot.validation.NotEmpty; public record BadNotEmptyType(@NotEmpty int x) {}",
        "@NotEmpty is not supported on type");

    assertError(
        "com.example.BadMinType",
        "package com.example; import io.kestrel.aot.validation.Min; public record BadMinType(@Min(1) String x) {}",
        "@Min requires a numeric type");

    assertError(
        "com.example.MissingGetterPojo",
        "package com.example; import io.kestrel.aot.validation.NotNull; public class MissingGetterPojo { @NotNull private String name; }",
        "requires a public getter");

    assertError(
        "com.example.AbstractTarget",
        "package com.example; import io.kestrel.aot.validation.Valid; @Valid public abstract class AbstractTarget {}",
        "@Valid target must be a concrete class or record");

    assertError(
        "com.example.BadValidParamCtrl",
        "package com.example; import io.kestrel.aot.annotations.*; import io.kestrel.aot.validation.Valid; @Path(\"/x\") public class BadValidParamCtrl { @Post public String p(@Valid @Body String s) { return s; } }",
        "@Valid parameter must be a non-JDK class or record");

    assertError(
        "com.example.NegSizeMin",
        "package com.example; import io.kestrel.aot.validation.Size; public record NegSizeMin(@Size(min = -1) String x) {}",
        "@Size invalid bounds");

    assertError(
        "com.example.NonPublicDto",
        "package com.example; import io.kestrel.aot.validation.NotNull; class NonPublicDto { @NotNull private String x; public String getX() { return x; } }",
        "@Valid target must be public");

    assertError(
        "com.example.InnerOwner",
        "package com.example; import io.kestrel.aot.validation.NotNull; public class InnerOwner { public class NonStaticInner { @NotNull private String x; public String getX() { return x; } } }",
        "@Valid nested target must be static");

    assertError(
        "com.example.BadNestedProp",
        "package com.example; import io.kestrel.aot.validation.Valid; public record BadNestedProp(@Valid String s) {}",
        "@Valid property type cannot be validated");

    assertError(
        "com.example.BadNestedList",
        "package com.example; import io.kestrel.aot.validation.Valid; import java.util.List; public record BadNestedList(@Valid List<String> s) {}",
        "@Valid collection element type cannot be validated");
  }

  @Test
  void shouldSupportBigDecimalBoxedNumbersBooleanGetterAndCustomMessages() {
    JavaFileObject pojo =
        JavaFileObjects.forSourceLines(
            "com.example.DetailedPojo",
            "package com.example;",
            "import io.kestrel.aot.validation.*;",
            "import java.math.BigDecimal;",
            "public class DetailedPojo {",
            "  private static final int CONST = 1;",
            "  private String unconstrained;",
            "  @NotNull private Boolean active;",
            "  @Min(value = 2, message = \"too small\") @Max(value = 9, message = \"too big\") private Integer count;",
            "  @Min(1) private BigDecimal amount;",
            "  @Size(min = 1, max = 4, message = \"bad len\") @Pattern(regexp = \"[a-z]+\", message = \"lowercase\") private String code;",
            "  public Boolean getActive() { return active; }",
            "  public Integer getCount() { return count; }",
            "  public BigDecimal getAmount() { return amount; }",
            "  public String getCode() { return code; }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(pojo);

    assertThat(compilation).succeeded();
    var generated =
        assertThat(compilation)
            .generatedSourceFile("com.example.DetailedPojo_Validator")
            .contentsAsUtf8String();
    generated.contains("prop_amount.compareTo(BigDecimal.valueOf(1L)) < 0");
    generated.contains("prop_count != null && prop_count < 2L");
    generated.contains("\"too small\"");
    generated.contains("\"too big\"");
    generated.contains("\"bad len\"");
    generated.contains("\"lowercase\"");
  }

  @Test
  void rejectsForgottenValidOnConstrainedBodyDtoAndRespectsGuardrailModes() {
    JavaFileObject dto =
        JavaFileObjects.forSourceString(
            "com.example.CreateItemReq",
            """
            package com.example;
            import io.kestrel.aot.validation.NotBlank;
            import io.kestrel.json.Json;
            @Json
            public record CreateItemReq(@NotBlank String name) {}
            """);
    JavaFileObject missingValid =
        JavaFileObjects.forSourceString(
            "com.example.ItemRoutes",
            """
            package com.example;
            import io.kestrel.aot.annotations.Body;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Post;
            import io.kestrel.json.Json;
            @Path("/items")
            @Json
            public class ItemRoutes {
              @Post public String create(@Body CreateItemReq body) { return body.name(); }
            }
            """);

    Compilation strict =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(dto, missingValid);
    assertThat(strict).failed();
    assertThat(strict).hadErrorContaining("is missing @Valid");

    Compilation warn =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .withOptions("-Akestrel.guardrails=warn")
            .compile(dto, missingValid);
    assertThat(warn).succeeded();
    assertThat(warn).hadWarningContaining("is missing @Valid");

    Compilation off =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .withOptions("-Akestrel.guardrails=off")
            .compile(dto, missingValid);
    assertThat(off).succeeded();

    JavaFileObject withValid =
        JavaFileObjects.forSourceString(
            "com.example.ValidItemRoutes",
            """
            package com.example;
            import io.kestrel.aot.annotations.Body;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Post;
            import io.kestrel.aot.validation.Valid;
            import io.kestrel.json.Json;
            @Path("/valid-items")
            @Json
            public class ValidItemRoutes {
              @Post public String create(@Valid @Body CreateItemReq body) { return body.name(); }
            }
            """);
    assertThat(
            javac()
                .withProcessors(new KestrelAotProcessor())
                .withClasspath(getTestClasspath())
                .compile(dto, withValid))
        .succeeded();

    JavaFileObject unconstrainedDto =
        JavaFileObjects.forSourceString(
            "com.example.PlainDto",
            """
            package com.example;
            import io.kestrel.json.Json;
            @Json
            public record PlainDto(String name) {}
            """);
    JavaFileObject plainRoutes =
        JavaFileObjects.forSourceString(
            "com.example.PlainRoutes",
            """
            package com.example;
            import io.kestrel.aot.annotations.Body;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Post;
            import io.kestrel.json.Json;
            @Path("/plain")
            @Json
            public class PlainRoutes {
              @Post public String create(@Body PlainDto body) { return body.name(); }
            }
            """);
    assertThat(
            javac()
                .withProcessors(new KestrelAotProcessor())
                .withClasspath(getTestClasspath())
                .compile(unconstrainedDto, plainRoutes))
        .succeeded();

    JavaFileObject clientInterface =
        JavaFileObjects.forSourceString(
            "com.example.ItemClient",
            """
            package com.example;
            import io.kestrel.aot.annotations.Body;
            import io.kestrel.aot.annotations.Post;
            public interface ItemClient {
              @Post("/items") String create(@Body CreateItemReq req);
            }
            """);
    assertThat(
            javac()
                .withProcessors(new KestrelAotProcessor())
                .withClasspath(getTestClasspath())
                .compile(dto, clientInterface))
        .succeeded();

    JavaFileObject validTypePojo =
        JavaFileObjects.forSourceString(
            "com.example.TaggedDto",
            """
            package com.example;
            import io.kestrel.aot.validation.Valid;
            import io.kestrel.json.Json;
            @Valid @Json
            public record TaggedDto(String note) {}
            """);
    JavaFileObject taggedRoutes =
        JavaFileObjects.forSourceString(
            "com.example.TaggedRoutes",
            """
            package com.example;
            import io.kestrel.aot.annotations.Body;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Put;
            import io.kestrel.json.Json;
            @Path("/tagged")
            @Json
            public class TaggedRoutes {
              @Put public String update(@Body TaggedDto body) { return body.note(); }
              public String helper(@Body CreateItemReq ignored) { return "ok"; }
            }
            """);
    Compilation taggedMissingValid =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(dto, validTypePojo, taggedRoutes);
    assertThat(taggedMissingValid).failed();
    assertThat(taggedMissingValid).hadErrorContaining("TaggedDto");
  }

  @Test
  void supportsValidListSetBodyParamsAndMultipartPartValidationAndMissingValidOnList() {
    JavaFileObject dto =
        JavaFileObjects.forSourceString(
            "com.example.BatchItem",
            """
            package com.example;
            import io.kestrel.aot.validation.NotBlank;
            import io.kestrel.json.Json;
            @Json
            public record BatchItem(@NotBlank String sku) {}
            """);
    JavaFileObject routes =
        JavaFileObjects.forSourceString(
            "com.example.BatchRoutes",
            """
            package com.example;
            import io.kestrel.aot.annotations.Body;
            import io.kestrel.aot.annotations.Multipart;
            import io.kestrel.aot.annotations.Part;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Post;
            import io.kestrel.aot.annotations.Text;
            import io.kestrel.aot.validation.NotBlank;
            import io.kestrel.aot.validation.Valid;
            import io.kestrel.json.Json;
            import java.util.List;
            import java.util.Set;

            @Path("/batch")
            @Json
            public class BatchRoutes {
              @Post("/list")
              public String createList(@Valid @Body List<BatchItem> items) {
                return String.valueOf(items.size());
              }

              @Post("/set")
              public String createSet(@Valid @Body Set<BatchItem> items) {
                return String.valueOf(items.size());
              }

              @Post("/upload")
              @Multipart
              @Text
              public String upload(@NotBlank @Part("label") String label) {
                return label;
              }
            }
            """);
    Compilation ok =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(dto, routes);
    assertThat(ok).succeeded();
    var provider =
        assertThat(ok)
            .generatedSourceFile("com.example.BatchRoutes_RouteProvider")
            .contentsAsUtf8String();
    provider.contains("BatchItem_Validator.INSTANCE.validate(kestrelItem)");
    provider.contains("if (kestrelParam_labelViolations != null)");

    JavaFileObject missingValidList =
        JavaFileObjects.forSourceString(
            "com.example.MissingListRoutes",
            """
            package com.example;
            import io.kestrel.aot.annotations.Body;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Post;
            import io.kestrel.json.Json;
            import java.util.List;

            @Path("/missing-list")
            @Json
            public class MissingListRoutes {
              @Post
              public String create(@Body List<BatchItem> items) {
                return "ok";
              }
            }
            """);
    Compilation bad =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(dto, missingValidList);
    assertThat(bad).failed();
    assertThat(bad).hadErrorContaining("BatchItem");
    assertThat(bad).hadErrorContaining("@Valid");
    org.assertj.core.api.Assertions.assertThat(new ValidationAotExtension().getSupportedOptions())
        .containsExactly("kestrel.guardrails");

    JavaFileObject badValidList =
        JavaFileObjects.forSourceString(
            "com.example.BadValidListRoutes",
            """
            package com.example;
            import io.kestrel.aot.annotations.Body;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Post;
            import io.kestrel.aot.validation.Valid;
            import io.kestrel.json.Json;
            import java.util.List;

            @Path("/bad-list")
            @Json
            public class BadValidListRoutes {
              @Post
              public String create(@Valid @Body List<String> items) {
                return "ok";
              }
            }
            """);
    Compilation badList =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(badValidList);
    assertThat(badList).failed();
    assertThat(badList)
        .hadErrorContaining(
            "@Valid collection parameter element must be a non-JDK class or record");
  }

  private void assertError(String className, String source, String expectedError) {
    JavaFileObject file = JavaFileObjects.forSourceString(className, source);
    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(file);
    assertThat(compilation).failed();
    assertThat(compilation).hadErrorContaining(expectedError);
  }
}
