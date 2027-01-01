package io.github.edmaputra.edidp.ui;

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
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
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
 * Mechanical architecture and coding-standard guardrails for {@code ed-idp-ui}.
 *
 * @author edmaputra
 * @since 0.0.1
 */
class UiArchitectureGuardrailsTests {

  private static final JavaClasses UI_CLASSES = new ClassFileImporter()
      .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
      .importPackages("io.github.edmaputra.edidp.ui");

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

  private static final DescribedPredicate<JavaClass> JDBC_OR_REPOSITORY_ACCESS =
      new DescribedPredicate<>("a Jdbc* service, JDBC API type, or repository") {
        @Override
        public boolean test(JavaClass javaClass) {
          String packageName = javaClass.getPackageName();
          return (packageName.startsWith("io.github.edmaputra.edidp")
                  && javaClass.getSimpleName().startsWith("Jdbc"))
              || packageName.startsWith("org.springframework.jdbc")
              || packageName.startsWith("java.sql")
              || packageName.startsWith("javax.sql")
              || APPLICATION_REPOSITORY.test(javaClass);
        }
      };

  private static final List<String> INJECTION_ANNOTATIONS = List.of(
      "org.springframework.beans.factory.annotation.Autowired",
      "jakarta.annotation.Resource",
      "jakarta.inject.Inject");

  private static final Pattern AUTHOR_TAG = Pattern.compile("^@author\\s+edmaputra\\b");

  private static final Pattern SINCE_TAG = Pattern.compile("^@since\\s+\\S", Pattern.DOTALL);

  @Test
  void noFieldInjection() {
    for (String annotation : INJECTION_ANNOTATIONS) {
      noFields()
          .should()
          .beAnnotatedWith(annotation)
          .because("clean-code.md §2 requires constructor injection with final fields")
          .check(UI_CLASSES);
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
        .check(UI_CLASSES);
  }

  @Test
  void uiControllersDoNotDependOnJdbcOrRepositories() {
    noClasses()
        .that()
        .areMetaAnnotatedWith(Controller.class)
        .should()
        .dependOnClassesThat(JDBC_OR_REPOSITORY_ACCESS)
        .because("api-conventions.md §2 and modulith-architecture.md §2 keep controllers free "
            + "of persistence and JDBC access")
        .check(UI_CLASSES);
  }

  @Test
  void noSystemOutOrPrintStackTrace() {
    noClasses()
        .should()
        .accessField(System.class, "out")
        .because("clean-code.md §3 forbids System.out")
        .check(UI_CLASSES);
    noClasses()
        .should()
        .accessField(System.class, "err")
        .because("clean-code.md §3 forbids System.err")
        .check(UI_CLASSES);
    noClasses()
        .should()
        .callMethodWhere(
            target(owner(assignableTo(Throwable.class)).and(name("printStackTrace"))))
        .because("clean-code.md §3 forbids printStackTrace()")
        .check(UI_CLASSES);
  }

  @Test
  void productionTypesHaveAuthorAndSinceJavadoc() throws IOException {
    Path javaSourceRoot = resolveJavaSourceRoot();
    assertThat(findJavadocViolations(javaSourceRoot))
        .as("clean-code.md §4 requires @author edmaputra and @since on every production type")
        .isEmpty();
  }

  private static Path resolveJavaSourceRoot() {
    Path moduleRelative = Path.of("src/main/java");
    if (Files.isDirectory(moduleRelative)) {
      return moduleRelative;
    }
    Path reactorRelative = Path.of("ed-idp-ui", "src/main/java");
    if (Files.isDirectory(reactorRelative)) {
      return reactorRelative;
    }
    throw new IllegalStateException("Cannot locate ed-idp-ui src/main/java from "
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
