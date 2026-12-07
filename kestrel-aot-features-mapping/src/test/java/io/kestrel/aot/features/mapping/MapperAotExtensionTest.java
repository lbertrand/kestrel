package io.kestrel.aot.features.mapping;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import javax.tools.JavaFileObject;

import io.kestrel.aot.core.KestrelAotProcessor;
import io.kestrel.aot.mapping.Mapper;
import io.kestrel.aot.mapping.Mapping;
import io.kestrel.mapping.RecordMapper;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.Compiler;
import com.google.testing.compile.JavaFileObjects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

public class MapperAotExtensionTest {

  public enum Status {
    DRAFT,
    PUBLISHED
  }

  public record Author(String name) {}

  public record SourceNote(
      long id,
      String title,
      @Nullable Author author,
      Optional<String> tag,
      String internalSecret) {}

  public record TargetNote(
      long id,
      String headline,
      @Nullable String authorName,
      @Nullable String tag,
      Optional<String> titleCopy,
      @Nullable String ignoredNote,
      Optional<String> ignoredOpt,
      Status status,
      BigDecimal price,
      UUID ref,
      Instant createdAt,
      LocalDate publishDate,
      LocalDateTime updatedAt,
      Duration ttl,
      int version,
      boolean active,
      long views,
      double score,
      float weight,
      short rank,
      byte flags,
      Optional<Integer> boxedInt,
      String fallbackText) {}

  public record InlineInnerSrc(String code) {}

  public record InlineInnerTgt(String code) {}

  public record InlineOuterSrc(
      InlineInnerSrc inner, List<InlineInnerSrc> items, Set<InlineInnerSrc> tags) {}

  public record InlineOuterTgt(
      InlineInnerTgt inner, List<InlineInnerTgt> items, Set<InlineInnerTgt> tags) {}

  public record CreateCmd(String title) {}

  public record CreatedDto(long id, String title, int code) {}

  @Mapper
  public interface FullTestMapper extends RecordMapper<SourceNote, TargetNote> {

    @Override
    @Mapping(target = "headline", source = "title")
    @Mapping(target = "authorName", source = "author.name")
    @Mapping(target = "titleCopy", source = "title")
    @Mapping(target = "ignoredNote", ignore = true)
    @Mapping(target = "ignoredOpt", ignore = true)
    @Mapping(target = "status", constant = "PUBLISHED")
    @Mapping(target = "price", constant = "12.50")
    @Mapping(target = "ref", constant = "11111111-1111-1111-1111-111111111111")
    @Mapping(target = "createdAt", constant = "2026-01-01T00:00:00Z")
    @Mapping(target = "publishDate", constant = "2026-01-01")
    @Mapping(target = "updatedAt", constant = "2026-01-01T10:15:30")
    @Mapping(target = "ttl", constant = "PT5M")
    @Mapping(target = "version", constant = "3")
    @Mapping(target = "active", constant = "true")
    @Mapping(target = "views", constant = "99")
    @Mapping(target = "score", constant = "4.5")
    @Mapping(target = "weight", constant = "1.5")
    @Mapping(target = "rank", constant = "2")
    @Mapping(target = "flags", constant = "7")
    @Mapping(target = "boxedInt", constant = "42")
    @Mapping(target = "fallbackText", source = "tag", defaultExpression = "\"default-tag\"")
    TargetNote map(SourceNote source);

    @Override
    List<TargetNote> mapList(@Nullable List<SourceNote> sources);

    @Override
    Set<TargetNote> mapSet(@Nullable Set<SourceNote> sources);

    @Override
    Optional<TargetNote> mapOptional(Optional<SourceNote> source);

    InlineOuterTgt mapInline(InlineOuterSrc src);

    List<InlineInnerTgt> liftRecordsDirectly(List<InlineInnerSrc> items);

    Set<String> identitySet(Set<String> values);

    @Mapping(target = "code", defaultExpression = "201")
    CreatedDto combine(long id, CreateCmd cmd);
  }

  @Test
  void compilesAndExecutesSingleMultiContainerOptionalAndConstantMappings() throws Exception {
    Compilation compilation =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(
                JavaFileObjects.forSourceString(
                    "io.kestrel.aot.features.mapping.SampleApp",
                    """
                    package io.kestrel.aot.features.mapping;
                    import io.kestrel.aot.annotations.Kestrel;
                    @Kestrel
                    public class SampleApp {
                      public SampleApp(MapperAotExtensionTest.FullTestMapper mapper) {}
                    }
                    """));
    assertThat(compilation).succeeded();
    // Compile the test mapper interface directly via source file as well
    JavaFileObject mapperSrc =
        JavaFileObjects.forSourceString(
            "com.example.DemoMapper",
            """
            package com.example;
            import io.kestrel.aot.features.mapping.MapperAotExtensionTest.*;
            import io.kestrel.aot.mapping.Mapper;
            import io.kestrel.aot.mapping.Mapping;
            import io.kestrel.mapping.RecordMapper;
            import java.util.*;
            @Mapper
            public interface DemoMapper extends RecordMapper<SourceNote, TargetNote> {
              @Override
              @Mapping(target = "headline", source = "title")
              @Mapping(target = "authorName", source = "author.name")
              @Mapping(target = "titleCopy", source = "title")
              @Mapping(target = "ignoredNote", ignore = true)
              @Mapping(target = "ignoredOpt", ignore = true)
              @Mapping(target = "status", constant = "PUBLISHED")
              @Mapping(target = "price", constant = "12.50")
              @Mapping(target = "ref", constant = "11111111-1111-1111-1111-111111111111")
              @Mapping(target = "createdAt", constant = "2026-01-01T00:00:00Z")
              @Mapping(target = "publishDate", constant = "2026-01-01")
              @Mapping(target = "updatedAt", constant = "2026-01-01T10:15:30")
              @Mapping(target = "ttl", constant = "PT5M")
              @Mapping(target = "version", constant = "3")
              @Mapping(target = "active", constant = "true")
              @Mapping(target = "views", constant = "99")
              @Mapping(target = "score", constant = "4.5")
              @Mapping(target = "weight", constant = "1.5")
              @Mapping(target = "rank", constant = "2")
              @Mapping(target = "flags", constant = "7")
              @Mapping(target = "boxedInt", constant = "42")
              @Mapping(target = "fallbackText", source = "tag", defaultExpression = "\\"fallback\\"")
              TargetNote map(SourceNote source);
              List<TargetNote> mapList(List<SourceNote> sources);
              Set<TargetNote> mapSet(Set<SourceNote> sources);
              Optional<TargetNote> mapOptional(Optional<SourceNote> source);
              InlineOuterTgt mapInline(InlineOuterSrc src);
              List<InlineInnerTgt> liftRecordsDirectly(List<InlineInnerSrc> items);
              Set<String> identitySet(Set<String> values);
              @Mapping(target = "code", defaultExpression = "201")
              CreatedDto combine(long id, CreateCmd cmd);
            }
            """);
    Compilation demoComp =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(mapperSrc);
    assertThat(demoComp).succeeded();

    verifyCompiledDemoMapper(new CompilationClassLoader(demoComp));
  }

  @SuppressWarnings("NullAway")
  private static void verifyCompiledDemoMapper(ClassLoader cl) throws Exception {
    Class<?> implClass = cl.loadClass("com.example.DemoMapper_Impl");
    @SuppressWarnings("unchecked")
    RecordMapper<SourceNote, TargetNote> instance =
        (RecordMapper<SourceNote, TargetNote>) implClass.getField("INSTANCE").get(null);

    assertThat(instance.map(null)).isNull();
    SourceNote src =
        new SourceNote(10L, "Hello", new Author("Alice"), Optional.of("news"), "secret");
    TargetNote tgt = instance.map(src);
    assertThat(tgt.headline()).isEqualTo("Hello");
    assertThat(tgt.authorName()).isEqualTo("Alice");
    assertThat(tgt.tag()).isEqualTo("news");
    assertThat(tgt.titleCopy()).contains("Hello");
    assertThat(tgt.ignoredNote()).isNull();
    assertThat(tgt.ignoredOpt()).isEmpty();
    assertThat(tgt.status()).isEqualTo(Status.PUBLISHED);
    assertThat(tgt.price()).isEqualByComparingTo("12.50");
    assertThat(tgt.boxedInt()).contains(42);
    assertThat(tgt.fallbackText()).isEqualTo("news");

    SourceNote nullAuthor = new SourceNote(11L, "NoAuth", null, Optional.empty(), "secret");
    TargetNote tgtNull = instance.map(nullAuthor);
    assertThat(tgtNull.authorName()).isNull();
    assertThat(tgtNull.tag()).isNull();

    Object demoMapper = implClass.getConstructor().newInstance();
    assertThat(implClass.getMethod("mapList", List.class).invoke(demoMapper, List.of(src)))
        .isEqualTo(List.of(tgt));
    assertThat(implClass.getMethod("mapSet", Set.class).invoke(demoMapper, Set.of(src)))
        .isEqualTo(Set.of(tgt));
    assertThat(
            implClass.getMethod("mapOptional", Optional.class).invoke(demoMapper, Optional.of(src)))
        .isEqualTo(Optional.of(tgt));
    assertThat(
            implClass.getMethod("mapOptional", Optional.class).invoke(demoMapper, Optional.empty()))
        .isEqualTo(Optional.empty());
    assertThat(
            implClass
                .getMethod("combine", long.class, CreateCmd.class)
                .invoke(demoMapper, 5L, new CreateCmd("T")))
        .isEqualTo(new CreatedDto(5L, "T", 201));
    assertThatThrownBy(
            () ->
                implClass
                    .getMethod("combine", long.class, CreateCmd.class)
                    .invoke(demoMapper, 5L, null))
        .hasCauseInstanceOf(NullPointerException.class);
    assertThat(
            implClass
                .getMethod("mapInline", InlineOuterSrc.class)
                .invoke(
                    demoMapper,
                    new InlineOuterSrc(
                        new InlineInnerSrc("c1"),
                        List.of(new InlineInnerSrc("c2")),
                        Set.of(new InlineInnerSrc("c3")))))
        .isEqualTo(
            new InlineOuterTgt(
                new InlineInnerTgt("c1"),
                List.of(new InlineInnerTgt("c2")),
                Set.of(new InlineInnerTgt("c3"))));
  }

  @Test
  void wiresCollaboratorMapperAndSingletonControllerInKestrelApp() {
    JavaFileObject helper =
        JavaFileObjects.forSourceString(
            "com.example.SlugHelper",
            """
            package com.example;
            import io.kestrel.aot.annotations.Singleton;
            @Singleton
            public class SlugHelper {
              public String slugify(String title) { return title.toLowerCase(); }
            }
            """);
    JavaFileObject mapper =
        JavaFileObjects.forSourceString(
            "com.example.ArticleMapper",
            """
            package com.example;
            import io.kestrel.aot.mapping.Mapper;
            import io.kestrel.aot.mapping.Mapping;
            import java.util.List;
            import java.util.Optional;
            @Mapper(uses = SlugHelper.class)
            public interface ArticleMapper {
              record Src(String title, Optional<String> subtitle, Optional<String> slugSrc, int count) {}
              record Dst(String slug, String subtitle, Optional<String> slugFromHelper, Optional<Integer> count) {}
              @Mapping(target = "slug", source = "title")
              @Mapping(target = "slugFromHelper", source = "slugSrc")
              Dst toDst(Src src);
              List<Dst> toDstList(List<Src> list);
              default String wrap(String s) { return s; }
            }
            """);
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.App",
            """
            package com.example;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.aot.annotations.Path;
            @Kestrel
            public class App {
              @Path("/articles")
              public static class Controller {
                private final ArticleMapper mapper;
                public Controller(ArticleMapper mapper) { this.mapper = mapper; }
                @Get public String ok() { return mapper.getClass().getSimpleName(); }
              }
            }
            """);
    Compilation compilation =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(helper, mapper, app);
    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("com.example.ArticleMapper_Impl")
        .contentsAsUtf8String()
        .contains("@Inject");
    assertThat(compilation)
        .generatedSourceFile("com.example.App_AotApplication")
        .contentsAsUtf8String()
        .contains("new ArticleMapper_Impl(");
  }

  private static final class CompilationClassLoader extends ClassLoader {
    private final Map<String, byte[]> classes = new LinkedHashMap<>();

    CompilationClassLoader(Compilation compilation) throws IOException {
      for (JavaFileObject file : compilation.generatedFiles()) {
        if (file.getKind() == JavaFileObject.Kind.CLASS) {
          String raw = file.getName();
          String prefix = "/CLASS_OUTPUT/";
          String classPath = raw.startsWith(prefix) ? raw.substring(prefix.length()) : raw;
          String binaryName = classPath.replace('/', '.').replaceAll("\\.class$", "");
          try (InputStream in = file.openInputStream()) {
            classes.put(binaryName, in.readAllBytes());
          }
        }
      }
    }

    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
      byte[] bytes = classes.get(name);
      if (bytes != null) {
        return defineClass(name, bytes, 0, bytes.length);
      }
      return super.findClass(name);
    }
  }
}
