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
 * AOT-compiled JDBC routes delegating persistence to compile-time generated {@link NoteRepository}.
 */
@Path("/notes")
public class NotesRoutes {

  private static final JsonCodec<ErrorResponse> ERROR_CODEC = JsonCodec.of(ErrorResponse.class);

  private final NoteRepository repository;

  /** Constructs {@link NotesRoutes} with a compile-time wired {@link NoteRepository}. */
  public NotesRoutes(NoteRepository repository) {
    this.repository = repository;
  }

  @Get
  @Json
  public List<NoteResponse> listNotes() {
    return repository.findAll().stream().map(NoteResponse::from).toList();
  }

  @Get("/summaries")
  @Json
  public List<NoteSummaryResponse> listNoteSummaries() {
    return repository.findAllSummaries().stream().map(NoteSummaryResponse::from).toList();
  }

  @Get("/{id}")
  @Json
  public Optional<NoteResponse> getNote(@PathParam("id") long id) {
    return repository.findById(id).map(NoteResponse::from);
  }

  @Post
  @Json
  public Response<NoteResponse> createNote(@Body CreateNoteRequest request) {
    long id = repository.insertNote(new NewNote(request.title(), request.body()));
    return Response.status(201).body(new NoteResponse(id, request.title(), request.body()));
  }

  @Put("/{id}")
  @Json
  public Response<NoteResponse> updateNote(
      @PathParam("id") long id, @Body CreateNoteRequest request) {
    int updated = repository.updateNote(id, new NewNote(request.title(), request.body()));
    if (updated > 0) {
      return Response.ok(new NoteResponse(id, request.title(), request.body()));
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
