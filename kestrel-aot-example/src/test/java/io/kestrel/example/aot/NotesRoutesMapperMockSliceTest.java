package io.kestrel.example.aot;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;

import io.kestrel.aot.testing.KestrelAotTest;
import io.kestrel.aot.testing.MockBean;
import io.kestrel.jdbc.Transaction;
import io.kestrel.media.json.JsonCodec;
import io.kestrel.testing.KestrelClient;

import org.junit.jupiter.api.Test;

@KestrelAotTest(controllers = NotesRoutes.class)
class NotesRoutesMapperMockSliceTest {

  @MockBean
  NoteRepository mockRepo =
      new NoteRepository() {
        @Override
        public List<NoteSummaryRow> findAllSummaries() {
          return List.of();
        }

        @Override
        public long insertNote(NewNote note) {
          return 1L;
        }

        @Override
        public int updateNote(long id, NewNote note) {
          return 0;
        }

        @Override
        public NoteRepository with(Transaction tx) {
          return this;
        }

        @Override
        public Optional<NoteRow> findById(Long id) {
          return Optional.of(new NoteRow(id, "Raw", "Body"));
        }

        @Override
        public List<NoteRow> findAll() {
          return List.of();
        }

        @Override
        public NoteRow insert(NoteRow entity) {
          return entity;
        }

        @Override
        public int update(NoteRow entity) {
          return 0;
        }

        @Override
        public int deleteById(Long id) {
          return 0;
        }

        @Override
        public boolean existsById(Long id) {
          return false;
        }

        @Override
        public long count() {
          return 0L;
        }
      };

  @MockBean
  NoteMapper mockMapper =
      new NoteMapper() {
        @Override
        public NoteResponse toResponse(NoteRow row) {
          return new NoteResponse(row.id(), "Mocked:" + row.title(), row.body());
        }

        @Override
        public NoteResponse toResponse(long id, CreateNoteRequest request) {
          return new NoteResponse(id, request.title(), request.body());
        }

        @Override
        public List<NoteResponse> toResponses(List<NoteRow> rows) {
          return List.of();
        }

        @Override
        public Optional<NoteResponse> toResponse(Optional<NoteRow> row) {
          return row.map(this::toResponse);
        }

        @Override
        public NoteSummaryResponse toSummaryResponse(NoteSummaryRow row) {
          return new NoteSummaryResponse(row.id(), row.title());
        }

        @Override
        public List<NoteSummaryResponse> toSummaryResponses(List<NoteSummaryRow> rows) {
          return List.of();
        }

        @Override
        public NewNote toNewNote(CreateNoteRequest request) {
          return new NewNote(request.title(), request.body());
        }
      };

  @Test
  void sliceTestOverridesNoteMapperWithMockBean(KestrelClient client) {
    client
        .get("/notes/9")
        .exchange()
        .expectStatus(200)
        .expectBody(JsonCodec.of(NoteResponse.class))
        .satisfies(note -> assertThat(note.title()).isEqualTo("Mocked:Raw"));
  }
}
