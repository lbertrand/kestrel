package io.kestrel.example.aot;

import io.kestrel.aot.jdbc.Column;
import io.kestrel.aot.jdbc.RowMapped;
import io.kestrel.json.Json;

/** AOT-mapped and JSON-serialized JDBC note entity. */
@Json
@RowMapped
public record Note(long id, String title, @Column("note_body") String body) {}
