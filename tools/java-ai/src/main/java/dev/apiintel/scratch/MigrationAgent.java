package dev.apiintel.scratch;

import com.fasterxml.jackson.core.type.TypeReference;
import org.xml.sax.*;
import org.xml.sax.helpers.DefaultHandler;
import javax.xml.XMLConstants;
import javax.xml.parsers.SAXParserFactory;
import java.io.StringReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.Pattern;

final class MigrationAgent {
    private final Path root;
    private final Path rulesPath;
    private final List<Rule> rules;

    record Rule(String id, String property, String from, String to, String rationale, String source) {}
    record Finding(String id, String ruleId, String file, int line, String property, String current,
                   String recommended, String rationale, String source, String evidence, boolean canApply,
                   String currentLine, String proposedLine, String copilotPrompt, String modelDraft) {}
    record Report(int pomsScanned, List<Finding> findings) {}
    record Applied(String findingId, String branch, String worktree, int mavenExitCode) {}
    private record Property(String name, String value, int line) {}

    MigrationAgent(Path root, Path rulesPath) throws IOException {
        this.root = root.toRealPath();
        this.rulesPath = rulesPath.toAbsolutePath();
        this.rules = Main.JSON.readValue(this.rulesPath.toFile(), new TypeReference<List<Rule>>() {});
        var ids = new HashSet<String>();
        if (rules == null || rules.isEmpty()) throw new IllegalArgumentException("Provide at least one rule");
        for (Rule rule : rules) {
            if (rule == null || rule.id == null || rule.id.isBlank() || !ids.add(rule.id)
                    || rule.property == null || !rule.property.matches("[A-Za-z_][A-Za-z0-9_.-]*")
                    || rule.from == null || !rule.from.matches("[A-Za-z0-9_.-]+")
                    || rule.to == null || !rule.to.matches("[A-Za-z0-9_.-]+") || rule.to.equals(rule.from)
                    || rule.rationale == null || rule.rationale.isBlank() || rule.source == null || rule.source.isBlank()) {
                throw new IllegalArgumentException("Invalid or duplicate migration rule");
            }
        }
    }

    Report scan(LocalRuntime runtime) throws Exception {
        if (!Files.isRegularFile(root.resolve("pom.xml"), LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException("Expected a Maven repository containing pom.xml");
        }
        var poms = new ArrayList<Path>();
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, java.nio.file.attribute.BasicFileAttributes attributes) {
                String name = dir.getFileName().toString();
                return !dir.equals(root) && Set.of(".git", ".idea", "node_modules", "target").contains(name)
                        ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, java.nio.file.attribute.BasicFileAttributes attributes) {
                if (attributes.isRegularFile() && "pom.xml".equals(file.getFileName().toString())) poms.add(file);
                return FileVisitResult.CONTINUE;
            }
        });
        Collections.sort(poms);
        var findings = new ArrayList<Finding>();
        var evidenceByRule = new HashMap<String, String>();
        for (Rule rule : rules) evidenceByRule.put(rule.id, evidence(rule.source));
        for (Path pom : poms) {
            String file = root.relativize(pom).toString().replace(java.io.File.separatorChar, '/');
            String text = Files.readString(pom);
            List<String> lines = text.lines().toList();
            for (Property property : properties(text)) {
                for (Rule rule : rules) {
                    if (!property.name.equals(rule.property) || !property.value.equals(rule.from)) continue;
                    String currentLine = lines.get(property.line - 1);
                    String proposedLine = replaceLine(currentLine, rule.property, rule.from, rule.to);
                    String evidence = evidenceByRule.get(rule.id);
                    String id = digest(file + "\0" + property.line + "\0" + rule + "\0" + evidence + "\0" + text);
                    String prompt = "Review rule %s in %s at line %d. Update Maven property %s from %s to %s. "
                            .formatted(rule.id, file, property.line, rule.property, rule.from, rule.to)
                            + "Reason: " + rule.rationale + ". Source: " + rule.source
                            + ". Run mvn verify and report the result."
                            + (evidence.isBlank() ? "" : "\nPolicy excerpt:\n" + evidence);
                    String modelDraft = runtime == null ? "" :
                            runtime.generate(rule.property + "=" + rule.from + "\n"
                                    + rule.rationale + "\n" + evidence, 24).text();
                    findings.add(new Finding(id, rule.id, file, property.line, rule.property, rule.from, rule.to,
                            rule.rationale, rule.source, evidence, proposedLine != null,
                            currentLine, proposedLine, prompt, modelDraft));
                }
            }
        }
        return new Report(poms.size(), List.copyOf(findings));
    }

    Applied apply(String findingId, String branch, Path worktreePath) throws Exception {
        if (!branch.startsWith("ai-migration/") || !branch.matches("[A-Za-z0-9/_-]+")) {
            throw new IllegalArgumentException("Use a new branch under ai-migration/, for example ai-migration/java-version");
        }
        Finding finding = findApplicable(findingId);
        String gitRoot = capture(root, "git", "rev-parse", "--show-toplevel").strip();
        if (!Path.of(gitRoot).toRealPath().equals(root)) {
            throw new IllegalArgumentException("Apply requires the top-level Git working tree");
        }
        if (!capture(root, "git", "status", "--porcelain", "--untracked-files=no").isBlank()) {
            throw new IllegalArgumentException("Commit tracked changes before applying an approved finding");
        }
        Path worktree = worktreePath.toAbsolutePath().normalize();
        if (Files.exists(worktree, LinkOption.NOFOLLOW_LINKS) || worktree.startsWith(root)
                || worktree.getParent() == null || worktree.getParent().toRealPath().startsWith(root)) {
            throw new IllegalArgumentException("Choose a new worktree path outside the original repository");
        }
        capture(root, "git", "worktree", "add", "-b", branch, worktree.toString(), "HEAD");
        var isolated = new MigrationAgent(worktree, rulesPath);
        Finding confirmed = isolated.findApplicable(finding.id);
        Path pom = isolated.root.resolve(confirmed.file);
        String text = Files.readString(pom);
        var matcher = Pattern.compile("(?m)^" + Pattern.quote(confirmed.currentLine) + "(?=\\r?$)").matcher(text);
        int index = 0;
        String changed = null;
        while (matcher.find()) {
            index = (int) text.substring(0, matcher.start()).chars().filter(ch -> ch == '\n').count() + 1;
            if (index == confirmed.line) {
                changed = text.substring(0, matcher.start()) + confirmed.proposedLine + text.substring(matcher.end());
                break;
            }
        }
        if (changed == null) throw new IllegalStateException("The approved line no longer matches");
        Files.writeString(pom, changed);
        boolean windows = System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("windows");
        List<String> command = windows ? List.of("cmd.exe", "/d", "/c", "mvn", "--batch-mode", "verify")
                : List.of("mvn", "--batch-mode", "verify");
        var maven = new ProcessBuilder(command).directory(isolated.root.toFile())
                .redirectOutput(ProcessBuilder.Redirect.INHERIT).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        maven.getOutputStream().close();
        int exit = maven.waitFor();
        return new Applied(findingId, branch, isolated.root.toString(), exit);
    }

    private Finding findApplicable(String id) throws Exception {
        Finding finding = scan(null).findings.stream().filter(candidate -> candidate.id.equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Finding changed or does not exist. Scan again."));
        if (!finding.canApply) throw new IllegalArgumentException("This finding requires a manual edit");
        return finding;
    }

    private String evidence(String source) throws IOException {
        if (!source.endsWith(".md") && !source.endsWith(".txt")) return "";
        Path directory = rulesPath.getParent().toRealPath();
        Path file = directory.resolve(source).normalize();
        if (!file.startsWith(directory) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return "";
        file = file.toRealPath();
        if (!file.startsWith(directory)) return "";
        try (var input = Files.newInputStream(file)) {
            return new String(input.readNBytes(2048), StandardCharsets.UTF_8).strip();
        }
    }

    private static String capture(Path root, String... command) throws Exception {
        var process = new ProcessBuilder(command).directory(root.toFile()).redirectErrorStream(true).start();
        process.getOutputStream().close();
        String output;
        try (var stream = process.getInputStream()) {
            output = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        if (process.waitFor() != 0) throw new IOException("Git command failed: " + output.strip());
        return output;
    }

    private static String digest(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    private static String replaceLine(String line, String property, String from, String to) {
        String start = "<" + property + ">";
        String end = "</" + property + ">";
        String trimmed = line.trim();
        if (!trimmed.equals(start + from + end)) return null;
        return line.replace(start + from + end, start + to + end);
    }

    private static List<Property> properties(String xml) throws Exception {
        var factory = SAXParserFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setNamespaceAware(true);
        var result = new ArrayList<Property>();
        factory.newSAXParser().parse(new InputSource(new StringReader(xml)), new DefaultHandler() {
            private final Deque<String> elements = new ArrayDeque<>();
            private Locator locator;
            private StringBuilder value;
            private int line;

            @Override
            public void setDocumentLocator(Locator locator) { this.locator = locator; }

            @Override
            public void startElement(String uri, String name, String qName, Attributes attributes) {
                elements.addLast(name);
                if (elements.size() == 3 && "project".equals(elements.getFirst())
                        && "properties".equals(elements.stream().skip(1).findFirst().orElse(""))) {
                    line = locator.getLineNumber();
                    value = new StringBuilder();
                }
            }

            @Override
            public void characters(char[] chars, int start, int length) {
                if (value != null && elements.size() == 3) value.append(chars, start, length);
            }

            @Override
            public void endElement(String uri, String name, String qName) {
                if (value != null && elements.size() == 3) {
                    result.add(new Property(name, value.toString().trim(), line));
                    value = null;
                }
                elements.removeLast();
            }
        });
        return result;
    }
}
