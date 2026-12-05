package io.kestrel.example.aot;

import io.kestrel.json.Json;

/** Event payload relayed through the transactional outbox and message bus. */
@Json
public record ShowcaseEvent(String id, String payload) {}
