package io.kestrel.validation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class EmailValidationEdgeCasesTest {

  @Test
  void rejectsControlCharsOversizedPartsAndInvalidDomainLabels() {
    assertThat(Validation.isValidEmail("user.name+tag@sub-1.example.com")).isTrue();
    assertThat(Validation.isValidEmail("a@b.c")).isTrue();

    assertThat(Validation.isValidEmail("user\r\n@example.com")).isFalse();
    assertThat(Validation.isValidEmail("user\u0000@example.com")).isFalse();
    assertThat(Validation.isValidEmail("user\u007F@example.com")).isFalse();
    assertThat(Validation.isValidEmail("a".repeat(65) + "@example.com")).isFalse();
    assertThat(Validation.isValidEmail("a@" + "b".repeat(64) + ".com")).isFalse();
    assertThat(
            Validation.isValidEmail(
                "a@" + ("b".repeat(60) + ".").repeat(4) + "c".repeat(10) + ".com"))
        .isFalse();
    assertThat(Validation.isValidEmail(".user@example.com")).isFalse();
    assertThat(Validation.isValidEmail("user.@example.com")).isFalse();
    assertThat(Validation.isValidEmail("user..name@example.com")).isFalse();
    assertThat(Validation.isValidEmail("user<x>@example.com")).isFalse();
    assertThat(Validation.isValidEmail("user@-bad.example.com")).isFalse();
    assertThat(Validation.isValidEmail("user@bad-.example.com")).isFalse();
    assertThat(Validation.isValidEmail("user@bad_host.example.com")).isFalse();
  }

  @Test
  void enforcesExactBoundaryLengthsForEmailAndValidationContext() {
    assertThat(Validation.isValidEmail("a@b")).isFalse();
    assertThat(Validation.isValidEmail("a".repeat(64) + "@example.com")).isTrue();
    assertThat(Validation.isValidEmail("a@" + "b".repeat(63) + ".com")).isTrue();
    assertThat(Validation.isValidEmail("AZ09@az-09.COM")).isTrue();
    String max254 =
        "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(58) + ".io";
    assertThat(max254).hasSize(254);
    assertThat(Validation.isValidEmail(max254)).isTrue();
    assertThat(Validation.isValidEmail(max254.replace(".io", ".com"))).isFalse();

    ValidationContext ctx = new ValidationContext();
    ctx.min("m", 10L, 10L).max("x", 10L, 10L).min("md", 10.0d, 10.0d).max("xd", 10.0d, 10.0d);
    ctx.size("s1", "ab", 2, 4).size("s2", "abcd", 2, 4);
    ctx.size("c1", java.util.List.of(1, 2), 2, 4).size("c2", java.util.List.of(1, 2, 3, 4), 2, 4);
    ctx.size("map1", java.util.Map.of("a", 1, "b", 2), 2, 4)
        .size("map2", java.util.Map.of("a", 1, "b", 2, "c", 3, "d", 4), 2, 4);
    assertThat(ctx.violations()).isEmpty();

    ctx.min("m", 9L, 10L).max("x", 11L, 10L).min("md", 9.5d, 10.0d).max("xd", 10.5d, 10.0d);
    ctx.size("s", "a", 2, 4)
        .size("c", java.util.List.of(1), 2, 4)
        .size("map", java.util.Map.of("a", 1), 2, 4);
    assertThat(ctx.violations()).hasSize(7);
  }
}
