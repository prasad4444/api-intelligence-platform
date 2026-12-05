package com.apiintel.workspace;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.Expression;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

final class SpringPostmanCollection {

  private static final Map<String, String> MAPPINGS = Map.of(
      "GetMapping", "GET", "PostMapping", "POST", "PutMapping", "PUT",
      "PatchMapping", "PATCH", "DeleteMapping", "DELETE");
  private static final Set<String> METHODS = Set.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS", "TRACE");
  private static final Pattern VARIABLE = Pattern.compile("\\{([A-Za-z_][A-Za-z0-9_-]*)}");

  private SpringPostmanCollection() {}

  static ObjectNode generate(String source, String name) {
    var parser = new JavaParser(new ParserConfiguration().setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_21));
    var parsed = parser.parse(source);
    if (!parsed.isSuccessful()) throw new IllegalArgumentException("Cannot parse the Java controller source");
    var unit = parsed.getResult().orElseThrow();
    var result = JsonNodeFactory.instance.objectNode();
    result.putObject("info").put("name", name)
        .put("schema", "https://schema.getpostman.com/json/collection/v2.1.0/collection.json");
    var variables = result.putArray("variable");
    variables.addObject().put("key", "baseUrl").put("value", "").put("type", "string");
    var items = result.putArray("item");
    var seen = new TreeSet<String>();
    var pathVariables = new TreeSet<String>();
    for (var type : unit.findAll(ClassOrInterfaceDeclaration.class)) {
      if (type.isInterface() || type.getAnnotations().stream().noneMatch(a ->
          Set.of("RestController", "Controller").contains(annotationName(a)))) continue;
      var classMapping = type.getAnnotations().stream()
          .filter(a -> annotationName(a).equals("RequestMapping")).findFirst();
      if (classMapping.isPresent() && member(classMapping.get(), "method").isPresent()) continue;
      List<String> prefixes = classMapping.map(SpringPostmanCollection::paths).orElse(List.of(""));
      for (var method : type.getMethods()) {
        for (var mapping : method.getAnnotations()) {
          for (String verb : verbs(mapping)) {
            for (String prefix : prefixes) {
              for (String path : paths(mapping)) {
                String route = ("/" + prefix + "/" + path).replaceAll("/{2,}", "/");
                if (route.length() > 1 && path.isEmpty() && route.endsWith("/")) {
                  route = route.substring(0, route.length() - 1);
                }
                var matches = VARIABLE.matcher(route);
                String url = matches.replaceAll(match -> "{{path_" + match.group(1) + "}}");
                String literalPath = VARIABLE.matcher(route).replaceAll("");
                if (literalPath.matches(".*[{}:*?#\\\\].*") || !seen.add(verb + " " + route)) continue;
                VARIABLE.matcher(route).results().forEach(match -> pathVariables.add(match.group(1)));
                if (items.size() >= 1000) throw new IllegalArgumentException("The controller exceeds 1,000 routes");
                var item = items.addObject().put("name", verb + " " + route);
                item.putObject("request").put("method", verb).put("url", "{{baseUrl}}" + url);
              }
            }
          }
        }
      }
    }
    pathVariables.forEach(variable ->
        variables.addObject().put("key", "path_" + variable).put("value", "").put("type", "string"));
    return result;
  }

  private static List<String> verbs(AnnotationExpr annotation) {
    String name = annotationName(annotation);
    if (MAPPINGS.containsKey(name)) return List.of(MAPPINGS.get(name));
    if (!name.equals("RequestMapping")) return List.of();
    return member(annotation, "method").stream().flatMap(value -> values(value).stream())
        .map(Expression::toString)
        .map(value -> value.substring(value.lastIndexOf('.') + 1))
        .filter(METHODS::contains).distinct().toList();
  }

  private static List<String> paths(AnnotationExpr annotation) {
    var path = annotation.isSingleMemberAnnotationExpr()
        ? Optional.of(annotation.asSingleMemberAnnotationExpr().getMemberValue())
        : member(annotation, "path").or(() -> member(annotation, "value"));
    return path.map(value -> values(value).stream().filter(Expression::isStringLiteralExpr)
        .map(entry -> entry.asStringLiteralExpr().asString()).toList()).orElse(List.of(""));
  }

  private static List<Expression> values(Expression value) {
    if (!value.isArrayInitializerExpr()) return List.of(value);
    var entries = value.asArrayInitializerExpr().getValues();
    if (entries.size() > 32) throw new IllegalArgumentException("Mapping arrays support up to 32 entries");
    return entries;
  }

  private static Optional<Expression> member(AnnotationExpr annotation, String name) {
    if (!annotation.isNormalAnnotationExpr()) return Optional.empty();
    return annotation.asNormalAnnotationExpr().getPairs().stream()
        .filter(pair -> pair.getNameAsString().equals(name)).map(pair -> pair.getValue()).findFirst();
  }

  private static String annotationName(AnnotationExpr annotation) {
    return annotation.getName().getIdentifier();
  }
}
