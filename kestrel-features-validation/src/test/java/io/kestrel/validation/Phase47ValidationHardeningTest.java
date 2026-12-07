package io.kestrel.validation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class Phase47ValidationHardeningTest {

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
}
