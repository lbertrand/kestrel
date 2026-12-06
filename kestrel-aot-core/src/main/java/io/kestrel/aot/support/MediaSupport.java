package io.kestrel.aot.support;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;

import io.kestrel.aot.api.MediaGenerator;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.TypeName;

/**
 * Shared {@link MediaGenerator} discovery, {@code @Json} marker checks, and deduplicated {@code
 * JsonCodec<T>} hoisting helpers for AOT extensions.
 */
public final class MediaSupport {

  private static final String JSON_ANN_FQN = "io.kestrel.json.Json";
  private static final ClassName JSON_CODEC_CLASS =
      ClassName.get("io.kestrel.media.json", "JsonCodec");

  private MediaSupport() {}

  /** Loads and initializes all {@link MediaGenerator} implementations from the SPI classpath. */
  public static List<MediaGenerator> loadMediaGenerators(ProcessingEnvironment processingEnv) {
    List<MediaGenerator> generators = new ArrayList<>();
    ServiceLoader.load(MediaGenerator.class, MediaSupport.class.getClassLoader())
        .forEach(
            gen -> {
              gen.init(processingEnv);
              generators.add(gen);
            });
    return List.copyOf(generators);
  }

  /** Returns whether {@code type} is a {@link DeclaredType} annotated with {@code @Json}. */
  public static boolean isJsonAnnotated(TypeMirror type) {
    if (type.getKind() != TypeKind.DECLARED || !(type instanceof DeclaredType dt)) {
      return false;
    }
    return dt.asElement() instanceof TypeElement te
        && AnnotationMirrors.hasAnnotation(te, JSON_ANN_FQN);
  }

  /**
   * Deduplicates {@code JsonCodec.of(T.class)} local variable declarations across
   * handlers/listeners sharing the same {@code @Json} payload type.
   */
  public static final class JsonCodecHoister {

    private final String prefix;
    private final Map<String, CodecBinding> byPayloadFqn = new LinkedHashMap<>();

    public JsonCodecHoister(String varPrefix) {
      this.prefix = varPrefix;
    }

    /** Returns the existing or newly allocated {@code JsonCodec<T>} local variable name. */
    public String acquireVar(TypeMirror payloadType) {
      String key = payloadType.toString();
      CodecBinding existing = byPayloadFqn.get(key);
      if (existing != null) {
        return existing.varName();
      }
      String varName = prefix + byPayloadFqn.size();
      TypeName rawType = TypeName.get(payloadType);
      CodeBlock statement =
          CodeBlock.of(
              "$T<$T> $L = $T.of($T.class);\n",
              JSON_CODEC_CLASS,
              rawType,
              varName,
              JSON_CODEC_CLASS,
              rawType);
      byPayloadFqn.put(key, new CodecBinding(varName, statement));
      return varName;
    }

    /**
     * Appends all deduplicated {@code JsonCodec} local variable declarations into {@code block}.
     */
    public void emitDeclarations(CodeBlock.Builder block) {
      for (CodecBinding binding : byPayloadFqn.values()) {
        block.add(binding.declaration());
      }
    }

    private record CodecBinding(String varName, CodeBlock declaration) {}
  }
}
