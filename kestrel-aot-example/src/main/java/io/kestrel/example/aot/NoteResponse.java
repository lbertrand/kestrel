package io.kestrel.example.aot;

import io.kestrel.json.Json;

/** HTTP JSON representation of a note, decoupled from {@link NoteRow}. */
@Json
public record NoteResponse(long id, String title, String body) {}
