package io.kestrel.aot;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeMirror;
import javax.tools.JavaFileObject;

import io.kestrel.aot.annotations.Body;
import io.kestrel.aot.annotations.CookieParam;
import io.kestrel.aot.annotations.HeaderParam;
import io.kestrel.aot.annotations.PathParam;
import io.kestrel.aot.annotations.QueryParam;
import io.kestrel.aot.api.MediaGenerator;
import io.kestrel.aot.api.ParameterValidatorGenerator;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.TypeSpec;
import org.jspecify.annotations.Nullable;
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
    ProcessingEnvironment env = mock(ProcessingEnvironment.class);
    ParameterValidatorGenerator validator =
        (param, argName, typeBuilder) -> Optional.of(CodeBlock.of("validate($L);\n", argName));
    RouteParameterCodegen codegen = new RouteParameterCodegen(env, List.of(validator), List.of());

    VariableElement pathParam = mockParam("id", "java.lang.String", PathParam.class, "id");
    VariableElement queryParam = mockParam("q", "java.lang.String", QueryParam.class, "q");
    VariableElement headerParam =
        mockParam("tenant", "java.lang.String", HeaderParam.class, "X-Tenant");
    VariableElement cookieParam = mockParam("sid", "java.lang.String", CookieParam.class, "sid");
    VariableElement bodyParam = mockParam("payload", "com.example.Payload", Body.class, null);
    VariableElement reqParam = mockParam("request", "io.kestrel.KestrelRequest", null, null);
    VariableElement resParam = mockParam("response", "io.kestrel.KestrelResponse", null, null);

    ExecutableElement method = mock(ExecutableElement.class);
    when(method.getParameters())
        .thenAnswer(
            inv ->
                List.of(
                    pathParam,
                    queryParam,
                    headerParam,
                    cookieParam,
                    bodyParam,
                    reqParam,
                    resParam));

    MediaGenerator mediaGen = mock(MediaGenerator.class);
    when(mediaGen.generateRead(any(), any(), any()))
        .thenReturn(CodeBlock.of("req.body(PAYLOAD_ADAPTER)"));
    MediaContext mediaCtx = new MediaContext();
    mediaCtx.typeToField.put("com.example.Payload", "PAYLOAD_ADAPTER");
    mediaCtx.typeToGenerator.put("com.example.Payload", mediaGen);

    CodeBlock.Builder body = CodeBlock.builder();
    List<String> args = new ArrayList<>();
    boolean needsConfig =
        codegen.processParameters(
            body, args, method, mediaCtx, Map.of(), TypeSpec.classBuilder("Dummy"));

    assertThat(needsConfig).isFalse();
    assertThat(args).containsExactly("id", "q", "tenant", "sid", "payload", "req", "res");
    assertThat(body.build().toString())
        .contains("validate(id);")
        .contains("validate(q);")
        .contains("validate(tenant);")
        .contains("validate(sid);")
        .contains("validate(payload);");
  }

  @SuppressWarnings("unchecked")
  private static <A extends java.lang.annotation.Annotation> VariableElement mockParam(
      String name, String typeName, @Nullable Class<A> annoClass, @Nullable String annoValue) {
    VariableElement param = mock(VariableElement.class);
    javax.lang.model.element.Name simpleName = mock(javax.lang.model.element.Name.class);
    when(simpleName.toString()).thenReturn(name);
    when(param.getSimpleName()).thenReturn(simpleName);

    TypeMirror typeMirror = mock(TypeMirror.class);
    when(typeMirror.toString()).thenReturn(typeName);
    when(typeMirror.getKind()).thenReturn(javax.lang.model.type.TypeKind.DECLARED);
    when(typeMirror.accept(any(), any()))
        .thenReturn(com.palantir.javapoet.ClassName.bestGuess(typeName));
    when(param.asType()).thenReturn(typeMirror);

    if (annoClass == PathParam.class) {
      PathParam ann = mock(PathParam.class);
      when(ann.value()).thenReturn(annoValue);
      when(param.getAnnotation(PathParam.class)).thenReturn(ann);
    } else if (annoClass == QueryParam.class) {
      QueryParam ann = mock(QueryParam.class);
      when(ann.value()).thenReturn(annoValue);
      when(param.getAnnotation(QueryParam.class)).thenReturn(ann);
    } else if (annoClass == HeaderParam.class) {
      HeaderParam ann = mock(HeaderParam.class);
      when(ann.value()).thenReturn(annoValue);
      when(param.getAnnotation(HeaderParam.class)).thenReturn(ann);
    } else if (annoClass == CookieParam.class) {
      CookieParam ann = mock(CookieParam.class);
      when(ann.value()).thenReturn(annoValue);
      when(param.getAnnotation(CookieParam.class)).thenReturn(ann);
    } else if (annoClass == Body.class) {
      when(param.getAnnotation(Body.class)).thenReturn(mock(Body.class));
    }
    return param;
  }
}
