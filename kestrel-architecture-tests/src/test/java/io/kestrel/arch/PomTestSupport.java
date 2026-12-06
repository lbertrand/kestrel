package io.kestrel.arch;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/** Shared XML/POM parsing helpers for architecture tests. */
final class PomTestSupport {

  private PomTestSupport() {}

  static Path findRepoRoot() {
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

  static Document parsePom(Path pom) throws Exception {
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
    return factory.newDocumentBuilder().parse(pom.toFile());
  }

  static String textOf(Document doc, String tagName) {
    NodeList nodes = doc.getElementsByTagName(tagName);
    return nodes.getLength() == 0 ? "" : nodes.item(0).getTextContent().trim();
  }

  static Set<String> readValues(Document doc, String tagName) {
    NodeList nodes = doc.getElementsByTagName(tagName);
    Set<String> values = new LinkedHashSet<>();
    for (int i = 0; i < nodes.getLength(); i++) {
      values.add(nodes.item(i).getTextContent().trim());
    }
    return values;
  }

  static Set<String> readArtifactIds(Document doc, String containerTag) {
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

  static Set<Element> directChildElements(Element parent, String tagName) {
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
