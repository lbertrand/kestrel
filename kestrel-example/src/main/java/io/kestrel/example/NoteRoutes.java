package io.kestrel.example;

import java.util.List;

import io.kestrel.RouteProvider;
import io.kestrel.jdbc.Database;
import io.kestrel.jdbc.DatabaseConfig;
import io.kestrel.jdbc.RowMapper;
import io.kestrel.json.Json;
import io.kestrel.mapping.RecordMapper;
import io.kestrel.media.json.JsonCodec;

/** Programmatic JDBC routes and schema initialization for {@link ExampleApp}. */
public final class NoteRoutes {

  /** Persistence record mapped from JDBC rows (kept separate from HTTP {@code @Json} DTOs). */
  public record NoteRow(long id, String title, String body) {}

  /** HTTP JSON response DTO for a note. */
  @Json
  public record NoteResponse(long id, String title, String body) {
    static NoteResponse from(NoteRow row) {
      return new NoteResponse(row.id(), row.title(), row.body());
    }
  }

  @Json
  public record CreateNoteRequest(String title, String body) {}

  public static final JsonCodec<NoteResponse> NOTE_CODEC = JsonCodec.of(NoteResponse.class);
  public static final JsonCodec<List<NoteResponse>> NOTE_LIST_CODEC =
      JsonCodec.listOf(NoteResponse.class);
  public static final JsonCodec<CreateNoteRequest> CREATE_NOTE_CODEC =
      JsonCodec.of(CreateNoteRequest.class);

  private static final RowMapper<NoteRow> NOTE_MAPPER =
      row -> new NoteRow(row.getLong("id"), row.getString("title"), row.getString("body"));
  private static final RecordMapper<NoteRow, NoteResponse> NOTE_RESPONSE_MAPPER =
      row -> new NoteResponse(row.id(), row.title(), row.body());

  private NoteRoutes() {}

  public static Database createDatabase() {
    Database db =
        Database.create(
            DatabaseConfig.builder("jdbc:h2:mem:kestrel_example;DB_CLOSE_DELAY=-1")
                .poolName("example-h2")
                .maximumPoolSize(8)
                .build());
    db.execute(
        "CREATE TABLE IF NOT EXISTS notes (id IDENTITY PRIMARY KEY, title VARCHAR(255) NOT NULL,"
            + " body VARCHAR(1000) NOT NULL)");
    return db;
  }

  public static RouteProvider routes(Database db) {
    return router -> {
      router.get(
          "/",
          (req, res) ->
              res.ok(
                  NOTE_RESPONSE_MAPPER.mapList(
                      db.query("SELECT id, title, body FROM notes ORDER BY id", NOTE_MAPPER)),
                  NOTE_LIST_CODEC));
      router.get(
          "/{id}",
          (req, res) -> {
            long id = req.pathParam("id", Long.class).orElseThrow();
            NOTE_RESPONSE_MAPPER
                .mapOptional(
                    db.queryOne("SELECT id, title, body FROM notes WHERE id = ?", NOTE_MAPPER, id))
                .ifPresentOrElse(
                    note -> res.ok(note, NOTE_CODEC),
                    () ->
                        res.notFound(
                            new ExampleApp.ErrorResponse("Note not found"),
                            ExampleApp.ERROR_CODEC));
          });
      router.post(
          "/",
          (req, res) -> {
            CreateNoteRequest input = req.body(CREATE_NOTE_CODEC);
            long id =
                db.insertAndReturnKey(
                        "INSERT INTO notes (title, body) VALUES (?, ?)",
                        input.title(),
                        input.body())
                    .orElseThrow();
            res.created(new NoteResponse(id, input.title(), input.body()), NOTE_CODEC);
          });
      router.delete(
          "/{id}",
          (req, res) -> {
            long id = req.pathParam("id", Long.class).orElseThrow();
            int deleted = db.update("DELETE FROM notes WHERE id = ?", id);
            if (deleted > 0) {
              res.noContent();
            } else {
              res.notFound(new ExampleApp.ErrorResponse("Note not found"), ExampleApp.ERROR_CODEC);
            }
          });
    };
  }
}
