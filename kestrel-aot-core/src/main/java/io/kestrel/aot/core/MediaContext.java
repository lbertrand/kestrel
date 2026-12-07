package io.kestrel.aot.core;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeMirror;

import io.kestrel.aot.api.MediaGenerator;

import com.palantir.javapoet.TypeSpec;
import org.jspecify.annotations.Nullable;

/**
 * Internal context used during AOT processing to track media types, generators, and deduplicated
 * adapter fields keyed by {@code (typeName, generatorClass)}.
 */
class MediaContext {

  record CodecKey(String typeName, String generatorClass) {}

  final Map<String, String> typeToField = new HashMap<>();
  final Map<String, MediaGenerator> typeToGenerator = new HashMap<>();
  private final Map<CodecKey, String> keyToField = new HashMap<>();
  private final Map<CodecKey, MediaGenerator> keyToGenerator = new HashMap<>();
  private final Map<VariableElement, CodecKey> paramKeys = new HashMap<>();
  private final Map<ExecutableElement, CodecKey> returnKeys = new HashMap<>();
  private final Set<String> usedFieldNames = new HashSet<>();

  String register(
      TypeMirror type,
      MediaGenerator gen,
      String suggestedFieldName,
      @Nullable VariableElement param,
      ExecutableElement method,
      TypeSpec.Builder typeBuilder) {
    CodecKey key = new CodecKey(type.toString(), gen.getClass().getName());
    String fieldName = keyToField.get(key);
    if (fieldName == null) {
      fieldName = allocateUniqueFieldName(suggestedFieldName);
      keyToField.put(key, fieldName);
      keyToGenerator.put(key, gen);
      typeToField.putIfAbsent(type.toString(), fieldName);
      typeToGenerator.putIfAbsent(type.toString(), gen);
      gen.generateStaticField(fieldName, type).ifPresent(typeBuilder::addField);
    }
    if (param != null) {
      paramKeys.put(param, key);
    } else {
      returnKeys.put(method, key);
    }
    return fieldName;
  }

  @Nullable String fieldFor(VariableElement param, TypeMirror type) {
    CodecKey key = paramKeys.get(param);
    return key != null ? keyToField.get(key) : typeToField.get(type.toString());
  }

  @Nullable MediaGenerator generatorFor(VariableElement param, TypeMirror type) {
    CodecKey key = paramKeys.get(param);
    return key != null ? keyToGenerator.get(key) : typeToGenerator.get(type.toString());
  }

  @Nullable String returnFieldFor(ExecutableElement method, TypeMirror type) {
    CodecKey key = returnKeys.get(method);
    return key != null ? keyToField.get(key) : typeToField.get(type.toString());
  }

  @Nullable MediaGenerator returnGeneratorFor(ExecutableElement method, TypeMirror type) {
    CodecKey key = returnKeys.get(method);
    return key != null ? keyToGenerator.get(key) : typeToGenerator.get(type.toString());
  }

  private String allocateUniqueFieldName(String base) {
    if (usedFieldNames.add(base)) {
      return base;
    }
    int suffix = 2;
    while (!usedFieldNames.add(base + "_" + suffix)) {
      suffix++;
    }
    return base + "_" + suffix;
  }
}
