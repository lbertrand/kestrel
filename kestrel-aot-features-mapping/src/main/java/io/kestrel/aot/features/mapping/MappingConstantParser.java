package io.kestrel.aot.features.mapping;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.tools.Diagnostic;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import org.jspecify.annotations.Nullable;

/** Parses {@code @Mapping(constant = "...")} literals into compile-time JavaPoet expressions. */
final class MappingConstantParser {

  private final ProcessingEnvironment env;

  MappingConstantParser(ProcessingEnvironment env) {
    this.env = env;
  }

  @Nullable CodeBlock parse(String raw, TypeMirror targetType, Element anchor, String targetName) {
    if (targetType instanceof DeclaredType dt
        && "java.util.Optional".equals(((TypeElement) dt.asElement()).getQualifiedName().toString())
        && dt.getTypeArguments().size() == 1) {
      CodeBlock inner = parseConcrete(raw, dt.getTypeArguments().getFirst(), anchor, targetName);
      return inner == null ? null : CodeBlock.of("$T.of($L)", Optional.class, inner);
    }
    return parseConcrete(raw, targetType, anchor, targetName);
  }

  private @Nullable CodeBlock parseConcrete(
      String raw, TypeMirror targetType, Element anchor, String targetName) {
    if (targetType.getKind().isPrimitive()) {
      return parsePrimitive(raw, targetType.getKind(), anchor, targetName);
    }
    String fqcn = targetType.toString();
    CodeBlock boxed = parseBoxedOrNumeric(raw, fqcn, anchor, targetName);
    if (boxed != null || isBoxedOrNumeric(fqcn)) {
      return boxed;
    }
    if ("java.lang.String".equals(fqcn)) {
      return CodeBlock.of("$S", raw);
    }
    CodeBlock temporalOrId = parseTemporalOrUuid(raw, fqcn, anchor, targetName);
    if (temporalOrId != null || isTemporalOrUuid(fqcn)) {
      return temporalOrId;
    }
    if (targetType instanceof DeclaredType dt
        && dt.asElement() instanceof TypeElement te
        && te.getKind() == ElementKind.ENUM) {
      return parseEnum(raw, te, anchor, targetName);
    }
    error(anchor, "Unsupported @Mapping constant type for '" + targetName + "': " + fqcn);
    return null;
  }

  private @Nullable CodeBlock parsePrimitive(
      String raw, TypeKind kind, Element anchor, String targetName) {
    try {
      return switch (kind) {
        case BOOLEAN -> CodeBlock.of("$L", parseStrictBoolean(raw));
        case INT -> CodeBlock.of("$L", Integer.parseInt(raw.trim()));
        case LONG -> CodeBlock.of("$LL", Long.parseLong(raw.trim()));
        case DOUBLE -> CodeBlock.of("$LD", Double.parseDouble(raw.trim()));
        case FLOAT -> CodeBlock.of("$LF", Float.parseFloat(raw.trim()));
        case SHORT -> CodeBlock.of("(short) $L", Short.parseShort(raw.trim()));
        case BYTE -> CodeBlock.of("(byte) $L", Byte.parseByte(raw.trim()));
        default -> {
          error(anchor, "Unsupported primitive constant type for '" + targetName + "': " + kind);
          yield null;
        }
      };
    } catch (IllegalArgumentException e) {
      error(anchor, "Invalid constant '" + raw + "' for '" + targetName + "': " + e.getMessage());
      return null;
    }
  }

  private @Nullable CodeBlock parseBoxedOrNumeric(
      String raw, String fqcn, Element anchor, String targetName) {
    try {
      return switch (fqcn) {
        case "java.lang.Boolean" ->
            CodeBlock.of("$T.valueOf($L)", Boolean.class, parseStrictBoolean(raw));
        case "java.lang.Integer" ->
            CodeBlock.of("$T.valueOf($L)", Integer.class, Integer.parseInt(raw.trim()));
        case "java.lang.Long" ->
            CodeBlock.of("$T.valueOf($LL)", Long.class, Long.parseLong(raw.trim()));
        case "java.lang.Double" ->
            CodeBlock.of("$T.valueOf($LD)", Double.class, Double.parseDouble(raw.trim()));
        case "java.lang.Float" ->
            CodeBlock.of("$T.valueOf($LF)", Float.class, Float.parseFloat(raw.trim()));
        case "java.lang.Short" ->
            CodeBlock.of("$T.valueOf((short) $L)", Short.class, Short.parseShort(raw.trim()));
        case "java.lang.Byte" ->
            CodeBlock.of("$T.valueOf((byte) $L)", Byte.class, Byte.parseByte(raw.trim()));
        case "java.math.BigDecimal" -> {
          new BigDecimal(raw.trim());
          yield CodeBlock.of("new $T($S)", BigDecimal.class, raw.trim());
        }
        default -> null;
      };
    } catch (IllegalArgumentException e) {
      error(anchor, "Invalid constant '" + raw + "' for '" + targetName + "': " + e.getMessage());
      return null;
    }
  }

  private @Nullable CodeBlock parseTemporalOrUuid(
      String raw, String fqcn, Element anchor, String targetName) {
    String trimmed = raw.trim();
    try {
      return switch (fqcn) {
        case "java.util.UUID" -> {
          UUID.fromString(trimmed);
          yield CodeBlock.of("$T.fromString($S)", UUID.class, trimmed);
        }
        case "java.time.Instant" -> {
          Instant.parse(trimmed);
          yield CodeBlock.of("$T.parse($S)", Instant.class, trimmed);
        }
        case "java.time.LocalDate" -> {
          LocalDate.parse(trimmed);
          yield CodeBlock.of("$T.parse($S)", LocalDate.class, trimmed);
        }
        case "java.time.LocalDateTime" -> {
          LocalDateTime.parse(trimmed);
          yield CodeBlock.of("$T.parse($S)", LocalDateTime.class, trimmed);
        }
        case "java.time.Duration" -> {
          Duration.parse(trimmed);
          yield CodeBlock.of("$T.parse($S)", Duration.class, trimmed);
        }
        default -> null;
      };
    } catch (IllegalArgumentException | java.time.format.DateTimeParseException e) {
      error(anchor, "Invalid constant '" + raw + "' for '" + targetName + "': " + e.getMessage());
      return null;
    }
  }

  private @Nullable CodeBlock parseEnum(
      String raw, TypeElement enumType, Element anchor, String targetName) {
    String constantName = raw.trim();
    boolean exists =
        enumType.getEnclosedElements().stream()
            .anyMatch(
                e ->
                    e.getKind() == ElementKind.ENUM_CONSTANT
                        && constantName.equals(e.getSimpleName().toString()));
    if (!exists) {
      error(
          anchor,
          "Unknown enum constant '"
              + constantName
              + "' for "
              + enumType.getQualifiedName()
              + " ("
              + targetName
              + ")");
      return null;
    }
    return CodeBlock.of("$T.$L", ClassName.get(enumType), constantName);
  }

  private static boolean parseStrictBoolean(String raw) {
    String trimmed = raw.trim();
    if ("true".equals(trimmed)) {
      return true;
    }
    if ("false".equals(trimmed)) {
      return false;
    }
    throw new IllegalArgumentException("Expected 'true' or 'false'");
  }

  private static boolean isBoxedOrNumeric(String fqcn) {
    return switch (fqcn) {
      case "java.lang.Boolean",
          "java.lang.Integer",
          "java.lang.Long",
          "java.lang.Double",
          "java.lang.Float",
          "java.lang.Short",
          "java.lang.Byte",
          "java.math.BigDecimal" ->
          true;
      default -> false;
    };
  }

  private static boolean isTemporalOrUuid(String fqcn) {
    return switch (fqcn) {
      case "java.util.UUID",
          "java.time.Instant",
          "java.time.LocalDate",
          "java.time.LocalDateTime",
          "java.time.Duration" ->
          true;
      default -> false;
    };
  }

  private void error(Element anchor, String message) {
    env.getMessager().printMessage(Diagnostic.Kind.ERROR, message, anchor);
  }
}
