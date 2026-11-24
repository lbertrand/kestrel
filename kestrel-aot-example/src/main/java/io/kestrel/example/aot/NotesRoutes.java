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
import io.kestrel.jdbc.Database;
import io.kestrel.json.Json;
import io.kestrel.media.json.JsonCodec;

/** AOT-compiled JDBC routes using generated {@link Note_RowMapper}. */
@Path("/notes")
public class NotesRoutes {

  private static final JsonCodec<ErrorResponse> ERROR_CODEC = JsonCodec.of(ErrorResponse.class);

  private final Database database;

  /** Constructs {@link NotesRoutes} with a compile-time wired {@link Database}. */
  public NotesRoutes(Database database) {
    this.database = database;
  }

  @Get
  @Json
  public List<Note> listNotes() {
    return database.query(
        "SELECT id, title, note_body FROM notes ORDER BY id", Note_RowMapper.INSTANCE);
  }

  @Get("/{id}")
  @Json
  public Optional<Note> getNote(@PathParam("id") long id) {
    return database.queryOne(
        "SELECT id, title, note_body FROM notes WHERE id = ?", Note_RowMapper.INSTANCE, id);
  }

  @Post
  @Json
  public Response<Note> createNote(@Body CreateNoteRequest request) {
    long id =
        database
            .insertAndReturnKey(
                "INSERT INTO notes (title, note_body) VALUES (?, ?)",
                request.title(),
                request.body())
            .orElseThrow();
    return Response.status(201).body(new Note(id, request.title(), request.body()));
  }

  @Delete("/{id}")
  public void deleteNote(@PathParam("id") long id, KestrelResponse res) {
    int deleted = database.update("DELETE FROM notes WHERE id = ?", id);
    if (deleted > 0) {
      res.noContent();
    } else {
      res.notFound(new ErrorResponse("Note not found"), ERROR_CODEC);
    }
  }
}
