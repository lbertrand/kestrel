package io.kestrel.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;
import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;

/**
 * Enforces Kestrel's Triple-Module Pattern across {@code pom.xml}: every AOT extension module
 * ({@code kestrel-aot-(media|features)-<name>}) must have matching {@code -api} and programmatic
 * runtime modules.
 */
class ModuleSymmetryArchTest {

  @Test
  void coreStackAndTripleModulesMustBeSymmetrical() throws Exception {
    Path rootPom = findRootPom();
    Set<String> modules = readDeclaredModules(rootPom);

    assertThat(modules)
        .contains(
            "kestrel-core",
            "kestrel-aot-core-api",
            "kestrel-aot-core",
            "kestrel-bom",
            "kestrel-aot-processors",
            "kestrel-starter-web",
            "kestrel-starter-aot-web");

    for (String module : modules) {
      if (module.startsWith("kestrel-aot-media-") || module.startsWith("kestrel-aot-features-")) {
        if (module.endsWith("-api")) {
          String impl = module.substring(0, module.length() - "-api".length());
          String runtime = impl.replace("kestrel-aot-", "kestrel-");
          assertThat(modules).as("Triple-module symmetry for %s", module).contains(impl, runtime);
        } else {
          String api = module + "-api";
          String runtime = module.replace("kestrel-aot-", "kestrel-");
          assertThat(modules).as("Triple-module symmetry for %s", module).contains(api, runtime);
        }
      } else if (module.startsWith("kestrel-media-") || module.startsWith("kestrel-features-")) {
        String aotImpl = module.replaceFirst("^kestrel-", "kestrel-aot-");
        String aotApi = aotImpl + "-api";
        assertThat(modules).as("Triple-module symmetry for %s", module).contains(aotImpl, aotApi);
      }
    }
  }

  private static Path findRootPom() {
    Path dir = Path.of("").toAbsolutePath();
    while (dir != null) {
      Path candidate = dir.resolve("pom.xml");
      if (Files.exists(candidate)) {
        try {
          String content = Files.readString(candidate);
          if (content.contains("<modules>")
              && content.contains("<artifactId>kestrel-parent</artifactId>")) {
            return candidate;
          }
        } catch (Exception ignored) {
          // Continue walking up.
        }
      }
      dir = dir.getParent();
    }
    throw new IllegalStateException("Could not locate root kestrel-parent pom.xml");
  }

  private static Set<String> readDeclaredModules(Path rootPom) throws Exception {
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
    Document doc = factory.newDocumentBuilder().parse(rootPom.toFile());
    NodeList nodes = doc.getElementsByTagName("module");
    Set<String> modules = new LinkedHashSet<>();
    for (int i = 0; i < nodes.getLength(); i++) {
      modules.add(nodes.item(i).getTextContent().trim());
    }
    return modules;
  }
}
