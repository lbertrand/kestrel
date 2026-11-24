package io.kestrel.example.aot;

import io.kestrel.json.Json;

/** Request payload for creating a note. */
@Json
public record CreateNoteRequest(String title, String body) {}
