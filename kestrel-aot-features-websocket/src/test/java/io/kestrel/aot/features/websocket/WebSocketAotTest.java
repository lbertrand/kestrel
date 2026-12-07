package io.kestrel.aot.features.websocket;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static org.assertj.core.api.Assertions.assertThat;

import javax.tools.JavaFileObject;

import io.kestrel.aot.core.KestrelAotProcessor;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.Compiler;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class WebSocketAotTest {

  @Test
  void generatesEndpointsWithJsonCodecAndUpgradeHandlerWiring() throws Exception {
    JavaFileObject msg =
        JavaFileObjects.forSourceString(
            "com.example.ChatMessage",
            """
            package com.example;

            import io.kestrel.json.Json;

            @Json
            public record ChatMessage(String body) {}
            """);

    JavaFileObject jsonEndpoint =
        JavaFileObjects.forSourceString(
            "com.example.ChatSocket",
            """
            package com.example;

            import io.kestrel.aot.annotations.Singleton;
            import io.kestrel.aot.websocket.OnClose;
            import io.kestrel.aot.websocket.OnError;
            import io.kestrel.aot.websocket.OnMessage;
            import io.kestrel.aot.websocket.OnOpen;
            import io.kestrel.aot.websocket.WebSocket;
            import io.kestrel.websocket.WebSocketCloseReason;
            import io.kestrel.websocket.WebSocketSession;

            @Singleton
            @WebSocket(value = "/ws/chat/{room}/", maxFrameBytes = 16384, idleTimeout = "PT2M")
            public class ChatSocket {
              @OnOpen
              public void opened(WebSocketSession session) {}

              @OnMessage
              public void onJson(WebSocketSession session, ChatMessage msg) {}

              @OnMessage
              public void onBin(byte[] bytes) {}

              @OnClose
              public void closed(WebSocketCloseReason reason, WebSocketSession session) {}

              @OnError
              public void failed(WebSocketSession session, Throwable error) {}
            }
            """);

    JavaFileObject textEndpoint =
        JavaFileObjects.forSourceString(
            "com.example.EchoSocket",
            """
            package com.example;

            import io.kestrel.aot.annotations.Singleton;
            import io.kestrel.aot.websocket.OnMessage;
            import io.kestrel.aot.websocket.WebSocket;
            import io.kestrel.websocket.WebSocketSession;

            @Singleton
            @WebSocket("/")
            public class EchoSocket {
              @OnMessage
              public void onText(String text, WebSocketSession session) {}
            }
            """);

    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.App",
            """
            package com.example;

            import io.kestrel.aot.annotations.Bean;
            import io.kestrel.aot.annotations.Factory;
            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.websocket.WebSocketUpgradeHandler;

            @Kestrel
            @Factory
            public class App {
              @Bean
              public WebSocketUpgradeHandler upgradeHandler() {
                return WebSocketUpgradeHandler.passThrough();
              }
            }
            """);

    Compilation compilation =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(msg, jsonEndpoint, textEndpoint, app);
    assertThat(compilation).succeeded();

    String chatGenerated =
        compilation
            .generatedSourceFile("com.example.ChatSocket_WebSocketEndpoint")
            .orElseThrow()
            .getCharContent(false)
            .toString();
    assertThat(chatGenerated)
        .contains("JsonCodec.of(ChatMessage.class)")
        .contains("delegate.opened(session)")
        .contains("delegate.onJson(session, payload)")
        .contains("delegate.onBin(message)")
        .contains("delegate.closed(reason, session)")
        .contains("delegate.failed(session, error)");

    String echoGenerated =
        compilation
            .generatedSourceFile("com.example.EchoSocket_WebSocketEndpoint")
            .orElseThrow()
            .getCharContent(false)
            .toString();
    assertThat(echoGenerated).contains("delegate.onText(message, session)");

    String appGenerated =
        compilation
            .generatedSourceFile("com.example.App_AotApplication")
            .orElseThrow()
            .getCharContent(false)
            .toString();
    assertThat(appGenerated)
        .contains("WebSockets.builder()")
        .contains(".upgradeHandler(")
        .contains(".endpoint(\"/\", new EchoSocket_WebSocketEndpoint(")
        .contains(".endpoint(\"/ws/chat/{room}\", new ChatSocket_WebSocketEndpoint(");
  }

  @Test
  void rejectsInvalidWebSocketDeclarations() {
    assertFails(
        "com.example.NoSingleton",
        """
        package com.example;
        import io.kestrel.aot.websocket.WebSocket;
        @WebSocket("/ws")
        public class NoSingleton {}
        """,
        "@Singleton");

    assertFails(
        "com.example.OrphanLifecycle",
        """
        package com.example;
        import io.kestrel.aot.websocket.OnOpen;
        public class OrphanLifecycle {
          @OnOpen public void open() {}
        }
        """,
        "inside a @WebSocket class");

    assertFails(
        "com.example.BadPathAndLimits",
        """
        package com.example;
        import io.kestrel.aot.annotations.Singleton;
        import io.kestrel.aot.websocket.WebSocket;
        @Singleton
        @WebSocket(value = "bad-path", maxFrameBytes = 0, idleTimeout = "not-a-dur")
        public class BadPathAndLimits {}
        """,
        "must start with '/'");

    assertFails(
        "com.example.BadLimits",
        """
        package com.example;
        import io.kestrel.aot.annotations.Singleton;
        import io.kestrel.aot.websocket.WebSocket;
        @Singleton
        @WebSocket(value = "/ws/{a}/{a}", maxFrameBytes = -5, idleTimeout = "PT0S")
        public class BadLimits {}
        """,
        "Invalid or duplicate @WebSocket path parameter");

    assertFails(
        "com.example.ZeroLimits",
        """
        package com.example;
        import io.kestrel.aot.annotations.Singleton;
        import io.kestrel.aot.websocket.WebSocket;
        @Singleton
        @WebSocket(value = "/ws/ok", maxFrameBytes = 0, idleTimeout = "PT0S")
        public class ZeroLimits {}
        """,
        "maxFrameBytes must be > 0");

    assertFails(
        "com.example.BadMethods",
        """
        package com.example;
        import io.kestrel.aot.annotations.Singleton;
        import io.kestrel.aot.websocket.OnClose;
        import io.kestrel.aot.websocket.OnError;
        import io.kestrel.aot.websocket.OnMessage;
        import io.kestrel.aot.websocket.OnOpen;
        import io.kestrel.aot.websocket.WebSocket;
        @Singleton
        @WebSocket("/ws/bad-methods")
        public class BadMethods {
          @OnOpen private void priv() {}
          @OnOpen public static void stat() {}
          @OnOpen public int nonVoid() { return 1; }
          @OnOpen public void open1() {}
          @OnOpen public void open2() {}
          @OnOpen public void openBadParam(String bad) {}
          @OnClose public void close1() {}
          @OnClose public void close2() {}
          @OnError public void err1(String bad) {}
          @OnError public void errOk1(Throwable t) {}
          @OnError public void errOk2(Throwable t) {}
          @OnMessage public void emptyMsg() {}
          @OnMessage public void tooMany(String a, String b) {}
          @OnMessage public void badPayload(Integer num) {}
          @OnMessage public void t1(String s) {}
          @OnMessage public void t2(String s) {}
          @OnMessage public void b1(byte[] b) {}
          @OnMessage public void b2(byte[] b) {}
        }
        """,
        "must not be private or static");

    assertFails(
        "com.example.AbstractWs",
        """
        package com.example;
        import io.kestrel.aot.annotations.Singleton;
        import io.kestrel.aot.websocket.WebSocket;
        @Singleton @WebSocket("/ws/abs")
        public abstract class AbstractWs {}
        """,
        "concrete class");

    assertFails(
        "com.example.NestedOuter",
        """
        package com.example;
        import io.kestrel.aot.annotations.Singleton;
        import io.kestrel.aot.websocket.WebSocket;
        public class NestedOuter {
          @Singleton @WebSocket("/ws/inner")
          public class InnerWs {}
        }
        """,
        "must be static");

    assertFails(
        "com.example.EmptySegWs",
        """
        package com.example;
        import io.kestrel.aot.annotations.Singleton;
        import io.kestrel.aot.websocket.WebSocket;
        @Singleton @WebSocket("/ws//bad")
        public class EmptySegWs {}
        """,
        "empty segments");

    assertFails(
        "com.example.MalformedSegWs",
        """
        package com.example;
        import io.kestrel.aot.annotations.Singleton;
        import io.kestrel.aot.websocket.WebSocket;
        @Singleton @WebSocket("/ws/bad{seg")
        public class MalformedSegWs {}
        """,
        "Malformed @WebSocket path segment");

    JavaFileObject dup1 =
        JavaFileObjects.forSourceString(
            "com.example.DupOne",
            """
            package com.example;
            import io.kestrel.aot.annotations.Singleton;
            import io.kestrel.aot.websocket.WebSocket;
            @Singleton @WebSocket("/ws/{x}") public class DupOne {}
            """);
    JavaFileObject dup2 =
        JavaFileObjects.forSourceString(
            "com.example.DupTwo",
            """
            package com.example;
            import io.kestrel.aot.annotations.Singleton;
            import io.kestrel.aot.websocket.WebSocket;
            @Singleton @WebSocket("/ws/{y}") public class DupTwo {}
            """);
    Compilation dupComp =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(dup1, dup2);
    assertThat(dupComp).failed();
    assertThat(dupComp).hadErrorContaining("Duplicate @WebSocket path template");

    Compilation noAppComp =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(
                JavaFileObjects.forSourceString(
                    "com.example.EmptySocket",
                    """
                    package com.example;
                    import io.kestrel.aot.annotations.Singleton;
                    import io.kestrel.aot.websocket.WebSocket;
                    @Singleton @WebSocket("/ws/empty") public class EmptySocket {}
                    """));
    assertThat(noAppComp).succeeded();
  }

  private static void assertFails(String className, String source, String expectedError) {
    Compilation compilation =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(JavaFileObjects.forSourceString(className, source));
    assertThat(compilation).failed();
    assertThat(compilation).hadErrorContaining(expectedError);
  }
}
