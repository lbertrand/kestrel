package io.kestrel.example.aot;

import io.kestrel.json.Json;

/** A simple record to be used for JSON serialization/deserialization. */
@Json
public record Message(String text) {}
