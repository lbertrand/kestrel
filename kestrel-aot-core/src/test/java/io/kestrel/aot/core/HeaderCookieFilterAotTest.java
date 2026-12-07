package io.kestrel.aot.core;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.tools.JavaFileObject;

import io.kestrel.aot.api.MediaGenerator;
import io.kestrel.aot.api.ParameterValidatorGenerator;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.TypeSpec;
import org.junit.jupiter.api.Test;

class HeaderCookieFilterAotTest {

  private Compilation compileSources(JavaFileObject... sources) {
    return javac()
        .withOptions("-implicit:none")
        .withProcessors(new KestrelAotProcessor())
        .compile(sources);
  }

  @Test
  void generatesHeaderAndCookieParamLookupsInRouteProvider() throws Exception {
    JavaFileObject routes =
        JavaFileObjects.forSourceLines(
            "com.example.HeaderCookieRoutes",
            "package com.example;",
            "import io.kestrel.aot.annotations.CookieParam;",
            "import io.kestrel.aot.annotations.Get;",
            "import io.kestrel.aot.annotations.HeaderParam;",
            "import io.kestrel.aot.annotations.Path;",
            "import java.util.Optional;",
            "@Path(\"/meta\")",
            "public class HeaderCookieRoutes {",
            "  @Get",
            "  public String inspect(",
            "      @HeaderParam(\"X-Tenant\") String tenant,",
            "      @HeaderParam(\"X-Retry\") int retry,",
            "      @CookieParam(\"sid\") Optional<String> sid,",
            "      @CookieParam(\"flag\") boolean flag) {",
            "    return tenant + \":\" + retry + \":\" + sid.orElse(\"none\") + \":\" + flag;",
            "  }",
            "}");

    Compilation compilation = compileSources(routes);
    assertThat(compilation).succeeded();

    String generated =
        compilation
            .generatedSourceFile("com.example.HeaderCookieRoutes_RouteProvider")
            .orElseThrow()
            .getCharContent(false)
            .toString();

    assertThat(generated)
        .contains("req.header(\"X-Tenant\", String.class).orElse(null)")
        .contains("req.header(\"X-Retry\", Integer.class).orElseThrow()")
        .contains("req.cookie(\"sid\", String.class)")
        .contains("req.cookie(\"flag\", Boolean.class).orElseThrow()");
  }

  @Test
  void wiresOrderedAndPathScopedAotFiltersWithDi() throws Exception {
    JavaFileObject app =
        JavaFileObjects.forSourceLines(
            "com.example.FilterApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "@Kestrel public class FilterApp {}");

    JavaFileObject dep =
        JavaFileObjects.forSourceLines(
            "com.example.AuditTag",
            "package com.example;",
            "import io.kestrel.aot.annotations.Singleton;",
            "@Singleton public class AuditTag { public String tag() { return \"ok\"; } }");

    JavaFileObject secondFilter =
        JavaFileObjects.forSourceLines(
            "com.example.ScopedAuditFilter",
            "package com.example;",
            "import io.kestrel.FilterChain;",
            "import io.kestrel.KestrelFilter;",
            "import io.kestrel.KestrelRequest;",
            "import io.kestrel.KestrelResponse;",
            "import io.kestrel.aot.annotations.Filter;",
            "@Filter(path = \"/api/*\", order = 10)",
            "public class ScopedAuditFilter implements KestrelFilter {",
            "  private final AuditTag tag;",
            "  public ScopedAuditFilter(AuditTag tag) { this.tag = tag; }",
            "  @Override public void filter(KestrelRequest req, KestrelResponse res, FilterChain chain) {",
            "    res.header(\"X-Tag\", tag.tag());",
            "    chain.next();",
            "  }",
            "}");

    JavaFileObject firstFilter =
        JavaFileObjects.forSourceLines(
            "com.example.EarlyGlobalFilter",
            "package com.example;",
            "import io.kestrel.FilterChain;",
            "import io.kestrel.KestrelFilter;",
            "import io.kestrel.KestrelRequest;",
            "import io.kestrel.KestrelResponse;",
            "import io.kestrel.aot.annotations.Filter;",
            "@Filter(order = -5)",
            "public class EarlyGlobalFilter implements KestrelFilter {",
            "  @Override public void filter(KestrelRequest req, KestrelResponse res, FilterChain chain) {",
            "    chain.next();",
            "  }",
            "}");

    JavaFileObject alphaFilter =
        JavaFileObjects.forSourceLines(
            "com.example.AlphaOrderFilter",
            "package com.example;",
            "import io.kestrel.FilterChain;",
            "import io.kestrel.KestrelFilter;",
            "import io.kestrel.KestrelRequest;",
            "import io.kestrel.KestrelResponse;",
            "import io.kestrel.aot.annotations.Filter;",
            "@Filter",
            "public class AlphaOrderFilter implements KestrelFilter {",
            "  @Override public void filter(KestrelRequest req, KestrelResponse res, FilterChain chain) {",
            "    chain.next();",
            "  }",
            "}");

    JavaFileObject zetaFilter =
        JavaFileObjects.forSourceLines(
            "com.example.ZetaOrderFilter",
            "package com.example;",
            "import io.kestrel.FilterChain;",
            "import io.kestrel.KestrelFilter;",
            "import io.kestrel.KestrelRequest;",
            "import io.kestrel.KestrelResponse;",
            "import io.kestrel.aot.annotations.Filter;",
            "@Filter",
            "public class ZetaOrderFilter implements KestrelFilter {",
            "  @Override public void filter(KestrelRequest req, KestrelResponse res, FilterChain chain) {",
            "    chain.next();",
            "  }",
            "}");

    Compilation compilation =
        compileSources(app, dep, secondFilter, firstFilter, zetaFilter, alphaFilter);
    assertThat(compilation).succeeded();

    String generated =
        compilation
            .generatedSourceFile("com.example.FilterApp_AotApplication")
            .orElseThrow()
            .getCharContent(false)
            .toString();

    int earlyIdx = generated.indexOf("builder.filter(bean2)");
    int alphaIdx = generated.indexOf("builder.filter(bean0)");
    int zetaIdx = generated.indexOf("builder.filter(bean4)");
    int scopedIdx = generated.indexOf("builder.filter(\"/api/*\", bean3)");
    assertThat(earlyIdx).isGreaterThan(-1);
    assertThat(alphaIdx).isGreaterThan(earlyIdx);
    assertThat(zetaIdx).isGreaterThan(alphaIdx);
    assertThat(scopedIdx).isGreaterThan(zetaIdx);
  }

  @Test
  void rejectsInvalidFilterClassesAtCompileTime() {
    JavaFileObject notAFilter =
        JavaFileObjects.forSourceLines(
            "com.example.NotAFilter",
            "package com.example;",
            "import io.kestrel.aot.annotations.Filter;",
            "@Filter public class NotAFilter {}");

    JavaFileObject abstractFilter =
        JavaFileObjects.forSourceLines(
            "com.example.AbstractFilter",
            "package com.example;",
            "import io.kestrel.KestrelFilter;",
            "import io.kestrel.aot.annotations.Filter;",
            "@Filter public abstract class AbstractFilter implements KestrelFilter {}");

    JavaFileObject blankPathFilter =
        JavaFileObjects.forSourceLines(
            "com.example.BlankPathFilter",
            "package com.example;",
            "import io.kestrel.FilterChain;",
            "import io.kestrel.KestrelFilter;",
            "import io.kestrel.KestrelRequest;",
            "import io.kestrel.KestrelResponse;",
            "import io.kestrel.aot.annotations.Filter;",
            "@Filter(path = \"   \")",
            "public class BlankPathFilter implements KestrelFilter {",
            "  @Override public void filter(KestrelRequest req, KestrelResponse res, FilterChain chain) {",
            "    chain.next();",
            "  }",
            "}");

    Compilation badType = compileSources(notAFilter);
    assertThat(badType).failed();
    assertThat(badType).hadErrorContaining("@Filter class must implement io.kestrel.KestrelFilter");

    Compilation abstractComp = compileSources(abstractFilter);
    assertThat(abstractComp).failed();

    Compilation blankPath = compileSources(blankPathFilter);
    assertThat(blankPath).failed();
    assertThat(blankPath).hadErrorContaining("@Filter(path) must not be blank");
  }

  @Test
  void routeParameterCodegenInvokesValidatorsAndBindsAllParamKinds() {
    JavaFileObject sample =
        JavaFileObjects.forSourceLines(
            "com.example.SampleEndpoint",
            "package com.example;",
            "import io.kestrel.KestrelRequest;",
            "import io.kestrel.KestrelResponse;",
            "import io.kestrel.aot.annotations.*;",
            "public class SampleEndpoint {",
            "  public static class Payload {}",
            "  public void handle(",
            "      @PathParam(\"id\") String id,",
            "      @QueryParam(\"q\") String q,",
            "      @HeaderParam(\"X-Tenant\") String tenant,",
            "      @CookieParam(\"sid\") String sid,",
            "      @Body Payload payload,",
            "      KestrelRequest request,",
            "      KestrelResponse response) {}",
            "}");

    ParameterValidatorGenerator validator =
        (param, argName, typeBuilder) -> Optional.of(CodeBlock.of("validate($L);\n", argName));
    MediaGenerator mediaGen =
        new MediaGenerator() {
          @Override
          public void init(ProcessingEnvironment processingEnv) {}

          @Override
          public boolean supports(
              TypeMirror type, List<? extends javax.lang.model.element.AnnotationMirror> annos) {
            return true;
          }

          @Override
          public Optional<com.palantir.javapoet.FieldSpec> generateStaticField(
              String suggestedFieldName, TypeMirror type) {
            return Optional.empty();
          }

          @Override
          public CodeBlock generateRead(
              String fieldName, String requestVarName, TypeMirror targetType) {
            return CodeBlock.of("req.body(PAYLOAD_ADAPTER)");
          }

          @Override
          public CodeBlock generateWrite(
              String fieldName, String responseVarName, CodeBlock valueExpression) {
            return CodeBlock.of("");
          }
        };

    var processor =
        new AbstractProcessor() {
          @Override
          public Set<String> getSupportedAnnotationTypes() {
            return Set.of("*");
          }

          @Override
          public SourceVersion getSupportedSourceVersion() {
            return SourceVersion.latestSupported();
          }

          @Override
          public boolean process(
              Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
            if (roundEnv.processingOver()) {
              return false;
            }
            TypeElement endpoint =
                processingEnv.getElementUtils().getTypeElement("com.example.SampleEndpoint");
            ExecutableElement method =
                ElementFilter.methodsIn(endpoint.getEnclosedElements()).getFirst();
            RouteParameterCodegen codegen =
                new RouteParameterCodegen(processingEnv, List.of(validator), List.of());
            MediaContext mediaCtx = new MediaContext();
            mediaCtx.typeToField.put("com.example.SampleEndpoint.Payload", "PAYLOAD_ADAPTER");
            mediaCtx.typeToGenerator.put("com.example.SampleEndpoint.Payload", mediaGen);

            CodeBlock.Builder body = CodeBlock.builder();
            List<String> args = new ArrayList<>();
            boolean needsConfig =
                codegen.processParameters(
                    body, args, method, mediaCtx, Map.of(), TypeSpec.classBuilder("Dummy"));

            assertThat(needsConfig).isFalse();
            assertThat(args)
                .containsExactly(
                    "kestrelParam_id",
                    "kestrelParam_q",
                    "kestrelParam_tenant",
                    "kestrelParam_sid",
                    "kestrelParam_payload",
                    "req",
                    "res");
            assertThat(body.build().toString())
                .contains("validate(kestrelParam_id);")
                .contains("validate(kestrelParam_q);")
                .contains("validate(kestrelParam_tenant);")
                .contains("validate(kestrelParam_sid);")
                .contains("validate(kestrelParam_payload);");
            return false;
          }
        };

    assertThat(javac().withProcessors(processor).compile(sample)).succeeded();
  }
}
