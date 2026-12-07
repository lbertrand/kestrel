package io.kestrel.aot.core;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;

import java.io.File;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import javax.tools.JavaFileObject;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class ConfigPrefixAotExtensionTest {

  private List<File> getTestClasspath() {
    return Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
        .map(File::new)
        .collect(Collectors.toList());
  }

  @Test
  void shouldGenerateConfigReaderForAllTypesDefaultsOptionalsAndNestedRecords() {
    JavaFileObject tlsConfig =
        JavaFileObjects.forSourceLines(
            "com.example.TlsConfig",
            "package com.example;",
            "import io.kestrel.aot.annotations.DefaultValue;",
            "public record TlsConfig(",
            "    @DefaultValue(\"false\") boolean enabled,",
            "    @DefaultValue(\"none\") String mode) {}");

    JavaFileObject dbConfig =
        JavaFileObjects.forSourceLines(
            "com.example.DbConfig",
            "package com.example;",
            "import java.time.Duration;",
            "import java.util.List;",
            "import java.util.Optional;",
            "import io.kestrel.aot.annotations.ConfigPrefix;",
            "import io.kestrel.aot.annotations.DefaultValue;",
            "@ConfigPrefix(\"app.db\")",
            "public record DbConfig(",
            "    String url,",
            "    @DefaultValue(\"16\") int poolSize,",
            "    @DefaultValue(\"60000\") long maxLifetimeMs,",
            "    @DefaultValue(\"0.75\") double loadFactor,",
            "    @DefaultValue(\"true\") boolean enabled,",
            "    @DefaultValue(\"5s\") Duration connectTimeout,",
            "    @DefaultValue(\"read, write\") List<String> modes,",
            "    Optional<String> replicaUrl,",
            "    TlsConfig clientTls,",
            "    TlsConfig tls) {}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(tlsConfig, dbConfig);

    assertThat(compilation).succeeded();

    var dbReader =
        assertThat(compilation)
            .generatedSourceFile("com.example.DbConfig_ConfigReader")
            .contentsAsUtf8String();
    dbReader.contains("implements ConfigReader<DbConfig>");
    dbReader.contains("public static final String DEFAULT_PREFIX = \"app.db\";");
    dbReader.contains("public static DbConfig read(Config config)");
    dbReader.contains("Missing required configuration key: ");
    dbReader.contains(
        "scoped.getInt(\"pool-size\").or(() -> scoped.getInt(\"poolSize\")).orElse(16)");
    dbReader.contains("Duration.ofSeconds(5L)");
    dbReader.contains("List.of(\"read\", \"write\")");
    dbReader.contains(
        "scoped.getString(\"replica-url\").or(() -> scoped.getString(\"replicaUrl\"))");
    dbReader.contains("TlsConfig_ConfigReader.INSTANCE.read(");

    var tlsReader =
        assertThat(compilation)
            .generatedSourceFile("com.example.TlsConfig_ConfigReader")
            .contentsAsUtf8String();
    tlsReader.contains("implements ConfigReader<TlsConfig>");
    tlsReader.doesNotContain("DEFAULT_PREFIX");
  }

  @Test
  void shouldInjectConfigRecordsAndValuesAtStartupAndInRoutes() {
    JavaFileObject recordCfg =
        JavaFileObjects.forSourceLines(
            "com.example.AppCfg",
            "package com.example;",
            "import io.kestrel.aot.annotations.ConfigPrefix;",
            "import io.kestrel.aot.annotations.DefaultValue;",
            "@ConfigPrefix(\"app.cfg\")",
            "public record AppCfg(@DefaultValue(\"demo\") String name) {}");

    JavaFileObject customCfg =
        JavaFileObjects.forSourceLines(
            "com.example.ExtraCfg",
            "package com.example;",
            "public record ExtraCfg(String token) {}");

    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.CfgController",
            "package com.example;",
            "import java.time.Duration;",
            "import io.kestrel.Config;",
            "import io.kestrel.aot.annotations.ConfigPrefix;",
            "import io.kestrel.aot.annotations.Get;",
            "import io.kestrel.aot.annotations.Value;",
            "public class CfgController {",
            "  private final AppCfg appCfg;",
            "  public CfgController(",
            "      AppCfg appCfg,",
            "      Config rawCfg,",
            "      @Value(value = \"feature.timeout\", defaultValue = \"250ms\") Duration t) {",
            "    this.appCfg = appCfg;",
            "  }",
            "  @Get(\"/show\")",
            "  public String show(",
            "      @ConfigPrefix(\"extra\") ExtraCfg extra,",
            "      @Value(value = \"feature.flag\", defaultValue = \"true\") boolean flag,",
            "      @Value(value = \"feature.ratio\", defaultValue = \"1.5\") double ratio) {",
            "    return appCfg.name() + extra.token() + flag + ratio;",
            "  }",
            "}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(recordCfg, customCfg, controller);

    assertThat(compilation).succeeded();
    var provider =
        assertThat(compilation)
            .generatedSourceFile("com.example.CfgController_RouteProvider")
            .contentsAsUtf8String();
    provider.contains("configure(Router router, Config startupConfig)");
    provider.contains("configure(router, Config.load());");
    provider.contains("AppCfg_ConfigReader.INSTANCE.read(startupConfig, \"app.cfg\")");
    provider.contains(
        "startupConfig.getDuration(\"feature.timeout\").orElse(Duration.ofMillis(250L))");
    provider.contains("ExtraCfg_ConfigReader.INSTANCE.read(startupConfig, \"extra\")");
    provider.contains("config.getBoolean(\"feature.flag\").orElse(true)");
    provider.contains("config.getDouble(\"feature.ratio\").orElse(1.5)");
  }

  @Test
  void shouldFailValidationOnInvalidConfigPrefixRecordsAndDefaults() {
    Compilation nonRecord =
        compileSources(
            JavaFileObjects.forSourceLines(
                "com.example.NotARecord",
                "package com.example;",
                "import io.kestrel.aot.annotations.ConfigPrefix;",
                "@ConfigPrefix(\"app\")",
                "public class NotARecord {}"));
    assertThat(nonRecord).failed();
    assertThat(nonRecord).hadErrorContaining("only supported on public records");

    Compilation blankPrefix =
        compileSources(
            JavaFileObjects.forSourceLines(
                "com.example.BlankPrefix",
                "package com.example;",
                "import io.kestrel.aot.annotations.ConfigPrefix;",
                "@ConfigPrefix(\"   \")",
                "public record BlankPrefix(String name) {}"));
    assertThat(blankPrefix).failed();
    assertThat(blankPrefix).hadErrorContaining("non-blank prefix");

    Compilation badFieldType =
        compileSources(
            JavaFileObjects.forSourceLines(
                "com.example.BadField",
                "package com.example;",
                "import java.util.Date;",
                "import io.kestrel.aot.annotations.ConfigPrefix;",
                "@ConfigPrefix(\"app\")",
                "public record BadField(Date when) {}"));
    assertThat(badFieldType).failed();
    assertThat(badFieldType).hadErrorContaining("Unsupported @ConfigPrefix field type");

    Compilation optionalDefault =
        compileSources(
            JavaFileObjects.forSourceLines(
                "com.example.OptDefault",
                "package com.example;",
                "import java.util.Optional;",
                "import io.kestrel.aot.annotations.ConfigPrefix;",
                "import io.kestrel.aot.annotations.DefaultValue;",
                "@ConfigPrefix(\"app\")",
                "public record OptDefault(@DefaultValue(\"x\") Optional<String> opt) {}"));
    assertThat(optionalDefault).failed();
    assertThat(optionalDefault).hadErrorContaining("cannot be combined with Optional");

    Compilation badDefault =
        compileSources(
            JavaFileObjects.forSourceLines(
                "com.example.BadDefault",
                "package com.example;",
                "import io.kestrel.aot.annotations.ConfigPrefix;",
                "import io.kestrel.aot.annotations.DefaultValue;",
                "@ConfigPrefix(\"app\")",
                "public record BadDefault(@DefaultValue(\"abc\") int count) {}"));
    assertThat(badDefault).failed();
    assertThat(badDefault).hadErrorContaining("Invalid default value 'abc'");

    Compilation badCtor =
        compileSources(
            JavaFileObjects.forSourceLines(
                "com.example.BadCtorController",
                "package com.example;",
                "import io.kestrel.aot.annotations.Get;",
                "public class BadCtorController {",
                "  public BadCtorController(String unsupported) {}",
                "  @Get(\"/x\") public String x() { return \"x\"; }",
                "}"));
    assertThat(badCtor).failed();
    assertThat(badCtor).hadErrorContaining("Unsupported constructor parameter");
  }

  @Test
  void shouldSupportOptionalOnlyZeroNanosEmptyListEnclosingRecordsAndAllEmptyValueDefaults() {
    JavaFileObject enclosingAndOptional =
        JavaFileObjects.forSourceLines(
            "com.example.Holder",
            "package com.example;",
            "import java.time.Duration;",
            "import java.util.List;",
            "import java.util.Optional;",
            "import io.kestrel.aot.annotations.ConfigPrefix;",
            "import io.kestrel.aot.annotations.DefaultValue;",
            "public final class Holder {",
            "  @ConfigPrefix(\"holder.inner\")",
            "  public record InnerCfg(",
            "      @DefaultValue(\"\") List<String> emptyTags,",
            "      @DefaultValue(\"0s\") Duration zeroDur,",
            "      @DefaultValue(\"PT0.0000005S\") Duration nanoDur,",
            "      Optional<Integer> count) {}",
            "}");

    JavaFileObject emptyValueController =
        JavaFileObjects.forSourceLines(
            "com.example.AllValuesController",
            "package com.example;",
            "import java.time.Duration;",
            "import java.util.List;",
            "import io.kestrel.aot.annotations.ConfigPrefix;",
            "import io.kestrel.aot.annotations.Get;",
            "import io.kestrel.aot.annotations.Value;",
            "public class AllValuesController {",
            "  private final Holder.InnerCfg cfg;",
            "  public AllValuesController() { this.cfg = null; }",
            "  public AllValuesController(@ConfigPrefix Holder.InnerCfg cfg) { this.cfg = cfg; }",
            "  @Get(\"/all\")",
            "  public String all(",
            "      @Value(\"v.s\") String s,",
            "      @Value(\"v.i\") int i,",
            "      @Value(\"v.l\") long l,",
            "      @Value(\"v.d\") double d,",
            "      @Value(\"v.b\") boolean b,",
            "      @Value(\"v.dur\") Duration dur,",
            "      @Value(\"v.list\") List<String> list) {",
            "    return s + i + l + d + b + dur + list.size() + cfg;",
            "  }",
            "}");

    JavaFileObject pkgPrivateNoArgController =
        JavaFileObjects.forSourceLines(
            "com.example.NoArgPkgController",
            "package com.example;",
            "import io.kestrel.aot.annotations.Get;",
            "public class NoArgPkgController {",
            "  NoArgPkgController() {}",
            "  @Get(\"/ok\") public String ok() { return \"ok\"; }",
            "}");

    Compilation compilation =
        compileSources(enclosingAndOptional, emptyValueController, pkgPrivateNoArgController);
    assertThat(compilation).succeeded();

    var innerReader =
        assertThat(compilation)
            .generatedSourceFile("com.example.Holder_InnerCfg_ConfigReader")
            .contentsAsUtf8String();
    innerReader.contains("List.of()");
    innerReader.contains("Duration.ZERO");
    innerReader.contains("Duration.ofNanos(500L)");
    innerReader.doesNotContain("keyPrefix");

    var provider =
        assertThat(compilation)
            .generatedSourceFile("com.example.AllValuesController_RouteProvider")
            .contentsAsUtf8String();
    provider.contains("config.getString(\"v.s\").orElse(\"\")");
    provider.contains("config.getInt(\"v.i\").orElse(0)");
    provider.contains("config.getLong(\"v.l\").orElse(0L)");
    provider.contains("config.getDouble(\"v.d\").orElse(0.0)");
    provider.contains("config.getBoolean(\"v.b\").orElse(false)");
    provider.contains("config.getDuration(\"v.dur\").orElse(Duration.ZERO)");
    provider.contains("config.getList(\"v.list\").orElse(List.of())");
    provider.contains(
        "Holder_InnerCfg_ConfigReader.INSTANCE.read(startupConfig, \"holder.inner\")");
  }

  @Test
  void shouldReportValidationErrorsForParamNestedOptionalValueAndConstructorEdgeCases() {
    Compilation privateRec =
        compileSources(
            JavaFileObjects.forSourceLines(
                "com.example.PrivateRec",
                "package com.example;",
                "import io.kestrel.aot.annotations.ConfigPrefix;",
                "@ConfigPrefix(\"app\")",
                "record PrivateRec(String name) {}"));
    assertThat(privateRec).failed();
    assertThat(privateRec).hadErrorContaining("only supported on public records");

    Compilation nonPublicNested =
        compileSources(
            JavaFileObjects.forSourceLines(
                "com.example.PkgChild", "package com.example;", "record PkgChild(String v) {}"),
            JavaFileObjects.forSourceLines(
                "com.example.OuterWithPkg",
                "package com.example;",
                "import io.kestrel.aot.annotations.ConfigPrefix;",
                "@ConfigPrefix(\"outer\")",
                "public record OuterWithPkg(PkgChild child) {}"));
    assertThat(nonPublicNested).failed();
    assertThat(nonPublicNested).hadErrorContaining("Nested config record must be public");

    Compilation nestedDefault =
        compileSources(
            JavaFileObjects.forSourceLines(
                "com.example.PublicChild",
                "package com.example;",
                "public record PublicChild(String v) {}"),
            JavaFileObjects.forSourceLines(
                "com.example.BadNestedDef",
                "package com.example;",
                "import io.kestrel.aot.annotations.ConfigPrefix;",
                "import io.kestrel.aot.annotations.DefaultValue;",
                "@ConfigPrefix(\"outer\")",
                "public record BadNestedDef(@DefaultValue(\"x\") PublicChild child) {}"));
    assertThat(nestedDefault).failed();
    assertThat(nestedDefault).hadErrorContaining("@DefaultValue is not supported on nested");

    Compilation rawOpt =
        compileSources(
            JavaFileObjects.forSourceLines(
                "com.example.RawOpt",
                "package com.example;",
                "import java.util.Optional;",
                "import io.kestrel.aot.annotations.ConfigPrefix;",
                "@ConfigPrefix(\"opt\")",
                "public record RawOpt(Optional raw) {}"));
    assertThat(rawOpt).failed();
    assertThat(rawOpt).hadErrorContaining("Raw Optional is not supported");

    Compilation badOpt =
        compileSources(
            JavaFileObjects.forSourceLines(
                "com.example.BadOpt",
                "package com.example;",
                "import java.util.Date;",
                "import java.util.Optional;",
                "import io.kestrel.aot.annotations.ConfigPrefix;",
                "@ConfigPrefix(\"opt2\")",
                "public record BadOpt(Optional<Date> bad) {}"));
    assertThat(badOpt).failed();
    assertThat(badOpt).hadErrorContaining("Unsupported Optional component type");

    Compilation paramAndValueErrors =
        compileSources(
            JavaFileObjects.forSourceLines(
                "com.example.NoPrefixRec",
                "package com.example;",
                "public record NoPrefixRec(String s) {}"),
            JavaFileObjects.forSourceLines(
                "com.example.BadParamsCtrl",
                "package com.example;",
                "import java.util.Date;",
                "import io.kestrel.aot.annotations.ConfigPrefix;",
                "import io.kestrel.aot.annotations.Get;",
                "import io.kestrel.aot.annotations.Value;",
                "public class BadParamsCtrl {",
                "  @Get(\"/a\") public String a(@ConfigPrefix(\"p\") String notRec) { return \"\"; }",
                "  @Get(\"/b\") public String b(@ConfigPrefix NoPrefixRec noPref) { return \"\"; }",
                "  @Get(\"/c\") public String c(@Value(\"k\") Date badVal) { return \"\"; }",
                "}"));
    assertThat(paramAndValueErrors).failed();
    assertThat(paramAndValueErrors).hadErrorContaining("must be a public record type");
    assertThat(paramAndValueErrors).hadErrorContaining("requires a prefix value");
    assertThat(paramAndValueErrors).hadErrorContaining("Unsupported @Value parameter type");

    Compilation noPublicCtor =
        compileSources(
            JavaFileObjects.forSourceLines(
                "com.example.PkgCtorCtrl",
                "package com.example;",
                "import io.kestrel.Config;",
                "import io.kestrel.aot.annotations.Get;",
                "public class PkgCtorCtrl {",
                "  PkgCtorCtrl(Config c) {}",
                "  @Get(\"/x\") public String x() { return \"\"; }",
                "}"));
    assertThat(noPublicCtor).failed();
    assertThat(noPublicCtor).hadErrorContaining("must declare a public constructor");

    Compilation ambiguousCtors =
        compileSources(
            JavaFileObjects.forSourceLines(
                "com.example.AmbiguousCtrl",
                "package com.example;",
                "import io.kestrel.Config;",
                "import io.kestrel.aot.annotations.Get;",
                "import io.kestrel.aot.annotations.Value;",
                "public class AmbiguousCtrl {",
                "  public AmbiguousCtrl(Config c) {}",
                "  public AmbiguousCtrl(@Value(\"a\") String a) {}",
                "  @Get(\"/x\") public String x() { return \"\"; }",
                "}"));
    assertThat(ambiguousCtors).failed();
    assertThat(ambiguousCtors).hadErrorContaining("Ambiguous public constructors");
  }

  @Test
  void shouldInjectLiveConfigRefInConstructorsAndRouteParametersAndValidateInvalidRefs() {
    JavaFileObject appCfg =
        JavaFileObjects.forSourceLines(
            "com.example.FeatureCfg",
            "package com.example;",
            "import io.kestrel.aot.annotations.ConfigPrefix;",
            "import io.kestrel.aot.annotations.DefaultValue;",
            "@ConfigPrefix(\"app.feature\")",
            "public record FeatureCfg(@DefaultValue(\"false\") boolean enabled) {}");

    JavaFileObject extraCfg =
        JavaFileObjects.forSourceLines(
            "com.example.LimitsCfg",
            "package com.example;",
            "public record LimitsCfg(int maxItems) {}");

    JavaFileObject controller =
        JavaFileObjects.forSourceLines(
            "com.example.DynamicController",
            "package com.example;",
            "import io.kestrel.ConfigRef;",
            "import io.kestrel.aot.annotations.ConfigPrefix;",
            "import io.kestrel.aot.annotations.Get;",
            "public class DynamicController {",
            "  private final ConfigRef<FeatureCfg> feature;",
            "  public DynamicController(ConfigRef<FeatureCfg> feature) {",
            "    this.feature = feature;",
            "  }",
            "  @Get(\"/status\")",
            "  public String status(@ConfigPrefix(\"limits\") ConfigRef<LimitsCfg> limits) {",
            "    return feature.get().enabled() + \":\" + limits.get().maxItems();",
            "  }",
            "}");

    Compilation compilation = compileSources(appCfg, extraCfg, controller);
    assertThat(compilation).succeeded();

    var provider =
        assertThat(compilation)
            .generatedSourceFile("com.example.DynamicController_RouteProvider")
            .contentsAsUtf8String();
    provider.contains("startupConfig.watch(\"app.feature\", FeatureCfg_ConfigReader.INSTANCE)");
    provider.contains("startupConfig.watch(\"limits\", LimitsCfg_ConfigReader.INSTANCE)");

    var limitsReader =
        assertThat(compilation)
            .generatedSourceFile("com.example.LimitsCfg_ConfigReader")
            .contentsAsUtf8String();
    limitsReader.contains("implements ConfigReader<LimitsCfg>");

    Compilation badRefTarget =
        compileSources(
            JavaFileObjects.forSourceLines(
                "com.example.BadRefCtrl",
                "package com.example;",
                "import io.kestrel.ConfigRef;",
                "import io.kestrel.aot.annotations.Get;",
                "public class BadRefCtrl {",
                "  public BadRefCtrl(ConfigRef<String> bad) {}",
                "  @Get(\"/x\") public String x() { return \"x\"; }",
                "}"));
    assertThat(badRefTarget).failed();
    assertThat(badRefTarget)
        .hadErrorContaining("ConfigRef parameter must target a public @ConfigPrefix record");

    Compilation rawAnnotatedRef =
        compileSources(
            JavaFileObjects.forSourceLines(
                "com.example.RawAnnotatedRefCtrl",
                "package com.example;",
                "import io.kestrel.ConfigRef;",
                "import io.kestrel.aot.annotations.ConfigPrefix;",
                "import io.kestrel.aot.annotations.Get;",
                "public class RawAnnotatedRefCtrl {",
                "  @Get(\"/x\") public String x(@ConfigPrefix(\"x\") ConfigRef raw) { return \"x\"; }",
                "}"));
    assertThat(rawAnnotatedRef).failed();
    assertThat(rawAnnotatedRef)
        .hadErrorContaining("@ConfigPrefix ConfigRef parameter must target a public record type");
  }

  private Compilation compileSources(JavaFileObject... files) {
    return javac()
        .withProcessors(new KestrelAotProcessor())
        .withClasspath(getTestClasspath())
        .compile(files);
  }
}
