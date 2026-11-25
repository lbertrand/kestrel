package io.kestrel.example.aot;

/**
 * Domain write command passed to {@link NoteRepository} (kept separate from HTTP {@code @Json}
 * DTOs).
 */
public record NewNote(String title, String body) {}
