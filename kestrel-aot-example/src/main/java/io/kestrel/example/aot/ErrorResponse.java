package io.kestrel.example.aot;

import io.kestrel.json.Json;

/** A simple record for consistent API error messages. */
@Json
public record ErrorResponse(String message) {}
