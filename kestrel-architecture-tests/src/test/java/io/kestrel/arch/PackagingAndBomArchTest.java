package io.kestrel.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;

/**
 * Enforces Kestrel's Phase 26 packaging invariants: standalone pure {@code kestrel-bom}, complete
 * single-coordinate {@code kestrel-aot-processors}, zero-processor-leakage starters, and complete
 * ArchUnit dependency coverage.
 */
class PackagingAndBomArchTest {

  private static final Set<String> NON_PUBLISHABLE_MODULES =
      Set.of(
          "kestrel-bom",
          "kestrel-example",
          "kestrel-aot-example",
          "kestrel-performance-tests",
          "kestrel-architecture-tests");

  private static final Set<String> NON_CODE_OR_BENCHMARK_MODULES =
      Set.of(
          "kestrel-bom",
          "kestrel-aot-processors",
          "kestrel-starter-web",
          "kestrel-starter-aot-web",
          "kestrel-example",
          "kestrel-aot-example",
          "kestrel-performance-tests",
          "kestrel-architecture-tests");

  @Test
  void bomMustBeStandalonePureAndPinAllPublishableModules() throws Exception {
    Path root = PomTestSupport.findRepoRoot();
    Document rootDoc = PomTestSupport.parsePom(root.resolve("pom.xml"));
    Document bomDoc = PomTestSupport.parsePom(root.resolve("kestrel-bom/pom.xml"));

    assertThat(bomDoc.getElementsByTagName("parent").getLength()).isZero();
    assertThat(PomTestSupport.textOf(bomDoc, "packaging")).isEqualTo("pom");
    assertThat(PomTestSupport.directChildElements(bomDoc.getDocumentElement(), "dependencies"))
        .isEmpty();
    String rawRootVersion = PomTestSupport.textOf(rootDoc, "version");
    assertThat(PomTestSupport.textOf(bomDoc, "version")).isEqualTo(rawRootVersion);

    var rootProps = PomTestSupport.readProperties(rootDoc);
    var bomProps = PomTestSupport.readProperties(bomDoc);
    String rootVersion = resolveVersion(rawRootVersion, rawRootVersion, rootProps);
    String bomVersion =
        resolveVersion(PomTestSupport.textOf(bomDoc, "version"), rawRootVersion, bomProps);
    assertThat(bomVersion).isEqualTo(rootVersion);

    Set<String> bomManaged = PomTestSupport.readArtifactIds(bomDoc, "dependencyManagement");
    assertThat(bomManaged).contains("avaje-jsonb-generator", "jspecify");

    var bomVersions = PomTestSupport.readManagedDependencyVersions(bomDoc);
    var rootVersions = PomTestSupport.readManagedDependencyVersions(rootDoc);
    bomVersions.forEach(
        (coord, ver) -> {
          String resolved = resolveVersion(ver, rootVersion, rootProps);
          if (coord.startsWith("io.kestrel:")) {
            assertThat(resolved).as("BOM version for %s", coord).isEqualTo(rootVersion);
          } else if (rootVersions.containsKey(coord)) {
            assertThat(resolved)
                .as("BOM version for %s", coord)
                .isEqualTo(resolveVersion(rootVersions.get(coord), rootVersion, rootProps));
          }
        });

    for (String module : PomTestSupport.readValues(rootDoc, "module")) {
      if (!NON_PUBLISHABLE_MODULES.contains(module)) {
        assertThat(bomManaged).as("kestrel-bom should pin %s", module).contains(module);
      }
    }
  }

  private static String resolveVersion(
      String raw, String projectVersion, java.util.Map<String, String> props) {
    if ("${project.version}".equals(raw)) {
      return projectVersion;
    }
    if (raw.startsWith("${") && raw.endsWith("}")) {
      return props.getOrDefault(raw.substring(2, raw.length() - 1), raw);
    }
    return raw;
  }

  @Test
  void processorBundleMustAggregateAllAotProcessors() throws Exception {
    Path root = PomTestSupport.findRepoRoot();
    Document rootDoc = PomTestSupport.parsePom(root.resolve("pom.xml"));
    Document procDoc = PomTestSupport.parsePom(root.resolve("kestrel-aot-processors/pom.xml"));

    Set<String> declared = PomTestSupport.readArtifactIds(procDoc, "dependencies");
    assertThat(declared)
        .contains("kestrel-aot-core", "kestrel-aot-media-json", "avaje-jsonb-generator");

    for (String module : PomTestSupport.readValues(rootDoc, "module")) {
      if (module.startsWith("kestrel-aot-features-") && !module.endsWith("-api")) {
        assertThat(declared)
            .as("kestrel-aot-processors should aggregate %s", module)
            .contains(module);
      }
    }
  }

  @Test
  void startersMustPreserveTripleModuleIsolation() throws Exception {
    Path root = PomTestSupport.findRepoRoot();
    Set<String> webDeps =
        PomTestSupport.readArtifactIds(
            PomTestSupport.parsePom(root.resolve("kestrel-starter-web/pom.xml")), "dependencies");
    assertThat(webDeps).contains("kestrel-core", "kestrel-media-json");
    assertThat(webDeps).noneMatch(dep -> dep.startsWith("kestrel-aot-"));

    Set<String> aotWebDeps =
        PomTestSupport.readArtifactIds(
            PomTestSupport.parsePom(root.resolve("kestrel-starter-aot-web/pom.xml")),
            "dependencies");
    assertThat(aotWebDeps).contains("kestrel-starter-web", "kestrel-aot-core-api");
    assertThat(aotWebDeps)
        .noneMatch(dep -> dep.equals("avaje-jsonb-generator"))
        .noneMatch(dep -> dep.startsWith("kestrel-aot-") && !dep.endsWith("-api"));

    String coreApiPom = Files.readString(root.resolve("kestrel-aot-core-api/pom.xml"));
    assertThat(coreApiPom).contains("<artifactId>javapoet</artifactId>");
    assertThat(coreApiPom).contains("<optional>true</optional>");
  }

  @Test
  void architectureTestsMustDependOnAllFrameworkAndAotCodeModules() throws Exception {
    Path root = PomTestSupport.findRepoRoot();
    Document rootDoc = PomTestSupport.parsePom(root.resolve("pom.xml"));
    Document archDoc = PomTestSupport.parsePom(root.resolve("kestrel-architecture-tests/pom.xml"));
    Set<String> archDeps = PomTestSupport.readArtifactIds(archDoc, "dependencies");

    for (String module : PomTestSupport.readValues(rootDoc, "module")) {
      if (!NON_CODE_OR_BENCHMARK_MODULES.contains(module)) {
        assertThat(archDeps)
            .as("kestrel-architecture-tests/pom.xml should depend on %s", module)
            .contains(module);
      }
    }
  }
}
