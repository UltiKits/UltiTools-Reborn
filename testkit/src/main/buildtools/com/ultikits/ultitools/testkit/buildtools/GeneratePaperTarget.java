package com.ultikits.ultitools.testkit.buildtools;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.regex.Pattern;

/** Generates the pinned Fill coordinates without adding any framework runtime API. */
class GeneratePaperTarget {
    private static final String POM_NAMESPACE = "http://maven.apache.org/POM/4.0.0";
    private static final Pattern PROPERTY = Pattern.compile("\\$\\{([a-zA-Z0-9_.-]+)}");
    private static final Pattern BUILD = Pattern.compile("([0-9]+(?:\\.[0-9]+)+)\\.build\\.([1-9][0-9]*)(?:-[a-zA-Z0-9-]+)?");

    public static void main(String[] args) throws Exception {
        Path pom = Path.of(args[0]);
        var factory = DocumentBuilderFactory.newDefaultNSInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        Element project = factory.newDocumentBuilder().parse(pom.toFile()).getDocumentElement();
        var paper = children(child(project, "dependencies"), "dependency").stream()
                .filter(dependency -> text(dependency, "groupId").equals("io.papermc.paper")
                        && text(dependency, "artifactId").equals("paper-api"))
                .toList();
        if (paper.size() != 1) {
            throw new IllegalArgumentException("Framework POM must pin exactly one io.papermc.paper:paper-api dependency");
        }
        String version = text(paper.getFirst(), "version");
        var seen = new HashSet<String>();
        for (var property = PROPERTY.matcher(version); property.matches(); property = PROPERTY.matcher(version)) {
            String name = property.group(1);
            if (!seen.add(name)) {
                throw new IllegalArgumentException("Cyclic Paper API version property: " + name);
            }
            version = text(child(project, "properties"), name);
        }
        var target = BUILD.matcher(version);
        if (!target.matches()) {
            throw new IllegalArgumentException("Framework paper-api version must pin a Fill build (e.g. 26.3.build.258-stable): " + version);
        }
        Path source = Path.of(args[1], "com/ultikits/ultitools/testkit/server/PaperTarget.java");
        Files.createDirectories(source.getParent());
        Files.writeString(source, """
                package com.ultikits.ultitools.testkit.server;

                import java.util.LinkedHashMap;
                import java.util.Map;
                import java.util.SequencedMap;

                /** Paper Fill coordinates generated from the framework POM. */
                final class PaperTarget {
                    static final String VERSION = "%s";
                    static final int BUILD = %d;
                    /** The build of every supported Minecraft version, oldest first. */
                    static final SequencedMap<String, Integer> BUILDS = new LinkedHashMap<>(Map.of(VERSION, BUILD));

                    private PaperTarget() {
                    }
                }
                """.formatted(target.group(1), Integer.parseInt(target.group(2))));
    }

    private static List<Element> children(Element element, String name) {
        var matches = new ArrayList<Element>();
        if (element != null) {
            for (Node node = element.getFirstChild(); node != null; node = node.getNextSibling()) {
                if (node instanceof Element child && POM_NAMESPACE.equals(child.getNamespaceURI())
                        && name.equals(child.getLocalName())) {
                    matches.add(child);
                }
            }
        }
        return matches;
    }

    private static Element child(Element element, String name) {
        return children(element, name).stream().findFirst().orElse(null);
    }

    private static String text(Element parent, String name) {
        Element child = child(parent, name);
        return child == null ? "" : child.getTextContent().strip();
    }
}
