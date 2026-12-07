package io.kestrel.aot.core;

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
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;

import io.kestrel.aot.KestrelAotExtension;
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
public class AppHygieneAotExtension implements KestrelAotExtension {

  static final String GUARDRAILS_OPTION = "kestrel.guardrails";

  private static final String OPTIONAL_TYPE = "java.util.Optional";
  private static final String JSON_ANN = "io.kestrel.json.Json";
  private static final String ROW_MAPPED_ANN = "io.kestrel.aot.jdbc.RowMapped";
  private static final String TABLE_ANN = "io.kestrel.aot.jdbc.Table";
  private static final String CONFIG_PREFIX_ANN = "io.kestrel.aot.annotations.ConfigPrefix";
  private static final Set<String> DTO_ANNOTATIONS =
      Set.of(JSON_ANN, ROW_MAPPED_ANN, TABLE_ANN, CONFIG_PREFIX_ANN);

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
          "java.util.Calendar",
          "java.sql.Date",
          "java.sql.Timestamp",
          "java.sql.Time");

  private static final Set<String> PARAMETERIZED_RAW_CHECK_TYPES =
      Set.of(
          "java.util.List",
          "java.util.Set",
          "java.util.Map",
          "java.util.Collection",
          "java.util.Optional");

  private @org.jspecify.annotations.Nullable ProcessingEnvironment env;
  private @org.jspecify.annotations.Nullable Types types;
  private Diagnostic.Kind severity = Diagnostic.Kind.ERROR;
  private boolean enabled;
  private boolean hasErrors;
  private final Set<String> checkedTypes = new HashSet<>();

  @Override
  public Set<String> getSupportedOptions() {
    return Set.of(GUARDRAILS_OPTION);
  }

  @Override
  public boolean hasErrors() {
    return hasErrors;
  }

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

  private Types requireTypes() {
    return java.util.Objects.requireNonNull(types);
  }

  private ProcessingEnvironment requireEnv() {
    return java.util.Objects.requireNonNull(env);
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(
        Path.class.getName(),
        Singleton.class.getName(),
        Filter.class.getName(),
        Factory.class.getName(),
        Kestrel.class.getName(),
        JSON_ANN,
        ROW_MAPPED_ANN,
        TABLE_ANN,
        CONFIG_PREFIX_ANN);
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    if (!enabled) {
      return;
    }
    Set<TypeElement> beanCandidates = new HashSet<>();
    collectCandidates(roundEnv, Path.class, beanCandidates);
    collectCandidates(roundEnv, Singleton.class, beanCandidates);
    collectCandidates(roundEnv, Filter.class, beanCandidates);
    collectCandidates(roundEnv, Factory.class, beanCandidates);
    collectCandidates(roundEnv, Kestrel.class, beanCandidates);

    for (TypeElement type : beanCandidates) {
      String fqcn = type.getQualifiedName().toString();
      if (checkedTypes.add(fqcn) && !isGeneratedType(type)) {
        inspectType(type);
      }
    }

    inspectDtoCandidates(roundEnv);
  }

  private void inspectDtoCandidates(RoundEnvironment roundEnv) {
    Set<TypeElement> dtoCandidates = new HashSet<>();
    for (String annName : DTO_ANNOTATIONS) {
      TypeElement annType = requireEnv().getElementUtils().getTypeElement(annName);
      if (annType == null) {
        continue;
      }
      for (Element el : roundEnv.getElementsAnnotatedWith(annType)) {
        if (el instanceof TypeElement te
            && (te.getKind() == ElementKind.CLASS || te.getKind() == ElementKind.RECORD)) {
          dtoCandidates.add(te);
        }
      }
    }
    for (TypeElement dto : dtoCandidates) {
      String fqcn = dto.getQualifiedName().toString();
      if (checkedTypes.add("dto:" + fqcn) && !isGeneratedType(dto)) {
        boolean allowOptionalFields = !hasAnnotation(dto, JSON_ANN);
        inspectDto(dto, allowOptionalFields);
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
    if (OPTIONAL_TYPE.equals(requireTypes().erasure(exec.getReturnType()).toString())
        && hasNullableAnnotation(exec, exec.getReturnType())) {
      report(
          exec,
          "Avoid @Nullable Optional on '"
              + exec.getSimpleName()
              + "'; return or pass Optional.empty() instead of null");
    }
    for (VariableElement param : exec.getParameters()) {
      if (OPTIONAL_TYPE.equals(requireTypes().erasure(param.asType()).toString())
          && hasNullableAnnotation(param, param.asType())) {
        report(
            param,
            "Avoid @Nullable Optional on '"
                + param.getSimpleName()
                + "'; return or pass Optional.empty() instead of null");
      }
    }
  }

  private void inspectDto(TypeElement dto, boolean allowOptionalFields) {
    for (Element enclosed : dto.getEnclosedElements()) {
      if (enclosed instanceof VariableElement field && enclosed.getKind() == ElementKind.FIELD) {
        inspectDtoField(field, dto, allowOptionalFields);
      }
    }
  }

  private void inspectDtoField(
      VariableElement field, TypeElement dto, boolean allowOptionalFields) {
    checkMutableModifiers(
        field,
        false,
        "Static DTO field '"
            + field.getSimpleName()
            + "' on '"
            + dto.getSimpleName()
            + "' must be final",
        "",
        "Avoid public mutable field '"
            + field.getSimpleName()
            + "' on DTO '"
            + dto.getSimpleName()
            + "'; prefer Java records or private encapsulated fields");
    String fieldType = requireTypes().erasure(field.asType()).toString();
    if (FORBIDDEN_FIELD_TYPES.contains(fieldType)) {
      report(
          field,
          "Avoid mutable/legacy type '"
              + fieldType
              + "' on DTO '"
              + dto.getSimpleName()
              + "."
              + field.getSimpleName()
              + "'; prefer List, Set, Map, or java.time types");
    } else if (!allowOptionalFields && OPTIONAL_TYPE.equals(fieldType)) {
      report(
          field,
          "Avoid Optional field '"
              + field.getSimpleName()
              + "' on DTO '"
              + dto.getSimpleName()
              + "'; use @Nullable instead and reserve Optional for return types");
    }
    checkRawType(field, field.asType(), dto.getSimpleName().toString());
  }

  private void checkField(VariableElement field, boolean requireFinalInstanceFields) {
    checkMutableModifiers(
        field,
        requireFinalInstanceFields,
        "Static field '"
            + field.getSimpleName()
            + "' must be final on Kestrel beans (avoid mutable global state)",
        "Instance field '"
            + field.getSimpleName()
            + "' on @Path/@Singleton/@Filter bean must be final (use immutable constructor"
            + " dependencies or AtomicReference)",
        "Avoid public mutable field '"
            + field.getSimpleName()
            + "' on Kestrel bean; prefer private final fields");

    TypeMirror erased = requireTypes().erasure(field.asType());
    String fieldType = erased.toString();
    if (OPTIONAL_TYPE.equals(fieldType)) {
      report(
          field,
          "Avoid Optional field '"
              + field.getSimpleName()
              + "' on Kestrel bean; use @Nullable or a concrete dependency and reserve Optional"
              + " for return types");
    } else if (FORBIDDEN_FIELD_TYPES.contains(fieldType)) {
      report(
          field,
          "Avoid mutable/legacy field type '"
              + fieldType
              + "' on Kestrel bean ("
              + field.getSimpleName()
              + "); prefer ConcurrentHashMap, List.copyOf, Instant/LocalDate, or ScopedValue");
    }
    Element enclosing = field.getEnclosingElement();
    String ownerName = enclosing != null ? enclosing.getSimpleName().toString() : "Bean";
    checkRawType(field, field.asType(), ownerName);
  }

  private void checkMutableModifiers(
      VariableElement field,
      boolean requireFinalInstance,
      String nonFinalStaticMsg,
      String nonFinalInstanceMsg,
      String publicMutableMsg) {
    Set<Modifier> modifiers = field.getModifiers();
    if (modifiers.contains(Modifier.STATIC)) {
      if (!modifiers.contains(Modifier.FINAL)) {
        report(field, nonFinalStaticMsg);
      }
      return;
    }
    if (requireFinalInstance && !modifiers.contains(Modifier.FINAL)) {
      report(field, nonFinalInstanceMsg);
    } else if (!requireFinalInstance
        && modifiers.contains(Modifier.PUBLIC)
        && !modifiers.contains(Modifier.FINAL)) {
      report(field, publicMutableMsg);
    }
  }

  private void checkRawType(VariableElement field, TypeMirror type, String ownerName) {
    if (type instanceof DeclaredType dt && dt.asElement() instanceof TypeElement te) {
      String fqcn = te.getQualifiedName().toString();
      if (!te.getTypeParameters().isEmpty()
          && dt.getTypeArguments().isEmpty()
          && PARAMETERIZED_RAW_CHECK_TYPES.contains(fqcn)) {
        report(
            field,
            "Avoid raw type '"
                + fqcn
                + "' on '"
                + ownerName
                + "."
                + field.getSimpleName()
                + "'; specify explicit type arguments");
        return;
      }
      for (TypeMirror arg : dt.getTypeArguments()) {
        checkRawType(field, arg, ownerName);
      }
    }
  }

  private static boolean hasAnnotation(Element element, String fqcn) {
    return element.getAnnotationMirrors().stream()
        .anyMatch(
            mirror ->
                mirror.getAnnotationType().asElement() instanceof TypeElement te
                    && te.getQualifiedName().contentEquals(fqcn));
  }

  private static boolean hasNullableAnnotation(Element element, TypeMirror type) {
    return hasNullableMirror(element.getAnnotationMirrors())
        || hasNullableMirror(type.getAnnotationMirrors());
  }

  private static boolean hasNullableMirror(
      java.util.List<? extends javax.lang.model.element.AnnotationMirror> mirrors) {
    for (var mirror : mirrors) {
      if (mirror.getAnnotationType().asElement().getSimpleName().contentEquals("Nullable")) {
        return true;
      }
    }
    return false;
  }

  private static boolean isGeneratedType(TypeElement type) {
    return type.getAnnotation(javax.annotation.processing.Generated.class) != null
        || type.getQualifiedName().toString().startsWith("io.kestrel.generated.");
  }

  private void report(Element element, String message) {
    if (severity == Diagnostic.Kind.ERROR) {
      hasErrors = true;
    }
    requireEnv().getMessager().printMessage(severity, message, element);
  }
}
