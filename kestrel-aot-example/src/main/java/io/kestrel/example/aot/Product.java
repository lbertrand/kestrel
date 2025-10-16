package io.kestrel.example.aot;

import io.kestrel.json.Json;

/** A simple record representing a product. */
@Json
public record Product(Long id, String name, double price) {}
