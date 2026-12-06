package io.kestrel.aot.features.security;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.tools.Diagnostic;

import io.kestrel.aot.api.RouteGuardGenerator;
import io.kestrel.aot.security.Authenticated;
import io.kestrel.aot.security.Authorize;
import io.kestrel.aot.security.Match;
import io.kestrel.aot.security.RequiresPermission;
import io.kestrel.aot.security.RolesAllowed;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.TypeSpec;
import org.jspecify.annotations.Nullable;

/**
 * Compile-time {@link RouteGuardGenerator} emitting zero-overhead authentication, role, permission,
 * and {@link Authorize} policy checks plus {@code Principal} parameter bindings into {@code
 * *_RouteProvider}.
 */
@AutoService(RouteGuardGenerator.class)
public class SecurityRouteGuardGenerator implements RouteGuardGenerator {

  private static final ClassName SECURITY_CONTEXT =
      ClassName.get("io.kestrel.security", "SecurityContext");
  private static final ClassName AUTHORIZATION =
      ClassName.get("io.kestrel.security", "Authorization");
  private static final ClassName FORBIDDEN_EXCEPTION =
      ClassName.get("io.kestrel.security", "ForbiddenException");
  private static final String PRINCIPAL_FQN = "io.kestrel.security.Principal";
  private static final String OPTIONAL_PRINCIPAL_FQN =
      "java.util.Optional<io.kestrel.security.Principal>";
  private static final String POLICY_FQN = "io.kestrel.security.AuthorizationPolicy";
  private static final String AUTHORIZE_FQN = Authorize.class.getName();

  private final Set<String> validatedClassTargets = new HashSet<>();
  private @Nullable ProcessingEnvironment env;

  private ProcessingEnvironment requireEnv() {
    return Objects.requireNonNull(env, "ProcessingEnvironment not initialized");
  }

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.env = processingEnv;
  }

  @Override
  public int order() {
    return -1000;
  }

  @Override
  public Set<TypeElement> requiredBeans(TypeElement controller, List<ExecutableElement> methods) {
    Set<TypeElement> policies = new LinkedHashSet<>();
    extractPolicyBean(controller).ifPresent(policies::add);
    for (ExecutableElement method : methods) {
      extractPolicyBean(method).ifPresent(policies::add);
    }
    return policies;
  }

  @Override
  public Optional<CodeBlock> generateRouteGuard(
      TypeElement controller,
      ExecutableElement method,
      TypeSpec.Builder providerBuilder,
      Map<String, String> collaboratorFields) {
    boolean hasAuth = hasAnySecurityAnnotation(controller) || hasAnySecurityAnnotation(method);
    if (!hasAuth) {
      return Optional.empty();
    }
    CodeBlock.Builder guard = CodeBlock.builder();
    guard.addStatement("var kestrelPrincipal = $T.require()", SECURITY_CONTEXT);
    emitRolesCheck(guard, controller.getAnnotation(RolesAllowed.class), controller);
    emitRolesCheck(guard, method.getAnnotation(RolesAllowed.class), method);
    emitPermissionsCheck(guard, controller.getAnnotation(RequiresPermission.class), controller);
    emitPermissionsCheck(guard, method.getAnnotation(RequiresPermission.class), method);
    emitPolicyCheck(guard, controller, collaboratorFields);
    emitPolicyCheck(guard, method, collaboratorFields);
    return Optional.of(guard.build());
  }

  @Override
  public Optional<CodeBlock> generateParameterBinding(
      VariableElement param, String argName, TypeSpec.Builder providerBuilder) {
    String typeStr = param.asType().toString();
    if (PRINCIPAL_FQN.equals(typeStr)) {
      if (param.getEnclosingElement() instanceof ExecutableElement method
          && method.getEnclosingElement() instanceof TypeElement controller
          && (hasAnySecurityAnnotation(controller) || hasAnySecurityAnnotation(method))) {
        return Optional.of(CodeBlock.of("var $L = kestrelPrincipal;\n", argName));
      }
      return Optional.of(CodeBlock.of("var $L = $T.require();\n", argName, SECURITY_CONTEXT));
    }
    if (OPTIONAL_PRINCIPAL_FQN.equals(typeStr)) {
      return Optional.of(CodeBlock.of("var $L = $T.current();\n", argName, SECURITY_CONTEXT));
    }
    return Optional.empty();
  }

  private boolean hasAnySecurityAnnotation(Element el) {
    return el.getAnnotation(Authenticated.class) != null
        || el.getAnnotation(RolesAllowed.class) != null
        || el.getAnnotation(RequiresPermission.class) != null
        || el.getAnnotation(Authorize.class) != null;
  }

  private void emitRolesCheck(
      CodeBlock.Builder guard, @Nullable RolesAllowed roles, Element anchor) {
    if (roles == null) {
      return;
    }
    String[] values = validateNonBlankValues(roles.value(), "@RolesAllowed", anchor);
    if (values == null) {
      return;
    }
    String helper = roles.match() == Match.ALL ? "requireAllRoles" : "requireAnyRole";
    emitHelperCall(guard, helper, values);
  }

  private void emitPermissionsCheck(
      CodeBlock.Builder guard, @Nullable RequiresPermission perms, Element anchor) {
    if (perms == null) {
      return;
    }
    String[] values = validateNonBlankValues(perms.value(), "@RequiresPermission", anchor);
    if (values == null) {
      return;
    }
    String helper = perms.match() == Match.ANY ? "requireAnyPermission" : "requireAllPermissions";
    emitHelperCall(guard, helper, values);
  }

  private void emitHelperCall(CodeBlock.Builder guard, String helper, String[] values) {
    guard.add("$T.$L(kestrelPrincipal", AUTHORIZATION, helper);
    for (String val : values) {
      guard.add(", $S", val.trim());
    }
    guard.add(");\n");
  }

  private String @Nullable [] validateNonBlankValues(
      String[] values, String annName, Element anchor) {
    if (values.length == 0) {
      reportOnce(anchor, annName, annName + " must specify at least one value");
      return null;
    }
    Set<String> seen = new HashSet<>();
    for (String value : values) {
      if (value == null || value.isBlank()) {
        reportOnce(anchor, annName, annName + " values must not be blank");
        return null;
      }
      String trimmed = value.trim();
      if (!seen.add(trimmed)) {
        reportOnce(anchor, annName, annName + " contains duplicate value '" + trimmed + "'");
        return null;
      }
    }
    return values;
  }

  private void reportOnce(Element anchor, String annName, String message) {
    if (!(anchor instanceof TypeElement te)
        || validatedClassTargets.add(annName + ":" + te.getQualifiedName())) {
      error(anchor, message);
    }
  }

  private void emitPolicyCheck(
      CodeBlock.Builder guard, Element target, Map<String, String> collaboratorFields) {
    Optional<TypeElement> policyOpt = extractPolicyBean(target);
    if (policyOpt.isEmpty()) {
      return;
    }
    String fqcn = policyOpt.get().getQualifiedName().toString();
    String field = collaboratorFields.get(fqcn);
    if (field == null) {
      return;
    }
    guard.beginControlFlow("if (!$L.isAllowed(kestrelPrincipal, req))", field);
    guard.addStatement("throw new $T($S)", FORBIDDEN_EXCEPTION, "Access denied by policy");
    guard.endControlFlow();
  }

  private Optional<TypeElement> extractPolicyBean(Element element) {
    AnnotationMirror mirror = findAuthorizeMirror(element);
    if (mirror == null) {
      return Optional.empty();
    }
    TypeMirror policyType = extractValueType(mirror);
    if (!(policyType instanceof DeclaredType dt) || !(dt.asElement() instanceof TypeElement te)) {
      error(element, "@Authorize value must be a concrete AuthorizationPolicy class");
      return Optional.empty();
    }
    if (!isValidPolicyClass(te, element)) {
      return Optional.empty();
    }
    return Optional.of(te);
  }

  private boolean isValidPolicyClass(TypeElement te, Element anchor) {
    if (te.getKind() != ElementKind.CLASS || te.getModifiers().contains(Modifier.ABSTRACT)) {
      error(anchor, "@Authorize policy must be a concrete class: " + te.getQualifiedName());
      return false;
    }
    TypeElement policyInterface = requireEnv().getElementUtils().getTypeElement(POLICY_FQN);
    if (policyInterface != null
        && !requireEnv().getTypeUtils().isAssignable(te.asType(), policyInterface.asType())) {
      error(
          anchor, "@Authorize policy must implement " + POLICY_FQN + ": " + te.getQualifiedName());
      return false;
    }
    return true;
  }

  private static @Nullable AnnotationMirror findAuthorizeMirror(Element element) {
    for (AnnotationMirror mirror : element.getAnnotationMirrors()) {
      if (AUTHORIZE_FQN.equals(mirror.getAnnotationType().toString())) {
        return mirror;
      }
    }
    return null;
  }

  private static @Nullable TypeMirror extractValueType(AnnotationMirror mirror) {
    for (var entry : mirror.getElementValues().entrySet()) {
      if ("value".equals(entry.getKey().getSimpleName().toString())) {
        AnnotationValue val = entry.getValue();
        if (val.getValue() instanceof TypeMirror tm) {
          return tm;
        }
      }
    }
    return null;
  }

  private void error(Element element, String message) {
    requireEnv().getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
  }
}
