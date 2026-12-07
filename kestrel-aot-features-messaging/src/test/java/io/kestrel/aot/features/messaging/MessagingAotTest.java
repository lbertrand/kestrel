package io.kestrel.aot.features.messaging;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static org.assertj.core.api.Assertions.assertThat;

import javax.tools.JavaFileObject;

import io.kestrel.aot.core.KestrelAotProcessor;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.Compiler;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class MessagingAotTest {

  @Test
  void wiresListenersIntoKafkaConsumerOrInMemoryBusWithHoistedJsonCodec() throws Exception {
    JavaFileObject eventDto =
        JavaFileObjects.forSourceString(
            "com.example.OrderCreated",
            """
            package com.example;

            import io.kestrel.json.Json;

            @Json
            public record OrderCreated(String id) {}
            """);

    JavaFileObject listeners =
        JavaFileObjects.forSourceString(
            "com.example.OrderListeners",
            """
            package com.example;

            import io.kestrel.aot.annotations.Singleton;
            import io.kestrel.aot.messaging.MessageListener;
            import io.kestrel.messaging.Message;

            @Singleton
            public class OrderListeners {
              @MessageListener(topic = "orders.json", groupId = "orders-grp", concurrency = 2)
              public void onJson(OrderCreated event) {}

              @MessageListener(topic = "orders.raw")
              public void onRaw(Message msg) {}

              @MessageListener(topic = "orders.text")
              public void onText(String text) {}

              @MessageListener(topic = "orders.bytes")
              public void onBytes(byte[] bytes) {}
            }
            """);

    JavaFileObject kafkaApp =
        JavaFileObjects.forSourceString(
            "com.example.KafkaApp",
            """
            package com.example;

            import io.kestrel.aot.annotations.Bean;
            import io.kestrel.aot.annotations.Factory;
            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.messaging.MessagingConfig;

            @Kestrel
            @Factory
            public class KafkaApp {
              @Bean
              public MessagingConfig messagingConfig() {
                return MessagingConfig.builder("localhost:9092").build();
              }
            }
            """);

    Compilation kafkaComp =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(eventDto, listeners, kafkaApp);
    assertThat(kafkaComp).succeeded();
    String kafkaAppSrc =
        kafkaComp
            .generatedSourceFile("com.example.KafkaApp_AotApplication")
            .orElseThrow()
            .getCharContent(false)
            .toString();
    assertThat(kafkaAppSrc)
        .contains("JsonCodec.of(OrderCreated.class)")
        .contains("KafkaMessageConsumer.builder(")
        .contains(".subscribe(\"orders.json\", \"orders-grp\", 2,")
        .contains(".subscribe(\"orders.raw\",")
        .contains(".subscribe(\"orders.text\", msg ->")
        .contains(".subscribe(\"orders.bytes\", msg ->");

    JavaFileObject busApp =
        JavaFileObjects.forSourceString(
            "com.example.BusApp",
            """
            package com.example;

            import io.kestrel.aot.annotations.Bean;
            import io.kestrel.aot.annotations.Factory;
            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.messaging.InMemoryMessageBus;

            @Kestrel
            @Factory
            public class BusApp {
              @Bean
              public InMemoryMessageBus messageBus() {
                return InMemoryMessageBus.create();
              }
            }
            """);
    Compilation busComp =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(eventDto, listeners, busApp);
    assertThat(busComp).succeeded();
    String busAppSrc =
        busComp
            .generatedSourceFile("com.example.BusApp_AotApplication")
            .orElseThrow()
            .getCharContent(false)
            .toString();
    assertThat(busAppSrc)
        .doesNotContain("var kestrelMessageBus")
        .contains(".subscribe(\"orders.json\", \"orders-grp\", 2,");

    JavaFileObject defaultApp =
        JavaFileObjects.forSourceString(
            "com.example.DefaultApp",
            """
            package com.example;

            import io.kestrel.aot.annotations.Kestrel;

            @Kestrel
            public class DefaultApp {}
            """);
    Compilation defaultComp =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(eventDto, listeners, defaultApp);
    assertThat(defaultComp).succeeded();
    String defaultAppSrc =
        defaultComp
            .generatedSourceFile("com.example.DefaultApp_AotApplication")
            .orElseThrow()
            .getCharContent(false)
            .toString();
    assertThat(defaultAppSrc)
        .contains("var kestrelMessageBus = InMemoryMessageBus.create();")
        .contains("builder.addComponent(kestrelMessageBus);");

    Compilation directOnKestrel =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(
                JavaFileObjects.forSourceString(
                    "com.example.DirectApp",
                    """
                    package com.example;
                    import io.kestrel.aot.annotations.Kestrel;
                    import io.kestrel.aot.messaging.MessageListener;
                    @Kestrel
                    public class DirectApp {
                      @MessageListener(topic = "direct") public void onMsg(String s) {}
                    }
                    """));
    assertThat(directOnKestrel).succeeded();

    Compilation noApp =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(eventDto, listeners);
    assertThat(noApp).succeeded();
  }

  @Test
  void rejectsInvalidMessageListenerDeclarations() {
    assertFails(
        "com.example.PlainListener",
        """
        package com.example;
        import io.kestrel.aot.messaging.MessageListener;
        public class PlainListener {
          @MessageListener(topic = "t") public void onMsg(String s) {}
        }
        """,
        "@Singleton or @Kestrel");

    assertFails(
        "com.example.NestedOuter",
        """
        package com.example;
        import io.kestrel.aot.annotations.Singleton;
        import io.kestrel.aot.messaging.MessageListener;
        public class NestedOuter {
          @Singleton
          public class InnerListener {
            @MessageListener(topic = "t") public void onMsg(String s) {}
          }
        }
        """,
        "must be static");

    assertFails(
        "com.example.BadMethods",
        """
        package com.example;
        import io.kestrel.aot.annotations.Singleton;
        import io.kestrel.aot.messaging.MessageListener;
        @Singleton
        public class BadMethods {
          @MessageListener(topic = "t") private void priv(String s) {}
          @MessageListener(topic = "t") public static void stat(String s) {}
          @MessageListener(topic = "t") public int nonVoid(String s) { return 1; }
          @MessageListener(topic = " ", concurrency = 0) public void badAttr(String s) {}
          @MessageListener(topic = "t") public void noParams() {}
          @MessageListener(topic = "t") public void badParam(Integer i) {}
        }
        """,
        "must not be private or static");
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
