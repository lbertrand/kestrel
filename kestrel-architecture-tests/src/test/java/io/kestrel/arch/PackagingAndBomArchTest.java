package io.kestrel.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;
import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Enforces Kestrel's Phase 26 packaging invariants: standalone pure {@code kestrel-bom}, complete
 * single-coordinate {@code kestrel-aot-processors}, and zero-processor-leakage starters.
 */
class PackagingAndBomArchTest {

  private static final Set<String> NON_PUBLISHABLE_MODULES =
      Set.of(
          "kestrel-bom",
          "kestrel-example",
          "kestrel-aot-example",
          "kestrel-performance-tests",
          "kestrel-architecture-tests");

  @Test
  void bomMustBeStandalonePureAndPinAllPublishableModules() throws Exception {
    Path root = findRepoRoot();
    Document rootDoc = parsePom(root.resolve("pom.xml"));
    Document bomDoc = parsePom(root.resolve("kestrel-bom/pom.xml"));

    assertThat(bomDoc.getElementsByTagName("parent").getLength()).isZero();
    assertThat(textOf(bomDoc, "packaging")).isEqualTo("pom");
    assertThat(directChildElements(bomDoc.getDocumentElement(), "dependencies")).isEmpty();
    assertThat(textOf(bomDoc, "version")).isEqualTo(textOf(rootDoc, "version"));

    Set<String> bomManaged = readArtifactIds(bomDoc, "dependencyManagement");
    assertThat(bomManaged).contains("avaje-jsonb-generator", "jspecify");

    for (String module : readValues(rootDoc, "module")) {
      if (!NON_PUBLISHABLE_MODULES.contains(module)) {
        assertThat(bomManaged).as("kestrel-bom should pin %s", module).contains(module);
      }
    }
  }

  @Test
  void processorBundleMustAggregateAllAotProcessors() throws Exception {
    Path root = findRepoRoot();
    Document rootDoc = parsePom(root.resolve("pom.xml"));
    Document procDoc = parsePom(root.resolve("kestrel-aot-processors/pom.xml"));

    Set<String> declared = readArtifactIds(procDoc, "dependencies");
    assertThat(declared)
        .contains("kestrel-aot-core", "kestrel-aot-media-json", "avaje-jsonb-generator");

    for (String module : readValues(rootDoc, "module")) {
      if (module.startsWith("kestrel-aot-features-") && !module.endsWith("-api")) {
        assertThat(declared)
            .as("kestrel-aot-processors should aggregate %s", module)
            .contains(module);
      }
    }
  }

  @Test
  void startersMustPreserveTripleModuleIsolation() throws Exception {
    Path root = findRepoRoot();
    Set<String> webDeps =
        readArtifactIds(parsePom(root.resolve("kestrel-starter-web/pom.xml")), "dependencies");
    assertThat(webDeps).contains("kestrel-core", "kestrel-media-json");
    assertThat(webDeps).noneMatch(dep -> dep.startsWith("kestrel-aot-"));

    Set<String> aotWebDeps =
        readArtifactIds(parsePom(root.resolve("kestrel-starter-aot-web/pom.xml")), "dependencies");
    assertThat(aotWebDeps).contains("kestrel-starter-web", "kestrel-aot-core-api");
    assertThat(aotWebDeps)
        .noneMatch(dep -> dep.equals("avaje-jsonb-generator"))
        .noneMatch(dep -> dep.startsWith("kestrel-aot-") && !dep.endsWith("-api"));

    String coreApiPom = Files.readString(root.resolve("kestrel-aot-core-api/pom.xml"));
    assertThat(coreApiPom).contains("<artifactId>javapoet</artifactId>");
    assertThat(coreApiPom).contains("<optional>true</optional>");
  }

  private static Path findRepoRoot() {
    Path dir = Path.of("").toAbsolutePath();
    while (dir != null) {
      Path candidate = dir.resolve("pom.xml");
      if (Files.exists(candidate)) {
        try {
          String content = Files.readString(candidate);
          if (content.contains("<modules>")
              && content.contains("<artifactId>kestrel-parent</artifactId>")) {
            return dir;
          }
        } catch (Exception ignored) {
          // Continue walking up.
        }
      }
      dir = dir.getParent();
    }
    throw new IllegalStateException("Could not locate Kestrel repository root");
  }

  private static Document parsePom(Path pom) throws Exception {
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
    return factory.newDocumentBuilder().parse(pom.toFile());
  }

  private static String textOf(Document doc, String tagName) {
    NodeList nodes = doc.getElementsByTagName(tagName);
    return nodes.getLength() == 0 ? "" : nodes.item(0).getTextContent().trim();
  }

  private static Set<String> readValues(Document doc, String tagName) {
    NodeList nodes = doc.getElementsByTagName(tagName);
    Set<String> values = new LinkedHashSet<>();
    for (int i = 0; i < nodes.getLength(); i++) {
      values.add(nodes.item(i).getTextContent().trim());
    }
    return values;
  }

  private static Set<String> readArtifactIds(Document doc, String containerTag) {
    Set<String> ids = new LinkedHashSet<>();
    NodeList containers = doc.getElementsByTagName(containerTag);
    for (int i = 0; i < containers.getLength(); i++) {
      NodeList children = ((Element) containers.item(i)).getElementsByTagName("artifactId");
      for (int j = 0; j < children.getLength(); j++) {
        ids.add(children.item(j).getTextContent().trim());
      }
    }
    return ids;
  }

  private static Set<Element> directChildElements(Element parent, String tagName) {
    Set<Element> matches = new LinkedHashSet<>();
    NodeList children = parent.getChildNodes();
    for (int i = 0; i < children.getLength(); i++) {
      if (children.item(i) instanceof Element el && tagName.equals(el.getTagName())) {
        matches.add(el);
      }
    }
    return matches;
  }
}
