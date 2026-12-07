package io.kestrel.aot.features.mapping;

import static com.google.testing.compile.CompilationSubject.assertThat;

import io.kestrel.aot.core.KestrelAotProcessor;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.Compiler;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class MapperCompileErrorsTest {

  @Test
  void rejectsNonInterfaceZeroParamVoidAndNonRecordMethods() {
    assertFails(
        "com.example.ClassMapper",
        """
        package com.example;
        import io.kestrel.aot.mapping.Mapper;
        @Mapper
        public class ClassMapper {}
        """,
        "@Mapper can only be applied to interfaces");

    assertFails(
        "com.example.ZeroParamMapper",
        """
        package com.example;
        import io.kestrel.aot.mapping.Mapper;
        @Mapper
        public interface ZeroParamMapper {
          record Out(String a) {}
          Out build();
        }
        """,
        "must declare at least one parameter");

    assertFails(
        "com.example.VoidMapper",
        """
        package com.example;
        import io.kestrel.aot.mapping.Mapper;
        @Mapper
        public interface VoidMapper {
          void map(String a);
        }
        """,
        "must not return void");

    assertFails(
        "com.example.NonRecordMapper",
        """
        package com.example;
        import io.kestrel.aot.mapping.Mapper;
        @Mapper
        public interface NonRecordMapper {
          String map(String a);
        }
        """,
        "must return a Java record");
  }

  @Test
  void rejectsUnmappedAmbiguousAndInvalidMappingAnnotations() {
    assertFails(
        "com.example.UnmappedMapper",
        """
        package com.example;
        import io.kestrel.aot.mapping.Mapper;
        @Mapper
        public interface UnmappedMapper {
          record In(String a) {}
          record Out(String a, String missing) {}
          Out map(In in);
        }
        """,
        "Unmapped target component 'missing'");

    assertFails(
        "com.example.UnknownTargetMapper",
        """
        package com.example;
        import io.kestrel.aot.mapping.*;
        @Mapper
        public interface UnknownTargetMapper {
          record In(String a) {}
          record Out(String a) {}
          @Mapping(target = "nope", source = "a")
          Out map(In in);
        }
        """,
        "does not exist on record");

    assertFails(
        "com.example.DuplicateTargetMapper",
        """
        package com.example;
        import io.kestrel.aot.mapping.*;
        @Mapper
        public interface DuplicateTargetMapper {
          record In(String a) {}
          record Out(String a) {}
          @Mapping(target = "a", source = "a")
          @Mapping(target = "a", constant = "x")
          Out map(In in);
        }
        """,
        "Duplicate @Mapping for target 'a'");

    assertFails(
        "com.example.AmbiguousMapper",
        """
        package com.example;
        import io.kestrel.aot.mapping.Mapper;
        @Mapper
        public interface AmbiguousMapper {
          record A(String x) {}
          record B(String x) {}
          record Out(String x) {}
          Out map(A a, B b);
        }
        """,
        "Ambiguous component 'x'");
  }

  @Test
  void rejectsInvalidIgnoreConstantsTypesAndContainers() {
    assertFails(
        "com.example.IgnorePrimMapper",
        """
        package com.example;
        import io.kestrel.aot.mapping.*;
        @Mapper
        public interface IgnorePrimMapper {
          record In(String a) {}
          record Out(int a) {}
          @Mapping(target = "a", ignore = true)
          Out map(In in);
        }
        """,
        "cannot target primitive component");

    assertFails(
        "com.example.BadConstMapper",
        """
        package com.example;
        import io.kestrel.aot.mapping.*;
        @Mapper
        public interface BadConstMapper {
          record In(String a) {}
          record Out(int a) {}
          @Mapping(target = "a", constant = "not-an-int")
          Out map(In in);
        }
        """,
        "Invalid constant");

    assertFails(
        "com.example.BadTypeMapper",
        """
        package com.example;
        import io.kestrel.aot.mapping.*;
        @Mapper
        public interface BadTypeMapper {
          record In(String a) {}
          record Out(int a) {}
          Out map(In in);
        }
        """,
        "Incompatible types for target component 'a'");

    assertFails(
        "com.example.BadContainerMapper",
        """
        package com.example;
        import io.kestrel.aot.mapping.*;
        import java.util.List;
        @Mapper
        public interface BadContainerMapper {
          List<Integer> map(List<String> in);
        }
        """,
        "No element mapping found");

    assertFails(
        "com.example.OptionalToPrimMapper",
        """
        package com.example;
        import io.kestrel.aot.mapping.*;
        import java.util.Optional;
        @Mapper
        public interface OptionalToPrimMapper {
          record In(Optional<Integer> a) {}
          record Out(int a) {}
          Out map(In in);
        }
        """,
        "Cannot unwrap Optional to primitive component 'a'");
  }

  @Test
  void rejectsInvalidMappingAttributeCombinationsPathsAndConstants() {
    assertFails(
        "com.example.BlankTargetMapper",
        """
        package com.example;
        import io.kestrel.aot.mapping.*;
        @Mapper
        public interface BlankTargetMapper {
          record In(String a) {}
          record Out(String a) {}
          @Mapping(target = " ") Out map(In in);
        }
        """,
        "must not be blank");

    assertFails(
        "com.example.IgnoreWithSourceMapper",
        """
        package com.example;
        import io.kestrel.aot.mapping.*;
        @Mapper
        public interface IgnoreWithSourceMapper {
          record In(String a) {}
          record Out(String a) {}
          @Mapping(target = "a", ignore = true, source = "a") Out map(In in);
        }
        """,
        "cannot set source/constant/defaultExpression");

    assertFails(
        "com.example.ConstWithSourceMapper",
        """
        package com.example;
        import io.kestrel.aot.mapping.*;
        @Mapper
        public interface ConstWithSourceMapper {
          record In(String a) {}
          record Out(String a) {}
          @Mapping(target = "a", constant = "x", source = "a") Out map(In in);
        }
        """,
        "cannot combine with source or defaultExpression");
  }

  @Test
  void rejectsEmptyMappingsAndUnresolvedPaths() {
    assertFails(
        "com.example.EmptyMappingMapper",
        """
        package com.example;
        import io.kestrel.aot.mapping.*;
        @Mapper
        public interface EmptyMappingMapper {
          record In(String a) {}
          record Out(String a) {}
          @Mapping(target = "a") Out map(In in);
        }
        """,
        "must specify source, constant, defaultExpression, or ignore=true");

    assertFails(
        "com.example.BadPathMapper",
        """
        package com.example;
        import io.kestrel.aot.mapping.*;
        @Mapper
        public interface BadPathMapper {
          record In(String a) {}
          record Out(String a) {}
          @Mapping(target = "a", source = "missing.field") Out map(In in);
        }
        """,
        "Unresolved @Mapping source path");
  }

  @Test
  void rejectsInvalidConstantsAndContainerMappings() {
    assertFails(
        "com.example.ContainerWithMappingMapper",
        """
        package com.example;
        import io.kestrel.aot.mapping.*;
        import java.util.List;
        @Mapper
        public interface ContainerWithMappingMapper {
          @Mapping(target = "a", source = "b")
          List<String> map(List<String> in);
        }
        """,
        "not supported on container lifting methods");

    assertFails(
        "com.example.BadEnumConstMapper",
        """
        package com.example;
        import io.kestrel.aot.mapping.*;
        @Mapper
        public interface BadEnumConstMapper {
          enum Color { RED }
          record In(String a) {}
          record Out(Color c) {}
          @Mapping(target = "c", constant = "BLUE") Out map(In in);
        }
        """,
        "Unknown enum constant");

    assertFails(
        "com.example.BadBoolConstMapper",
        """
        package com.example;
        import io.kestrel.aot.mapping.*;
        @Mapper
        public interface BadBoolConstMapper {
          record In(String a) {}
          record Out(boolean b) {}
          @Mapping(target = "b", constant = "maybe") Out map(In in);
        }
        """,
        "Invalid constant");

    assertFails(
        "com.example.UnsupportedConstTypeMapper",
        """
        package com.example;
        import io.kestrel.aot.mapping.*;
        @Mapper
        public interface UnsupportedConstTypeMapper {
          record In(String a) {}
          record Out(Object o) {}
          @Mapping(target = "o", constant = "x") Out map(In in);
        }
        """,
        "Unsupported @Mapping constant type");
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
