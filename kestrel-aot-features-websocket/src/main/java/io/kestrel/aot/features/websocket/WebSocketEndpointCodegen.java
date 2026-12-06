package io.kestrel.aot.features.websocket;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeMirror;

import io.kestrel.aot.support.ElementSupport;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import org.jspecify.annotations.Nullable;

/**
 * Generates {@code <Endpoint>_WebSocketEndpoint} adapters implementing {@code WebSocketEndpoint}.
 */
final class WebSocketEndpointCodegen {

  static final String GENERATED_DEFAULT_PACKAGE = "io.kestrel.generated";
  static final String SESSION_FQN = "io.kestrel.websocket.WebSocketSession";
  static final String CLOSE_REASON_FQN = "io.kestrel.websocket.WebSocketCloseReason";
  private static final ClassName WS_ENDPOINT =
      ClassName.get("io.kestrel.websocket", "WebSocketEndpoint");
  private static final ClassName WS_SESSION =
      ClassName.get("io.kestrel.websocket", "WebSocketSession");
  private static final ClassName WS_CLOSE_REASON =
      ClassName.get("io.kestrel.websocket", "WebSocketCloseReason");
  private static final ClassName JSON_CODEC = ClassName.get("io.kestrel.media.json", "JsonCodec");
  private static final ClassName BYTE_ARRAY_INPUT_STREAM =
      ClassName.get(ByteArrayInputStream.class);
  private static final ClassName STANDARD_CHARSETS = ClassName.get(StandardCharsets.class);

  private WebSocketEndpointCodegen() {}

  static ClassName generatedClassName(ProcessingEnvironment env, TypeElement owner) {
    String pkg = env.getElementUtils().getPackageOf(owner).getQualifiedName().toString();
    if (pkg.isEmpty()) {
      pkg = GENERATED_DEFAULT_PACKAGE;
    }
    return ClassName.get(pkg, ElementSupport.enclosingSafeName(owner, "_WebSocketEndpoint"));
  }

  static void generate(ProcessingEnvironment env, EndpointModel model) throws IOException {
    ClassName ownerClass = ClassName.get(model.owner());
    ClassName generated = generatedClassName(env, model.owner());

    TypeSpec.Builder type =
        TypeSpec.classBuilder(generated.simpleName())
            .addAnnotation(ElementSupport.generatedAnnotation())
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addSuperinterface(WS_ENDPOINT)
            .addField(ownerClass, "delegate", Modifier.PRIVATE, Modifier.FINAL)
            .addMethod(
                MethodSpec.constructorBuilder()
                    .addModifiers(Modifier.PUBLIC)
                    .addParameter(ownerClass, "delegate")
                    .addStatement(
                        "this.delegate = $T.requireNonNull(delegate, \"delegate must not be null\")",
                        Objects.class)
                    .build());

    if (model.jsonPayloadType() != null) {
      TypeName payloadType = TypeName.get(model.jsonPayloadType());
      type.addField(
          FieldSpec.builder(
                  ParameterizedTypeName.get(JSON_CODEC, payloadType),
                  "MESSAGE_CODEC",
                  Modifier.PRIVATE,
                  Modifier.STATIC,
                  Modifier.FINAL)
              .initializer("$T.of($T.class)", JSON_CODEC, payloadType)
              .build());
    }

    if (model.onOpen() != null) {
      type.addMethod(buildSimpleLifecycle("onOpen", model.onOpen(), WS_SESSION, "session", null));
    }
    if (model.onText() != null) {
      type.addMethod(buildOnText(model.onText(), model.jsonPayloadType() != null));
    }
    if (model.onBinary() != null) {
      type.addMethod(
          buildSimpleLifecycle(
              "onBinary", model.onBinary(), TypeName.get(byte[].class), "message", "byte[]"));
    }
    if (model.onClose() != null) {
      type.addMethod(
          buildSimpleLifecycle(
              "onClose", model.onClose(), WS_CLOSE_REASON, "reason", CLOSE_REASON_FQN));
    }
    if (model.onError() != null) {
      type.addMethod(
          buildSimpleLifecycle(
              "onError",
              model.onError(),
              ClassName.get(Throwable.class),
              "error",
              Throwable.class.getName()));
    }

    JavaFile.builder(generated.packageName(), type.build()).build().writeTo(env.getFiler());
  }

  private static MethodSpec buildSimpleLifecycle(
      String methodName,
      ExecutableElement target,
      TypeName secondParamType,
      String secondParamName,
      @Nullable String expectedSecondFqn) {
    MethodSpec.Builder mb =
        MethodSpec.methodBuilder(methodName)
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .addParameter(WS_SESSION, "session");
    if (expectedSecondFqn != null) {
      mb.addParameter(secondParamType, secondParamName);
    }
    String args = formatArgs(target, secondParamName, expectedSecondFqn);
    mb.addStatement("delegate.$L($L)", target.getSimpleName(), args);
    return mb.build();
  }

  private static MethodSpec buildOnText(ExecutableElement target, boolean jsonPayload) {
    MethodSpec.Builder mb =
        MethodSpec.methodBuilder("onText")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .addParameter(WS_SESSION, "session")
            .addParameter(String.class, "message");
    if (jsonPayload) {
      mb.addStatement(
          "var payload = MESSAGE_CODEC.read(new $T(message.getBytes($T.UTF_8)))",
          BYTE_ARRAY_INPUT_STREAM,
          STANDARD_CHARSETS);
      mb.addStatement(
          "delegate.$L($L)", target.getSimpleName(), formatArgs(target, "payload", null));
    } else {
      mb.addStatement(
          "delegate.$L($L)",
          target.getSimpleName(),
          formatArgs(target, "message", String.class.getName()));
    }
    return mb.build();
  }

  private static String formatArgs(
      ExecutableElement target, String secondName, @Nullable String expectedSecondFqn) {
    StringBuilder sb = new StringBuilder();
    for (VariableElement param : target.getParameters()) {
      if (!sb.isEmpty()) {
        sb.append(", ");
      }
      String typeStr = param.asType().toString();
      if (SESSION_FQN.equals(typeStr)) {
        sb.append("session");
      } else if (expectedSecondFqn == null || expectedSecondFqn.equals(typeStr)) {
        sb.append(secondName);
      }
    }
    return sb.toString();
  }

  record EndpointModel(
      TypeElement owner,
      String path,
      String normalizedKey,
      int maxFrameBytes,
      String idleTimeout,
      @Nullable ExecutableElement onOpen,
      @Nullable ExecutableElement onText,
      @Nullable TypeMirror jsonPayloadType,
      @Nullable ExecutableElement onBinary,
      @Nullable ExecutableElement onClose,
      @Nullable ExecutableElement onError) {}
}
