package io.kestrel.aot;

import java.util.HashSet;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;

import io.kestrel.aot.annotations.Factory;
import io.kestrel.aot.annotations.Filter;
import io.kestrel.aot.annotations.Kestrel;
import io.kestrel.aot.annotations.Path;
import io.kestrel.aot.annotations.Singleton;

import com.google.auto.service.AutoService;

/**
 * Compile-time {@link KestrelAotExtension} enforcing virtual-thread hygiene, immutability, and
 * thread-safety best practices on user-written Kestrel beans ({@code @Path}, {@code @Singleton},
 * {@code @Filter}, {@code @Factory}, {@code @Kestrel}).
 *
 * <p>Controlled via {@code -Akestrel.guardrails=strict|warn|off} (default {@code strict}).
 */
@AutoService(KestrelAotExtension.class)
@org.jspecify.annotations.NullUnmarked
public class AppHygieneAotExtension implements KestrelAotExtension {

  static final String GUARDRAILS_OPTION = "kestrel.guardrails";

  private static final Set<String> FORBIDDEN_FIELD_TYPES =
      Set.of(
          "java.lang.ThreadLocal",
          "java.util.HashMap",
          "java.util.LinkedHashMap",
          "java.util.ArrayList",
          "java.util.HashSet",
          "java.util.LinkedList",
          "java.util.Hashtable",
          "java.util.Vector",
          "java.util.Stack",
          "java.util.Properties",
          "java.text.SimpleDateFormat",
          "java.text.DateFormat",
          "java.util.Date",
          "java.util.Calendar");

  private ProcessingEnvironment env;
  private Types types;
  private Diagnostic.Kind severity;
  private boolean enabled;
  private final Set<String> checkedTypes = new HashSet<>();

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.env = processingEnv;
    this.types = processingEnv.getTypeUtils();
    String mode = processingEnv.getOptions().getOrDefault(GUARDRAILS_OPTION, "strict").trim();
    if ("off".equalsIgnoreCase(mode)) {
      this.enabled = false;
      this.severity = Diagnostic.Kind.NOTE;
    } else if ("warn".equalsIgnoreCase(mode)) {
      this.enabled = true;
      this.severity = Diagnostic.Kind.WARNING;
    } else {
      this.enabled = true;
      this.severity = Diagnostic.Kind.ERROR;
    }
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(
        Path.class.getName(),
        Singleton.class.getName(),
        Filter.class.getName(),
        Factory.class.getName(),
        Kestrel.class.getName());
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    if (!enabled) {
      return;
    }
    Set<TypeElement> candidates = new HashSet<>();
    collectCandidates(roundEnv, Path.class, candidates);
    collectCandidates(roundEnv, Singleton.class, candidates);
    collectCandidates(roundEnv, Filter.class, candidates);
    collectCandidates(roundEnv, Factory.class, candidates);
    collectCandidates(roundEnv, Kestrel.class, candidates);

    for (TypeElement type : candidates) {
      String fqcn = type.getQualifiedName().toString();
      if (checkedTypes.add(fqcn) && !isGeneratedType(fqcn)) {
        inspectType(type);
      }
    }
  }

  @Override
  public void generateInitial() {}

  @Override
  public void generate() {}

  private static void collectCandidates(
      RoundEnvironment roundEnv,
      Class<? extends java.lang.annotation.Annotation> annotation,
      Set<TypeElement> target) {
    for (Element el : roundEnv.getElementsAnnotatedWith(annotation)) {
      if (el instanceof TypeElement te && te.getKind() == ElementKind.CLASS) {
        target.add(te);
      }
    }
  }

  private void inspectType(TypeElement type) {
    boolean requireFinalInstanceFields =
        type.getAnnotation(Path.class) != null
            || type.getAnnotation(Singleton.class) != null
            || type.getAnnotation(Filter.class) != null;

    for (Element enclosed : type.getEnclosedElements()) {
      if (enclosed instanceof ExecutableElement exec) {
        checkMethod(exec);
      } else if (enclosed instanceof VariableElement field
          && enclosed.getKind() == ElementKind.FIELD) {
        checkField(field, requireFinalInstanceFields);
      }
    }
  }

  private void checkMethod(ExecutableElement exec) {
    if (exec.getModifiers().contains(Modifier.SYNCHRONIZED)
        && !exec.getModifiers().contains(Modifier.ABSTRACT)) {
      report(
          exec,
          "Avoid 'synchronized' methods on Kestrel virtual-thread beans ("
              + exec.getSimpleName()
              + "); use ReentrantLock or atomic types to prevent carrier-thread pinning");
    }
  }

  private void checkField(VariableElement field, boolean requireFinalInstanceFields) {
    Set<Modifier> modifiers = field.getModifiers();
    if (modifiers.contains(Modifier.STATIC)) {
      if (!modifiers.contains(Modifier.FINAL)) {
        report(
            field,
            "Static field '"
                + field.getSimpleName()
                + "' must be final on Kestrel beans (avoid mutable global state)");
      }
    } else if (requireFinalInstanceFields && !modifiers.contains(Modifier.FINAL)) {
      report(
          field,
          "Instance field '"
              + field.getSimpleName()
              + "' on @Path/@Singleton/@Filter bean must be final (use immutable constructor"
              + " dependencies or AtomicReference)");
    }

    TypeMirror erased = types.erasure(field.asType());
    String fieldType = erased.toString();
    if (FORBIDDEN_FIELD_TYPES.contains(fieldType)) {
      report(
          field,
          "Avoid mutable/legacy field type '"
              + fieldType
              + "' on Kestrel bean ("
              + field.getSimpleName()
              + "); prefer ConcurrentHashMap, List.copyOf, Instant/LocalDate, or ScopedValue");
    }
  }

  private static boolean isGeneratedType(String fqcn) {
    return fqcn.startsWith("io.kestrel.generated.")
        || fqcn.endsWith("_RouteProvider")
        || fqcn.endsWith("_Impl")
        || fqcn.endsWith("_AotApplication")
        || fqcn.endsWith("_RowMapper")
        || fqcn.endsWith("_Validator")
        || fqcn.endsWith("_ConfigReader")
        || fqcn.endsWith("_HttpClientImpl");
  }

  private void report(Element element, String message) {
    env.getMessager().printMessage(severity, message, element);
  }
}
