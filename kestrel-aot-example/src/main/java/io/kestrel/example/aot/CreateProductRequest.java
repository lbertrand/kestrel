package io.kestrel.example.aot;

import io.kestrel.json.Json;

@Json
public record CreateProductRequest(String name, double price) {}
