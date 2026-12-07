package io.kestrel.aot.core;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static org.assertj.core.api.Assertions.assertThat;

import javax.tools.JavaFileObject;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.Compiler;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class BoundaryValidationAotExtensionTest {

  private static final JavaFileObject PERSISTENCE_ANNO =
      JavaFileObjects.forSourceString(
          "com.example.FakeEntity",
          """
          package com.example;

          import io.kestrel.aot.annotations.PersistenceMarker;
          import java.lang.annotation.ElementType;
          import java.lang.annotation.Retention;
          import java.lang.annotation.RetentionPolicy;
          import java.lang.annotation.Target;

          @PersistenceMarker
          @Retention(RetentionPolicy.SOURCE)
          @Target(ElementType.TYPE)
          public @interface FakeEntity {}
          """);

  @Test
  void rejectsTopLevelRecordCombiningPersistenceAndMediaMarkers() {
    JavaFileObject badRecord =
        JavaFileObjects.forSourceString(
            "com.example.CombinedRecord",
            """
            package com.example;

            import io.kestrel.aot.annotations.Text;

            @FakeEntity
            @Text
            public record CombinedRecord(long id, String name) {}
            """);

    Compilation compilation =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(PERSISTENCE_ANNO, badRecord);

    assertThat(compilation).failed();
    assertThat(compilation)
        .hadErrorContaining(
            "Type 'CombinedRecord' cannot combine persistence annotation @FakeEntity with media"
                + " annotation @Text");
  }

  @Test
  void rejectsNestedRecordCombiningPersistenceAndMediaMarkers() {
    JavaFileObject outer =
        JavaFileObjects.forSourceString(
            "com.example.OuterHolder",
            """
            package com.example;

            import io.kestrel.aot.annotations.Text;

            public class OuterHolder {
              @FakeEntity
              @Text
              public record InnerRow(long id) {}
            }
            """);

    Compilation compilation =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(PERSISTENCE_ANNO, outer);

    assertThat(compilation).failed();
    assertThat(compilation)
        .hadErrorContaining(
            "Type 'InnerRow' cannot combine persistence annotation @FakeEntity with media"
                + " annotation @Text");
  }

  @Test
  void allowsSeparatePersistenceAndMediaRecords() {
    JavaFileObject dbRow =
        JavaFileObjects.forSourceString(
            "com.example.UserRow",
            """
            package com.example;

            @FakeEntity
            public record UserRow(long id, String name) {}
            """);
    JavaFileObject apiDto =
        JavaFileObjects.forSourceString(
            "com.example.UserDto",
            """
            package com.example;

            import io.kestrel.aot.annotations.Text;

            @Text
            public record UserDto(long id, String name) {}
            """);

    Compilation compilation =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(PERSISTENCE_ANNO, dbRow, apiDto);

    assertThat(compilation).succeeded();
  }

  @Test
  void extensionMetadataAndNoOpGenerate() {
    BoundaryValidationAotExtension ext = new BoundaryValidationAotExtension();
    assertThat(ext.getSupportedAnnotationTypes()).isEmpty();
    ext.generate();
  }
}
