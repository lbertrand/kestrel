package io.kestrel.example.aot;

import io.kestrel.json.Json;

/** HTTP JSON representation of a note, decoupled from {@link NoteRow}. */
@Json
public record NoteResponse(long id, String title, String body) {

  static NoteResponse from(NoteRow row) {
    return new NoteResponse(row.id(), row.title(), row.body());
  }
}
