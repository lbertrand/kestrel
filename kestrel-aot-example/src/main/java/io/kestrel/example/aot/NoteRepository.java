package io.kestrel.example.aot;

import java.util.List;

import io.kestrel.aot.jdbc.Insert;
import io.kestrel.aot.jdbc.Query;
import io.kestrel.aot.jdbc.Repository;
import io.kestrel.aot.jdbc.Update;
import io.kestrel.jdbc.CrudRepository;
import io.kestrel.jdbc.Transaction;

/** Compile-time generated JDBC repository for {@link NoteRow}. */
@Repository
public interface NoteRepository extends CrudRepository<NoteRow, Long> {

  @Query("SELECT id, title FROM notes ORDER BY id")
  List<NoteSummaryRow> findAllSummaries();

  @Insert("INSERT INTO notes (title, note_body) VALUES (:title, :body)")
  long insertNote(NewNote note);

  @Update("UPDATE notes SET title = :note.title, note_body = :note.body WHERE id = :id")
  int updateNote(long id, NewNote note);

  NoteRepository with(Transaction tx);
}
