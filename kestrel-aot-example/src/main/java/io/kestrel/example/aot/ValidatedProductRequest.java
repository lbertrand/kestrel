package io.kestrel.example.aot;

import io.kestrel.aot.validation.NotBlank;
import io.kestrel.aot.validation.Positive;
import io.kestrel.aot.validation.Size;
import io.kestrel.json.Json;

/** Validated request payload for creating a product in AOT mode. */
@Json
public record ValidatedProductRequest(
    @NotBlank @Size(min = 2, max = 100) String name, @Positive double price) {}
