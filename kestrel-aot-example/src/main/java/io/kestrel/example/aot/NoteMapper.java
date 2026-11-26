package io.kestrel.example.aot;

import java.util.List;
import java.util.Optional;

import io.kestrel.aot.mapping.Mapper;

/**
 * Compile-time generated zero-reflection mapper converting between persistence records and HTTP
 * {@code @Json} DTOs.
 */
@Mapper
public interface NoteMapper {

  NoteResponse toResponse(NoteRow row);

  NoteResponse toResponse(long id, CreateNoteRequest request);

  Optional<NoteResponse> toResponse(Optional<NoteRow> row);

  List<NoteResponse> toResponses(List<NoteRow> rows);

  NoteSummaryResponse toSummaryResponse(NoteSummaryRow row);

  List<NoteSummaryResponse> toSummaryResponses(List<NoteSummaryRow> rows);

  NewNote toNewNote(CreateNoteRequest request);
}
