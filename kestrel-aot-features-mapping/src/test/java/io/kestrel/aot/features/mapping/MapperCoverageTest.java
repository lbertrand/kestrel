package io.kestrel.aot.features.mapping;

import static com.google.testing.compile.CompilationSubject.assertThat;

import javax.tools.JavaFileObject;

import io.kestrel.aot.core.KestrelAotProcessor;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.Compiler;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class MapperCoverageTest {

  @Test
  void coversBoxedConstantsOptionalConversionsAndCollaboratorContainers() {
    JavaFileObject helper =
        JavaFileObjects.forSourceString(
            "com.example.ConvHelper",
            """
            package com.example;
            import io.kestrel.aot.annotations.Singleton;
            @Singleton
            public class ConvHelper {
              public Integer parse(String s) { return Integer.valueOf(s); }
            }
            """);
    JavaFileObject mapper =
        JavaFileObjects.forSourceString(
            "com.example.RichMapper",
            """
            package com.example;
            import io.kestrel.aot.mapping.Mapper;
            import io.kestrel.aot.mapping.Mapping;
            import java.util.List;
            import java.util.Optional;
            @Mapper(uses = ConvHelper.class)
            public interface RichMapper {
              record BoxedOut(
                  Boolean b, Integer i, Long l, Double d, Float f, Short s, Byte bt, boolean primFalse) {}
              record In(
                  Optional<String> optStr,
                  Optional<String> sameOpt,
                  String rawStr,
                  Optional<Integer> optInt,
                  int primInt) {}
              record Out(
                  Integer unwrappedViaDelegate,
                  Optional<Integer> optConverted,
                  Optional<String> sameOpt,
                  Optional<Integer> wrappedViaDelegate,
                  int primWithDefault,
                  Optional<Integer> primBoxed) {}

              @Mapping(target = "b", constant = "false")
              @Mapping(target = "i", constant = "1")
              @Mapping(target = "l", constant = "2")
              @Mapping(target = "d", constant = "3.5")
              @Mapping(target = "f", constant = "1.5")
              @Mapping(target = "s", constant = "4")
              @Mapping(target = "bt", constant = "5")
              @Mapping(target = "primFalse", constant = "false")
              BoxedOut constants(String dummy);

              @Mapping(target = "unwrappedViaDelegate", source = "optStr")
              @Mapping(target = "optConverted", source = "optStr")
              @Mapping(target = "wrappedViaDelegate", source = "rawStr")
              @Mapping(target = "primWithDefault", source = "optInt", defaultExpression = "0")
              @Mapping(target = "primBoxed", source = "primInt")
              Out conversions(In in);

              List<Integer> liftViaCollaborator(List<String> items);
            }
            """);
    Compilation compilation =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(helper, mapper);
    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("com.example.RichMapper_Impl")
        .contentsAsUtf8String()
        .contains("this.collaborator0.parse(kestrelItem)");
  }

  @Test
  void coversSelfDelegatesDeepPathsContainerFieldsAndPrimitiveSingleParam() {
    JavaFileObject helper =
        JavaFileObjects.forSourceString(
            "com.example.HelperBean",
            """
            package com.example;
            import io.kestrel.aot.annotations.Singleton;
            @Singleton
            public class HelperBean {
              private String hidden(String s) { return s; }
              public Integer parse(String s) { return Integer.valueOf(s); }
            }
            """);
    JavaFileObject mapper =
        JavaFileObjects.forSourceString(
            "com.example.DeepMapper",
            """
            package com.example;
            import io.kestrel.aot.mapping.*;
            import java.util.*;
            @Mapper(uses = HelperBean.class)
            public interface DeepMapper {
              record InnerSrc(String code) {}
              record InnerTgt(String code) {}
              record AddrB(String zip) {}
              record AddrA(AddrB b) {}
              record DeepIn(InnerSrc inner, Optional<InnerSrc> optInner, List<String> nums, Set<String> numSet, AddrA a) {}
              record DeepOut(InnerTgt inner, Optional<InnerTgt> optInner, List<Integer> nums, Set<Integer> numSet, String zip) {}
              record Req(String title) {}
              record MultiOut(long id, String title) {}
              record IdDto(long id) {}
              record NameDto(String name) {}

              InnerTgt toInner(InnerSrc s);
              @Mapping(target = "zip", source = "a.b.zip")
              DeepOut mapDeep(DeepIn in);
              @Mapping(target = "id", source = "id")
              @Mapping(target = "title", source = "req.title")
              MultiOut combineExplicit(long id, Req req);
              IdDto fromId(long id);
              NameDto fromName(String name);
              static String util(String s) { return s; }
            }
            """);
    Compilation compilation =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(helper, mapper);
    assertThat(compilation).succeeded();
  }

  @Test
  void coversAdditionalOptionalContainerAndCycleErrors() {
    assertFails(
        "com.example.OptToOptErr",
        """
        package com.example;
        import io.kestrel.aot.mapping.*;
        import java.util.Optional;
        @Mapper public interface OptToOptErr {
          record In(Optional<String> a) {}
          record Out(Optional<Integer> a) {}
          Out map(In in);
        }
        """,
        "Incompatible Optional types");
    assertFails(
        "com.example.OptUnwrapErr",
        """
        package com.example;
        import io.kestrel.aot.mapping.*;
        import java.util.Optional;
        @Mapper public interface OptUnwrapErr {
          record In(Optional<String> a) {}
          record Out(Integer a) {}
          Out map(In in);
        }
        """,
        "Cannot unwrap Optional");
    assertFails(
        "com.example.WrapOptErr",
        """
        package com.example;
        import io.kestrel.aot.mapping.*;
        import java.util.Optional;
        @Mapper public interface WrapOptErr {
          record In(String a) {}
          record Out(Optional<Integer> a) {}
          Out map(In in);
        }
        """,
        "Cannot wrap");
    assertFails(
        "com.example.ContainerFieldErr",
        """
        package com.example;
        import io.kestrel.aot.mapping.*;
        import java.util.*;
        @Mapper public interface ContainerFieldErr {
          record In(List<String> a, List<String> b) {}
          record Out(List<Integer> a, Set<String> b) {}
          Out map(In in);
        }
        """,
        "Incompatible types");
  }

  @Test
  void coversUnresolvedSinglePathCycleAndConstantErrors() {
    assertFails(
        "com.example.SingleSegErr",
        """
        package com.example;
        import io.kestrel.aot.mapping.*;
        @Mapper public interface SingleSegErr {
          record In(String a) {}
          record Out(String a) {}
          @Mapping(target = "a", source = "nope") Out map(In in);
        }
        """,
        "Unresolved @Mapping source path");
    assertFails(
        "com.example.CycleErr",
        """
        package com.example;
        import io.kestrel.aot.mapping.*;
        @Mapper public interface CycleErr {
          record NodeA(NodeA next) {}
          record NodeB(NodeB next) {}
          record OuterA(NodeA node) {}
          record OuterB(NodeB node) {}
          OuterB map(OuterA a);
        }
        """,
        "Cyclic nested record mapping detected");
    assertFails(
        "com.example.BoxedConstErr",
        """
        package com.example;
        import io.kestrel.aot.mapping.*;
        @Mapper public interface BoxedConstErr {
          record In(String a) {}
          record Out(Integer a) {}
          @Mapping(target = "a", constant = "abc") Out map(In in);
        }
        """,
        "Invalid constant");
    assertFails(
        "com.example.TemporalConstErr",
        """
        package com.example;
        import io.kestrel.aot.mapping.*;
        import java.time.Instant;
        @Mapper public interface TemporalConstErr {
          record In(String a) {}
          record Out(Instant a) {}
          @Mapping(target = "a", constant = "bad-instant") Out map(In in);
        }
        """,
        "Invalid constant");
    assertFails(
        "com.example.CharConstErr",
        """
        package com.example;
        import io.kestrel.aot.mapping.*;
        @Mapper public interface CharConstErr {
          record In(String a) {}
          record Out(char a) {}
          @Mapping(target = "a", constant = "a") Out map(In in);
        }
        """,
        "Unsupported primitive constant type");
  }

  private static void assertFails(String fqcn, String source, String expectedError) {
    Compilation compilation =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(JavaFileObjects.forSourceString(fqcn, source));
    assertThat(compilation).failed();
    assertThat(compilation).hadErrorContaining(expectedError);
  }
}
