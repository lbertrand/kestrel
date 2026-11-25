package io.kestrel.example.aot;

import io.kestrel.aot.jdbc.Column;
import io.kestrel.aot.jdbc.Id;
import io.kestrel.aot.jdbc.RowMapped;
import io.kestrel.aot.jdbc.Table;

/** AOT-mapped JDBC persistence record for the {@code notes} table (never serialized as JSON). */
@RowMapped
@Table("notes")
public record NoteRow(
    @Id(generated = true) long id, String title, @Column("note_body") String body) {}
