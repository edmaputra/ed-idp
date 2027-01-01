package io.github.edmaputra.edidp;

import static com.tngtech.archunit.core.domain.JavaCall.Predicates.target;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.name;
import static com.tngtech.archunit.core.domain.properties.HasOwner.Predicates.With.owner;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;
import static org.assertj.core.api.Assertions.assertThat;

import com.sun.source.doctree.DocCommentTree;
import com.sun.source.doctree.DocTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.DocTrees;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePath;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.EvaluationResult;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.springframework.stereotype.Controller;

/**
 * Mechanical architecture and coding-standard guardrails for {@code ed-idp-core}.
 *
 * @author edmaputra
 * @since 0.0.1
 */
class CoreArchitectureGuardrailsTests {

  private static final JavaClasses CORE_CLASSES = new ClassFileImporter()
      .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
      .importPackages("io.github.edmaputra.edidp");

  private static final DescribedPredicate<JavaClass> APPLICATION_REPOSITORY =
      new DescribedPredicate<>("an application or OAuth2 authorization-server repository") {
        @Override
        public boolean test(JavaClass javaClass) {
          String packageName = javaClass.getPackageName();
          boolean repositoryNamed = javaClass.getSimpleName().endsWith("Repository");
          return packageName.startsWith("org.springframework.data.repository")
              || javaClass.isAnnotatedWith("org.springframework.stereotype.Repository")
              || (repositoryNamed && (packageName.startsWith("io.github.edmaputra")
                  || packageName.startsWith(
                      "org.springframework.security.oauth2.server.authorization.client")));
        }
      };

  private static final List<String> INJECTION_ANNOTATIONS = List.of(
      "org.springframework.beans.factory.annotation.Autowired",
      "jakarta.annotation.Resource",
      "jakarta.inject.Inject");

  private static final Pattern APPLICATION_MODULE = Pattern.compile(
      "@(?:org\\.springframework\\.modulith\\.)?ApplicationModule\\s*\\(");

  private static final Pattern ALLOWED_DEPENDENCIES = Pattern.compile(
      "\\ballowedDependencies\\s*=\\s*");

  private static final Pattern QUOTED_STRING = Pattern.compile("\"([^\"]+)\"");

  private static final Pattern AUTHOR_TAG = Pattern.compile("^@author\\s+edmaputra\\b");

  private static final Pattern SINCE_TAG = Pattern.compile("^@since\\s+\\S", Pattern.DOTALL);

  @Test
  void noFieldInjection() {
    for (String annotation : INJECTION_ANNOTATIONS) {
      noFields()
          .should()
          .beAnnotatedWith(annotation)
          .because("clean-code.md §2 requires constructor injection with final fields")
          .check(CORE_CLASSES);
    }
  }

  @Test
  void controllersDoNotDependOnRepositories() {
    noClasses()
        .that()
        .areMetaAnnotatedWith(Controller.class)
        .should()
        .dependOnClassesThat(APPLICATION_REPOSITORY)
        .because("modulith-architecture.md §2 keeps persistence behind services")
        .check(CORE_CLASSES);
  }

  @Test
  void noSystemOutOrPrintStackTrace() {
    noClasses()
        .should()
        .accessField(System.class, "out")
        .because("clean-code.md §3 forbids System.out")
        .check(CORE_CLASSES);
    noClasses()
        .should()
        .accessField(System.class, "err")
        .because("clean-code.md §3 forbids System.err")
        .check(CORE_CLASSES);
    noClasses()
        .should()
        .callMethodWhere(
            target(owner(assignableTo(Throwable.class)).and(name("printStackTrace"))))
        .because("clean-code.md §3 forbids printStackTrace()")
        .check(CORE_CLASSES);
  }

  @Test
  void sliceDependenciesRespectPackageInfoAllowedDependencies() throws IOException {
    Path sliceRoot = resolveJavaSourceRoot().resolve(Path.of("io", "github", "edmaputra", "edidp"));
    Map<String, Set<String>> allowedBySlice = loadAllowedDependencies(sliceRoot);
    assertThat(allowedBySlice).isNotEmpty();

    List<String> violations = new ArrayList<>();
    Set<String> slices = allowedBySlice.keySet();
    for (Map.Entry<String, Set<String>> entry : allowedBySlice.entrySet()) {
      String slice = entry.getKey();
      for (String dependency : entry.getValue()) {
        if (!slices.contains(dependency)) {
          violations.add(slice + " allows unknown slice '" + dependency + "'");
        }
      }
      Set<String> forbidden = new TreeSet<>(slices);
      forbidden.remove(slice);
      forbidden.removeAll(entry.getValue());
      if (forbidden.isEmpty()) {
        continue;
      }
      String[] forbiddenPackages = forbidden.stream()
          .map(name -> "io.github.edmaputra.edidp." + name + "..")
          .toArray(String[]::new);
      ArchRule rule = noClasses()
          .that()
          .resideInAPackage("io.github.edmaputra.edidp." + slice + "..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(forbiddenPackages)
          .because("package-info.java for " + slice + " only allows " + entry.getValue());
      EvaluationResult result = rule.evaluate(CORE_CLASSES);
      if (result.hasViolation()) {
        violations.addAll(result.getFailureReport().getDetails());
      }
    }

    assertThat(violations)
        .as("cross-slice dependencies must match package-info.java allowedDependencies")
        .isEmpty();
  }

  @Test
  void productionTypesHaveAuthorAndSinceJavadoc() throws IOException {
    Path javaSourceRoot = resolveJavaSourceRoot();
    assertThat(findJavadocViolations(javaSourceRoot))
        .as("clean-code.md §4 requires @author edmaputra and @since on every production type")
        .isEmpty();
  }

  private static Map<String, Set<String>> loadAllowedDependencies(Path sliceRoot)
      throws IOException {
    Map<String, Set<String>> allowed = new TreeMap<>();
    List<Path> sliceDirectories;
    try (Stream<Path> directories = Files.list(sliceRoot)) {
      sliceDirectories = directories
          .filter(Files::isDirectory)
          .sorted()
          .toList();
    }
    for (Path directory : sliceDirectories) {
      String slice = directory.getFileName().toString();
      Path packageInfo = directory.resolve("package-info.java");
      if (!Files.isRegularFile(packageInfo)) {
        throw new AssertionError("Top-level slice '" + slice
            + "' must declare package-info.java with @ApplicationModule(allowedDependencies = { ... })");
      }
      allowed.put(slice, parseAllowedDependencies(packageInfo));
    }
    return allowed;
  }

  private static Set<String> parseAllowedDependencies(Path packageInfo) throws IOException {
    String source = Files.readString(packageInfo);
    Matcher annotation = APPLICATION_MODULE.matcher(source);
    if (!annotation.find()) {
      throw new AssertionError(packageInfo + " must declare @ApplicationModule");
    }
    int open = annotation.end() - 1;
    int close = matchingDelimiter(source, open, '(', ')');
    if (close < 0) {
      throw new AssertionError(packageInfo + " has an unterminated @ApplicationModule annotation");
    }
    String arguments = source.substring(open + 1, close);
    Matcher attribute = ALLOWED_DEPENDENCIES.matcher(arguments);
    if (!attribute.find()) {
      throw new AssertionError(packageInfo + " must declare allowedDependencies explicitly");
    }
    String value = arguments.substring(attribute.end()).stripLeading();
    String dependencyText;
    if (value.startsWith("{")) {
      int endBrace = matchingDelimiter(value, 0, '{', '}');
      if (endBrace < 0) {
        throw new AssertionError(packageInfo + " has an unterminated allowedDependencies array");
      }
      dependencyText = value.substring(0, endBrace + 1);
    } else {
      Matcher literal = Pattern.compile("^\"[^\"]*\"").matcher(value);
      if (!literal.find()) {
        throw new AssertionError(packageInfo + " has an unsupported allowedDependencies value: "
            + value);
      }
      dependencyText = literal.group();
    }
    Set<String> dependencies = new TreeSet<>();
    Matcher quoted = QUOTED_STRING.matcher(dependencyText);
    while (quoted.find()) {
      dependencies.add(quoted.group(1));
    }
    return dependencies;
  }

  private static int matchingDelimiter(String input, int openIndex, char open, char close) {
    int depth = 0;
    boolean inString = false;
    boolean escaped = false;
    for (int i = openIndex; i < input.length(); i++) {
      char current = input.charAt(i);
      if (inString) {
        if (escaped) {
          escaped = false;
        } else if (current == '\\') {
          escaped = true;
        } else if (current == '"') {
          inString = false;
        }
        continue;
      }
      if (current == '"') {
        inString = true;
      } else if (current == open) {
        depth++;
      } else if (current == close) {
        depth--;
        if (depth == 0) {
          return i;
        }
      }
    }
    return -1;
  }

  private static Path resolveJavaSourceRoot() {
    Path moduleRelative = Path.of("src/main/java");
    if (Files.isDirectory(moduleRelative)) {
      return moduleRelative;
    }
    Path reactorRelative = Path.of("ed-idp-core", "src/main/java");
    if (Files.isDirectory(reactorRelative)) {
      return reactorRelative;
    }
    throw new IllegalStateException("Cannot locate ed-idp-core src/main/java from "
        + Path.of("").toAbsolutePath());
  }

  private static List<String> findJavadocViolations(Path sourceRoot) throws IOException {
    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    assertThat(compiler).as("JDK compiler for Javadoc parsing").isNotNull();
    try (StandardJavaFileManager fileManager =
        compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
      List<File> sourceFiles;
      try (Stream<Path> paths = Files.walk(sourceRoot)) {
        sourceFiles = paths
            .filter(path -> path.toString().endsWith(".java"))
            .sorted()
            .map(Path::toFile)
            .toList();
      }
      DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
      JavacTask task = (JavacTask) compiler.getTask(
          null,
          fileManager,
          diagnostics,
          List.of("-proc:none"),
          null,
          fileManager.getJavaFileObjectsFromFiles(sourceFiles));
      DocTrees docTrees = DocTrees.instance(task);
      List<String> violations = new ArrayList<>();
      for (CompilationUnitTree unit : task.parse()) {
        String fileName = unit.getSourceFile().getName();
        for (Tree declaration : unit.getTypeDecls()) {
          if (declaration instanceof ClassTree type) {
            checkTypeJavadoc(unit, type, fileName, "", docTrees, violations);
          }
        }
      }
      for (Diagnostic<? extends JavaFileObject> diagnostic : diagnostics.getDiagnostics()) {
        if (diagnostic.getKind() == Diagnostic.Kind.ERROR) {
          violations.add("source parse error: " + diagnostic);
        }
      }
      return violations;
    }
  }

  private static void checkTypeJavadoc(
      CompilationUnitTree unit,
      ClassTree type,
      String fileName,
      String ownerPrefix,
      DocTrees docTrees,
      List<String> violations) {
    String typeName = type.getSimpleName().toString();
    String qualifiedName = ownerPrefix.isEmpty() ? typeName : ownerPrefix + "." + typeName;
    DocCommentTree javadoc = docTrees.getDocCommentTree(TreePath.getPath(unit, type));
    boolean hasAuthor = false;
    boolean hasSince = false;
    if (javadoc != null) {
      for (DocTree tag : javadoc.getBlockTags()) {
        String tagText = tag.toString().trim();
        if (tag.getKind() == DocTree.Kind.AUTHOR && AUTHOR_TAG.matcher(tagText).find()) {
          hasAuthor = true;
        } else if (tag.getKind() == DocTree.Kind.SINCE && SINCE_TAG.matcher(tagText).find()) {
          hasSince = true;
        }
      }
    }
    if (!hasAuthor || !hasSince) {
      violations.add(fileName + "#" + qualifiedName
          + " (hasAuthor=" + hasAuthor + ", hasSince=" + hasSince + ")");
    }
    for (Tree member : type.getMembers()) {
      if (member instanceof ClassTree nested) {
        checkTypeJavadoc(unit, nested, fileName, qualifiedName, docTrees, violations);
      }
    }
  }
}
