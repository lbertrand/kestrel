package io.kestrel.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;

/**
 * Enforces Kestrel's Triple-Module Pattern across {@code pom.xml}: every AOT extension module
 * ({@code kestrel-aot-(media|features)-<name>}) must have matching {@code -api} and programmatic
 * runtime modules.
 */
class ModuleSymmetryArchTest {

  @Test
  void coreStackAndTripleModulesMustBeSymmetrical() throws Exception {
    Path rootPom = PomTestSupport.findRepoRoot().resolve("pom.xml");
    Document doc = PomTestSupport.parsePom(rootPom);
    Set<String> modules = PomTestSupport.readValues(doc, "module");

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
}
