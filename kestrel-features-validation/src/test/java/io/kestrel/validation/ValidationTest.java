package io.kestrel.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import io.kestrel.exception.KestrelConstraintException;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class ValidationTest {

  private static final Pattern SKU_PATTERN = Pattern.compile("[A-Z]{3}-\\d+");

  private record Address(String city) {}

  private record Customer(String name, String email, List<String> tags, Address address) {}

  private static final Validator<Address> ADDRESS_VALIDATOR =
      Validation.of((addr, ctx) -> ctx.notBlank("city", addr.city()));

  private static final Validator<Customer> CUSTOMER_VALIDATOR =
      Validation.of(
          (customer, ctx) ->
              ctx.notBlank("name", customer.name())
                  .size("name", customer.name(), 2, 20)
                  .email("email", customer.email())
                  .notEmpty("tags", customer.tags())
                  .size("tags", customer.tags(), 1, 3)
                  .nested("address", customer.address(), ADDRESS_VALIDATOR));

  @Test
  void validObjectsProduceZeroViolationsAndReturnSameInstance() {
    var valid = new Customer("Alice", "alice@example.com", List.of("vip"), new Address("Paris"));
    assertThat(CUSTOMER_VALIDATOR.validate(valid)).isEmpty();
    assertThat(CUSTOMER_VALIDATOR.validateOrThrow(valid)).isSameAs(valid);

    ValidationContext ctx = Validation.check();
    ctx.notNull("obj", "x")
        .notBlank("str", "ok")
        .notEmpty("s", "a")
        .notEmpty("list", List.of(1))
        .notEmpty("map", Map.of("k", "v"))
        .size("s", "ab", 1, 3)
        .size("list", List.of(1), 1, 2)
        .size("map", Map.of("k", "v"), 1, 2)
        .min("l", 5L, 5L)
        .min("d", 1.5d, 1.0d)
        .max("l", 5L, 5L)
        .max("d", 1.0d, 1.5d)
        .positive("p1", 1L)
        .positive("p2", 0.1d)
        .positiveOrZero("pz1", 0L)
        .positiveOrZero("pz2", 0.0d)
        .pattern("sku", "ABC-12", SKU_PATTERN, "bad sku")
        .email("mail", "user@sub.example.com")
        .nested("addr", null, ADDRESS_VALIDATOR)
        .throwIfInvalid();
    assertThat(ctx.isValid()).isTrue();
  }

  @Test
  void invalidObjectsAccumulateStructuredViolationsAndThrow() {
    var invalid = new Customer(" ", "not-an-email", List.of(), new Address(" "));
    assertThatThrownBy(() -> CUSTOMER_VALIDATOR.validateOrThrow(invalid))
        .isInstanceOf(KestrelConstraintException.class)
        .satisfies(
            ex -> {
              var ce = (KestrelConstraintException) ex;
              assertThat(ce.violations())
                  .extracting("field")
                  .containsExactly("name", "name", "email", "tags", "tags", "address.city");
            });

    assertThat(CUSTOMER_VALIDATOR.validate(null)).hasSize(1);

    ValidationContext ctx =
        Validation.check()
            .notNull("n", null)
            .notEmpty("s", "")
            .notEmpty("m", Map.of())
            .size("m", Map.of(), 1, 2)
            .min("l", 1L, 2L)
            .min("d", 0.5d, 1.0d)
            .max("l", 10L, 5L)
            .max("d", 2.0d, 1.0d)
            .positive("p1", 0L)
            .positive("p2", 0.0d)
            .positiveOrZero("pz1", -1L)
            .positiveOrZero("pz2", -0.1d)
            .pattern("sku", "bad", SKU_PATTERN, "invalid sku");

    assertThat(ctx.isValid()).isFalse();
    assertThat(ctx.violations()).hasSize(13);
    assertThatThrownBy(ctx::throwIfInvalid).isInstanceOf(KestrelConstraintException.class);
  }

  @Test
  void emailValidationHandlesEdgeCases() {
    assertThat(Validation.isValidEmail("a@b.c")).isTrue();
    assertThat(Validation.isValidEmail(null)).isFalse();
    assertThat(Validation.isValidEmail("")).isFalse();
    assertThat(Validation.isValidEmail("a b@c.com")).isFalse();
    assertThat(Validation.isValidEmail("@b.com")).isFalse();
    assertThat(Validation.isValidEmail("a@")).isFalse();
    assertThat(Validation.isValidEmail("a@b@c.com")).isFalse();
    assertThat(Validation.isValidEmail("a@nodot")).isFalse();
    assertThat(Validation.isValidEmail("a@.b.com")).isFalse();
    assertThat(Validation.isValidEmail("a@b..com")).isFalse();
    assertThat(Validation.isValidEmail("a@b.com.")).isFalse();
  }

  @Test
  void doubleNaNFailsNumericBounds() {
    ValidationContext ctx =
        Validation.check()
            .min("min", Double.NaN, 0.0d)
            .max("max", Double.NaN, 10.0d)
            .positive("pos", Double.NaN)
            .positiveOrZero("poz", Double.NaN);
    assertThat(ctx.violations()).hasSize(4);
  }
}
