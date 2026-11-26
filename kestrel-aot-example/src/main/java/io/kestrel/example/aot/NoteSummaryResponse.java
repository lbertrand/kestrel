package io.kestrel.example.aot;

import io.kestrel.json.Json;

/** HTTP JSON summary representation of a note, decoupled from {@link NoteSummaryRow}. */
@Json
public record NoteSummaryResponse(long id, String title) {}
