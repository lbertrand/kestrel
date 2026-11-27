package io.kestrel.openapi;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * Immutable JSON Schema 2020-12 / OpenAPI 3.1 schema model.
 *
 * <p>All modifier methods return a new {@link OpenApiSchema} instance.
 */
public final class OpenApiSchema {

  private final @Nullable String type;
  private final @Nullable String format;
  private final @Nullable String ref;
  private final @Nullable String description;
  private final @Nullable String example;
  private final boolean nullable;
  private final @Nullable OpenApiSchema items;
  private final Map<String, OpenApiSchema> properties;
  private final List<String> requiredProperties;
  private final @Nullable OpenApiSchema additionalProperties;
  private final List<String> enumValues;
  private final @Nullable Integer minLength;
  private final @Nullable Integer maxLength;
  private final @Nullable Integer minItems;
  private final @Nullable Integer maxItems;
  private final @Nullable BigDecimal minimum;
  private final @Nullable BigDecimal maximum;
  private final @Nullable BigDecimal exclusiveMinimum;
  private final @Nullable String pattern;

  private OpenApiSchema(Builder builder) {
    this.type = builder.type;
    this.format = builder.format;
    this.ref = builder.ref;
    this.description = builder.description;
    this.example = builder.example;
    this.nullable = builder.nullable;
    this.items = builder.items;
    this.properties = Collections.unmodifiableMap(new LinkedHashMap<>(builder.properties));
    this.requiredProperties = List.copyOf(builder.requiredProperties);
    this.additionalProperties = builder.additionalProperties;
    this.enumValues = List.copyOf(builder.enumValues);
    this.minLength = builder.minLength;
    this.maxLength = builder.maxLength;
    this.minItems = builder.minItems;
    this.maxItems = builder.maxItems;
    this.minimum = builder.minimum;
    this.maximum = builder.maximum;
    this.exclusiveMinimum = builder.exclusiveMinimum;
    this.pattern = builder.pattern;
  }

  /** Creates a {@code string} schema. */
  public static OpenApiSchema string() {
    return new Builder().type("string").build();
  }

  /** Creates an {@code integer} ({@code int32}) schema. */
  public static OpenApiSchema integer() {
    return new Builder().type("integer").format("int32").build();
  }

  /** Creates an {@code integer} ({@code int64}) schema. */
  public static OpenApiSchema int64() {
    return new Builder().type("integer").format("int64").build();
  }

  /** Creates a floating-point {@code number} schema. */
  public static OpenApiSchema number() {
    return new Builder().type("number").build();
  }

  /** Creates a {@code boolean} schema. */
  public static OpenApiSchema bool() {
    return new Builder().type("boolean").build();
  }

  /** Creates an {@code array} schema with the specified item schema. */
  public static OpenApiSchema array(OpenApiSchema items) {
    Objects.requireNonNull(items, "items must not be null");
    return new Builder().type("array").items(items).build();
  }

  /** Creates an {@code object} schema with named properties and required property names. */
  public static OpenApiSchema object(Map<String, OpenApiSchema> properties, List<String> required) {
    Objects.requireNonNull(properties, "properties must not be null");
    Objects.requireNonNull(required, "required must not be null");
    return new Builder().type("object").properties(properties).requiredProperties(required).build();
  }

  /** Creates a string-keyed {@code object} map schema with {@code additionalProperties}. */
  public static OpenApiSchema map(OpenApiSchema valueSchema) {
    Objects.requireNonNull(valueSchema, "valueSchema must not be null");
    return new Builder().type("object").additionalProperties(valueSchema).build();
  }

  /** Creates a {@code $ref} schema pointing to {@code #/components/schemas/<schemaName>}. */
  public static OpenApiSchema ref(String schemaName) {
    if (schemaName == null || schemaName.isBlank()) {
      throw new IllegalArgumentException("schemaName must not be null or blank");
    }
    String trimmed = schemaName.trim();
    String target = trimmed.startsWith("#/") ? trimmed : "#/components/schemas/" + trimmed;
    return new Builder().ref(target).build();
  }

  public @Nullable String ref() {
    return ref;
  }

  /** Creates a {@code string} schema restricted to the given enum values. */
  public static OpenApiSchema enumOf(List<String> values) {
    Objects.requireNonNull(values, "values must not be null");
    if (values.isEmpty()) {
      throw new IllegalArgumentException("enum values must not be empty");
    }
    return new Builder().type("string").enumValues(values).build();
  }

  public @Nullable String format() {
    return format;
  }

  /** Returns a copy with the specified OpenAPI {@code format}. */
  public OpenApiSchema format(String format) {
    if (format == null || format.isBlank()) {
      throw new IllegalArgumentException("format must not be null or blank");
    }
    return toBuilder().format(format.trim()).build();
  }

  public @Nullable String description() {
    return description;
  }

  /** Returns a copy with the specified {@code description}. */
  public OpenApiSchema description(String description) {
    if (description == null || description.isBlank()) {
      throw new IllegalArgumentException("description must not be null or blank");
    }
    return toBuilder().description(description.trim()).build();
  }

  public @Nullable String example() {
    return example;
  }

  /** Returns a copy with the specified {@code example}. */
  public OpenApiSchema example(String example) {
    if (example == null || example.isBlank()) {
      throw new IllegalArgumentException("example must not be null or blank");
    }
    return toBuilder().example(example.trim()).build();
  }

  /** Returns a copy marked nullable for OpenAPI 3.1 serialization. */
  public OpenApiSchema nullable() {
    return toBuilder().nullable(true).build();
  }

  public @Nullable Integer minLength() {
    return minLength;
  }

  /** Returns a copy with {@code minLength}. */
  public OpenApiSchema minLength(int minLength) {
    if (minLength < 0) {
      throw new IllegalArgumentException("minLength must be >= 0");
    }
    return toBuilder().minLength(minLength).build();
  }

  public @Nullable Integer maxLength() {
    return maxLength;
  }

  /** Returns a copy with {@code maxLength}. */
  public OpenApiSchema maxLength(int maxLength) {
    if (maxLength < 0) {
      throw new IllegalArgumentException("maxLength must be >= 0");
    }
    return toBuilder().maxLength(maxLength).build();
  }

  public @Nullable Integer minItems() {
    return minItems;
  }

  /** Returns a copy with {@code minItems}. */
  public OpenApiSchema minItems(int minItems) {
    if (minItems < 0) {
      throw new IllegalArgumentException("minItems must be >= 0");
    }
    return toBuilder().minItems(minItems).build();
  }

  public @Nullable Integer maxItems() {
    return maxItems;
  }

  /** Returns a copy with {@code maxItems}. */
  public OpenApiSchema maxItems(int maxItems) {
    if (maxItems < 0) {
      throw new IllegalArgumentException("maxItems must be >= 0");
    }
    return toBuilder().maxItems(maxItems).build();
  }

  public @Nullable BigDecimal minimum() {
    return minimum;
  }

  /** Returns a copy with {@code minimum}. */
  public OpenApiSchema minimum(Number minimum) {
    Objects.requireNonNull(minimum, "minimum must not be null");
    return toBuilder().minimum(toBigDecimal(minimum)).build();
  }

  public @Nullable BigDecimal maximum() {
    return maximum;
  }

  /** Returns a copy with {@code maximum}. */
  public OpenApiSchema maximum(Number maximum) {
    Objects.requireNonNull(maximum, "maximum must not be null");
    return toBuilder().maximum(toBigDecimal(maximum)).build();
  }

  public @Nullable BigDecimal exclusiveMinimum() {
    return exclusiveMinimum;
  }

  /** Returns a copy with {@code exclusiveMinimum}. */
  public OpenApiSchema exclusiveMinimum(Number exclusiveMinimum) {
    Objects.requireNonNull(exclusiveMinimum, "exclusiveMinimum must not be null");
    return toBuilder().exclusiveMinimum(toBigDecimal(exclusiveMinimum)).build();
  }

  public @Nullable String pattern() {
    return pattern;
  }

  /** Returns a copy with {@code pattern}. */
  public OpenApiSchema pattern(String pattern) {
    if (pattern == null || pattern.isBlank()) {
      throw new IllegalArgumentException("pattern must not be null or blank");
    }
    return toBuilder().pattern(pattern).build();
  }

  public @Nullable String type() {
    return type;
  }

  public boolean isNullable() {
    return nullable;
  }

  public @Nullable OpenApiSchema items() {
    return items;
  }

  public Map<String, OpenApiSchema> properties() {
    return properties;
  }

  public List<String> requiredProperties() {
    return requiredProperties;
  }

  public @Nullable OpenApiSchema additionalProperties() {
    return additionalProperties;
  }

  public List<String> enumValues() {
    return enumValues;
  }

  private static BigDecimal toBigDecimal(Number number) {
    return number instanceof BigDecimal bd ? bd : new BigDecimal(number.toString());
  }

  private Builder toBuilder() {
    return new Builder()
        .type(type)
        .format(format)
        .ref(ref)
        .description(description)
        .example(example)
        .nullable(nullable)
        .items(items)
        .properties(properties)
        .requiredProperties(requiredProperties)
        .additionalProperties(additionalProperties)
        .enumValues(enumValues)
        .minLength(minLength)
        .maxLength(maxLength)
        .minItems(minItems)
        .maxItems(maxItems)
        .minimum(minimum)
        .maximum(maximum)
        .exclusiveMinimum(exclusiveMinimum)
        .pattern(pattern);
  }

  private static final class Builder {
    private @Nullable String type;
    private @Nullable String format;
    private @Nullable String ref;
    private @Nullable String description;
    private @Nullable String example;
    private boolean nullable;
    private @Nullable OpenApiSchema items;
    private Map<String, OpenApiSchema> properties = new LinkedHashMap<>();
    private List<String> requiredProperties = List.of();
    private @Nullable OpenApiSchema additionalProperties;
    private List<String> enumValues = List.of();
    private @Nullable Integer minLength;
    private @Nullable Integer maxLength;
    private @Nullable Integer minItems;
    private @Nullable Integer maxItems;
    private @Nullable BigDecimal minimum;
    private @Nullable BigDecimal maximum;
    private @Nullable BigDecimal exclusiveMinimum;
    private @Nullable String pattern;

    Builder type(@Nullable String type) {
      this.type = type;
      return this;
    }

    Builder format(@Nullable String format) {
      this.format = format;
      return this;
    }

    Builder ref(@Nullable String ref) {
      this.ref = ref;
      return this;
    }

    Builder description(@Nullable String description) {
      this.description = description;
      return this;
    }

    Builder example(@Nullable String example) {
      this.example = example;
      return this;
    }

    Builder nullable(boolean nullable) {
      this.nullable = nullable;
      return this;
    }

    Builder items(@Nullable OpenApiSchema items) {
      this.items = items;
      return this;
    }

    Builder properties(Map<String, OpenApiSchema> properties) {
      this.properties = new LinkedHashMap<>(properties);
      return this;
    }

    Builder requiredProperties(List<String> requiredProperties) {
      this.requiredProperties = List.copyOf(requiredProperties);
      return this;
    }

    Builder additionalProperties(@Nullable OpenApiSchema additionalProperties) {
      this.additionalProperties = additionalProperties;
      return this;
    }

    Builder enumValues(List<String> enumValues) {
      this.enumValues = List.copyOf(enumValues);
      return this;
    }

    Builder minLength(@Nullable Integer minLength) {
      this.minLength = minLength;
      return this;
    }

    Builder maxLength(@Nullable Integer maxLength) {
      this.maxLength = maxLength;
      return this;
    }

    Builder minItems(@Nullable Integer minItems) {
      this.minItems = minItems;
      return this;
    }

    Builder maxItems(@Nullable Integer maxItems) {
      this.maxItems = maxItems;
      return this;
    }

    Builder minimum(@Nullable BigDecimal minimum) {
      this.minimum = minimum;
      return this;
    }

    Builder maximum(@Nullable BigDecimal maximum) {
      this.maximum = maximum;
      return this;
    }

    Builder exclusiveMinimum(@Nullable BigDecimal exclusiveMinimum) {
      this.exclusiveMinimum = exclusiveMinimum;
      return this;
    }

    Builder pattern(@Nullable String pattern) {
      this.pattern = pattern;
      return this;
    }

    OpenApiSchema build() {
      return new OpenApiSchema(this);
    }
  }
}
