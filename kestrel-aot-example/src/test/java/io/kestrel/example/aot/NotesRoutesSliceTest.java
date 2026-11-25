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
class NotesRoutesSliceTest {

  @MockBean
  NoteRepository mockRepo =
      new NoteRepository() {
        @Override
        public List<NoteSummaryRow> findAllSummaries() {
          return List.of(new NoteSummaryRow(42L, "Mocked Summary"));
        }

        @Override
        public long insertNote(NewNote note) {
          return 42L;
        }

        @Override
        public int updateNote(long id, NewNote note) {
          return id == 42L ? 1 : 0;
        }

        @Override
        public NoteRepository with(Transaction tx) {
          return this;
        }

        @Override
        public Optional<NoteRow> findById(Long id) {
          return id == 42L
              ? Optional.of(new NoteRow(42L, "Mocked Note", "From MockBean"))
              : Optional.empty();
        }

        @Override
        public List<NoteRow> findAll() {
          return List.of(new NoteRow(42L, "Mocked Note", "From MockBean"));
        }

        @Override
        public NoteRow insert(NoteRow entity) {
          return new NoteRow(42L, entity.title(), entity.body());
        }

        @Override
        public int update(NoteRow entity) {
          return 1;
        }

        @Override
        public int deleteById(Long id) {
          return id == 42L ? 1 : 0;
        }

        @Override
        public boolean existsById(Long id) {
          return id == 42L;
        }

        @Override
        public long count() {
          return 1L;
        }
      };

  @Test
  void sliceTestOverridesNoteRepositoryWithMockBean(KestrelClient client) {
    client
        .get("/notes/42")
        .exchange()
        .expectStatus(200)
        .expectBody(JsonCodec.of(NoteResponse.class))
        .satisfies(
            note -> {
              assertThat(note.id()).isEqualTo(42L);
              assertThat(note.title()).isEqualTo("Mocked Note");
            });

    client
        .get("/notes/summaries")
        .exchange()
        .expectStatus(200)
        .expectBodyList(JsonCodec.listOf(NoteSummaryResponse.class))
        .satisfies(
            list ->
                assertThat(list).containsExactly(new NoteSummaryResponse(42L, "Mocked Summary")));
  }
}
