package io.kestrel.example.aot;

import io.kestrel.aot.jdbc.RowMapped;

/** Lightweight persistence projection selecting only {@code id} and {@code title}. */
@RowMapped
public record NoteSummaryRow(long id, String title) {}
