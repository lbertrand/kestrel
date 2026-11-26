package io.kestrel.example.aot;

import java.util.List;
import java.util.Optional;

import io.kestrel.KestrelResponse;
import io.kestrel.Response;
import io.kestrel.aot.annotations.Body;
import io.kestrel.aot.annotations.Delete;
import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.Path;
import io.kestrel.aot.annotations.PathParam;
import io.kestrel.aot.annotations.Post;
import io.kestrel.aot.annotations.Put;
import io.kestrel.json.Json;
import io.kestrel.media.json.JsonCodec;

/**
 * AOT-compiled JDBC routes delegating persistence to {@link NoteRepository} and record mapping to
 * compile-time generated {@link NoteMapper}.
 */
@Path("/notes")
public class NotesRoutes {

  private static final JsonCodec<ErrorResponse> ERROR_CODEC = JsonCodec.of(ErrorResponse.class);

  private final NoteRepository repository;
  private final NoteMapper mapper;

  /**
   * Constructs {@link NotesRoutes} with compile-time wired {@link NoteRepository} and {@link
   * NoteMapper}.
   */
  public NotesRoutes(NoteRepository repository, NoteMapper mapper) {
    this.repository = repository;
    this.mapper = mapper;
  }

  @Get
  @Json
  public List<NoteResponse> listNotes() {
    return mapper.toResponses(repository.findAll());
  }

  @Get("/summaries")
  @Json
  public List<NoteSummaryResponse> listNoteSummaries() {
    return mapper.toSummaryResponses(repository.findAllSummaries());
  }

  @Get("/{id}")
  @Json
  public Optional<NoteResponse> getNote(@PathParam("id") long id) {
    return mapper.toResponse(repository.findById(id));
  }

  @Post
  @Json
  public Response<NoteResponse> createNote(@Body CreateNoteRequest request) {
    long id = repository.insertNote(mapper.toNewNote(request));
    return Response.status(201).body(mapper.toResponse(id, request));
  }

  @Put("/{id}")
  @Json
  public Response<NoteResponse> updateNote(
      @PathParam("id") long id, @Body CreateNoteRequest request) {
    int updated = repository.updateNote(id, mapper.toNewNote(request));
    if (updated > 0) {
      return Response.ok(mapper.toResponse(id, request));
    }
    return Response.notFound();
  }

  @Delete("/{id}")
  public void deleteNote(@PathParam("id") long id, KestrelResponse res) {
    int deleted = repository.deleteById(id);
    if (deleted > 0) {
      res.noContent();
    } else {
      res.notFound(new ErrorResponse("Note not found"), ERROR_CODEC);
    }
  }
}
