package io.kestrel.aot.features.security;

import static com.google.testing.compile.CompilationSubject.assertThat;

import javax.tools.JavaFileObject;

import io.kestrel.aot.core.KestrelAotProcessor;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.Compiler;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class SecurityAotExtensionTest {

  @Test
  void generatesSecurityFilterExceptionMapperGuardsAndPrincipalBindings() {
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.SecApp",
            """
            package com.example;

            import io.kestrel.aot.annotations.Bean;
            import io.kestrel.aot.annotations.Factory;
            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.security.Authenticator;
            import java.util.Optional;

            @Kestrel
            @Factory
            public class SecApp {
              @Bean
              public Authenticator authenticator() {
                return req -> Optional.empty();
              }
            }
            """);
    JavaFileObject policy =
        JavaFileObjects.forSourceString(
            "com.example.TenantPolicy",
            """
            package com.example;

            import io.kestrel.KestrelRequest;
            import io.kestrel.aot.annotations.Singleton;
            import io.kestrel.security.AuthorizationPolicy;
            import io.kestrel.security.Principal;

            @Singleton
            public class TenantPolicy implements AuthorizationPolicy {
              @Override
              public boolean isAllowed(Principal principal, KestrelRequest request) {
                return true;
              }
            }
            """);
    JavaFileObject controller =
        JavaFileObjects.forSourceString(
            "com.example.SecRoutes",
            """
            package com.example;

            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Text;
            import io.kestrel.aot.security.Authenticated;
            import io.kestrel.aot.security.Authorize;
            import io.kestrel.aot.security.Match;
            import io.kestrel.aot.security.RequiresPermission;
            import io.kestrel.aot.security.RolesAllowed;
            import io.kestrel.security.Principal;
            import java.util.Optional;

            @Path("/sec")
            @Authenticated
            public class SecRoutes {
              @Get("/me")
              @Text
              public String me(Principal principal) {
                return principal.subject();
              }

              @Get("/maybe")
              @Text
              public String maybe(Optional<Principal> principal) {
                return principal.map(Principal::subject).orElse("anon");
              }

              @Get("/admin")
              @Text
              @RolesAllowed(value = {"ADMIN", "OPS"}, match = Match.ALL)
              @RequiresPermission(value = {"orders:read", "orders:write"}, match = Match.ANY)
              @Authorize(TenantPolicy.class)
              public String admin() {
                return "ok";
              }
            }
            """);

    Compilation compilation =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(app, policy, controller);

    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("com.example.SecApp_AotApplication")
        .contentsAsUtf8String()
        .contains("Security.exceptionMapper()");
    assertThat(compilation)
        .generatedSourceFile("io.kestrel.generated.KestrelSecurityFilter")
        .contentsAsUtf8String()
        .contains("Security.filter(authenticator)");
    assertThat(compilation)
        .generatedSourceFile("com.example.SecRoutes_RouteProvider")
        .contentsAsUtf8String()
        .contains("Authorization.requireAllRoles(kestrelPrincipal, \"ADMIN\", \"OPS\")");
    assertThat(compilation)
        .generatedSourceFile("com.example.SecRoutes_RouteProvider")
        .contentsAsUtf8String()
        .contains(
            "Authorization.requireAnyPermission(kestrelPrincipal, \"orders:read\","
                + " \"orders:write\")");
    assertThat(compilation)
        .generatedSourceFile("com.example.SecRoutes_RouteProvider")
        .contentsAsUtf8String()
        .contains("guardBean0.isAllowed(kestrelPrincipal, req)");
    assertThat(compilation)
        .generatedSourceFile("com.example.SecRoutes_RouteProvider")
        .contentsAsUtf8String()
        .contains("var kestrelParam_principal = kestrelPrincipal");
    assertThat(compilation)
        .generatedSourceFile("com.example.SecRoutes_RouteProvider")
        .contentsAsUtf8String()
        .contains("var kestrelParam_principal = SecurityContext.current()");
  }

  @Test
  void rejectsInvalidRolesPermissionsAndAuthorizePolicies() {
    assertFails(
        """
        package com.example;
        import io.kestrel.aot.annotations.Get;
        import io.kestrel.aot.annotations.Text;
        import io.kestrel.aot.security.RolesAllowed;
        public class TestUnit {
          @Get("/a") @Text @RolesAllowed({}) public String a() { return "a"; }
          @Get("/b") @Text @RolesAllowed({" "}) public String b() { return "b"; }
        }
        """,
        "@RolesAllowed");

    assertFails(
        """
        package com.example;
        import io.kestrel.aot.annotations.Get;
        import io.kestrel.aot.annotations.Text;
        import io.kestrel.aot.security.RequiresPermission;
        public class TestUnit {
          @Get("/a") @Text @RequiresPermission({}) public String a() { return "a"; }
          @Get("/b") @Text @RequiresPermission({" "}) public String b() { return "b"; }
        }
        """,
        "@RequiresPermission");

    assertFails(
        """
        package com.example;
        import io.kestrel.aot.annotations.Get;
        import io.kestrel.aot.annotations.Text;
        import io.kestrel.aot.security.Authorize;
        public class TestUnit {
          public abstract static class AbstractPolicy {}
          @Get("/a") @Text @Authorize(AbstractPolicy.class) public String a() { return "a"; }
          @Get("/b") @Text @Authorize(String.class) public String b() { return "b"; }
          @Get("/c") @Text @Authorize(Runnable.class) public String c() { return "c"; }
        }
        """,
        "@Authorize policy");
  }

  @Test
  void skipsSecurityWiringForUnsecuredApps() {
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.OpenApp",
            """
            package com.example;
            import io.kestrel.aot.annotations.Kestrel;
            @Kestrel
            public class OpenApp {}
            """);
    JavaFileObject routes =
        JavaFileObjects.forSourceString(
            "com.example.OpenRoutes",
            """
            package com.example;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.QueryParam;
            import io.kestrel.aot.annotations.Text;
            @Path("/open")
            public class OpenRoutes {
              @Get @Text public String hello(@QueryParam("q") String q) { return q; }
            }
            """);
    Compilation compilation =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(app, routes);
    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("com.example.OpenApp_AotApplication")
        .contentsAsUtf8String()
        .doesNotContain("Security.exceptionMapper()");
    assertThat(compilation)
        .generatedSourceFile("com.example.OpenRoutes_RouteProvider")
        .contentsAsUtf8String()
        .doesNotContain("SecurityContext.require()");
  }

  @Test
  void handlesDefaultMatchModesAndMixedControllers() {
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.MixedApp",
            """
            package com.example;
            import io.kestrel.aot.annotations.Bean;
            import io.kestrel.aot.annotations.Factory;
            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.security.Authenticator;
            import java.util.Optional;
            @Kestrel @Factory
            public class MixedApp {
              @Bean public Authenticator authenticator() { return req -> Optional.empty(); }
            }
            """);
    JavaFileObject policy =
        JavaFileObjects.forSourceString(
            "com.example.MixedPolicy",
            """
            package com.example;
            import io.kestrel.KestrelRequest;
            import io.kestrel.aot.annotations.Singleton;
            import io.kestrel.security.AuthorizationPolicy;
            import io.kestrel.security.Principal;
            @Singleton
            public class MixedPolicy implements AuthorizationPolicy {
              @Override public boolean isAllowed(Principal p, KestrelRequest r) { return true; }
            }
            """);
    JavaFileObject routes =
        JavaFileObjects.forSourceString(
            "com.example.MixedRoutes",
            """
            package com.example;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Text;
            import io.kestrel.aot.security.Authorize;
            import io.kestrel.aot.security.RequiresPermission;
            import io.kestrel.aot.security.RolesAllowed;
            @Path("/mixed")
            public class MixedRoutes {
              @Get("/pub") @Text public String pub() { return "pub"; }
              @Get("/role") @Text @RolesAllowed("USER") public String role() { return "r"; }
              @Get("/perm") @Text @RequiresPermission({"a:read", "b:write"}) public String perm() { return "p"; }
              @Get("/pol") @Text @Authorize(MixedPolicy.class) public String pol() { return "pol"; }
            }
            """);
    Compilation compilation =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(app, policy, routes);
    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("com.example.MixedRoutes_RouteProvider")
        .contentsAsUtf8String()
        .contains("Authorization.requireAnyRole(kestrelPrincipal, \"USER\")");
    assertThat(compilation)
        .generatedSourceFile("com.example.MixedRoutes_RouteProvider")
        .contentsAsUtf8String()
        .contains("Authorization.requireAllPermissions(kestrelPrincipal, \"a:read\", \"b:write\")");
    assertThat(compilation)
        .generatedSourceFile("com.example.MixedRoutes_RouteProvider")
        .contentsAsUtf8String()
        .contains(".isAllowed(kestrelPrincipal, req)");
  }

  @Test
  void rejectsInvalidTargetsAndDuplicateSecurityValues() {
    assertFails(
        """
        package com.example;
        import io.kestrel.aot.annotations.Path;
        import io.kestrel.aot.security.Authenticated;

        @Path("/bad")
        public class TestUnit {
          @Authenticated
          public String helper() {
            return "x";
          }
        }
        """,
        "is only enforced on controller route handler methods");

    assertFails(
        """
        package com.example;
        import io.kestrel.aot.annotations.Get;
        import io.kestrel.aot.annotations.Path;
        import io.kestrel.aot.annotations.Text;
        import io.kestrel.aot.security.Authenticated;

        @Path("/bad")
        public class TestUnit {
          @Get("/secret")
          @Text
          @Authenticated
          static String secret() {
            return "x";
          }
        }
        """,
        "cannot be applied to private or static methods");

    assertFails(
        """
        package com.example;
        import io.kestrel.aot.annotations.Singleton;
        import io.kestrel.aot.security.Authenticated;

        @Singleton
        @Authenticated
        public class TestUnit {}
        """,
        "is only enforced on route controllers");

    assertFails(
        """
        package com.example;
        import io.kestrel.aot.annotations.Get;
        import io.kestrel.aot.annotations.Path;
        import io.kestrel.aot.annotations.Text;
        import io.kestrel.aot.security.RolesAllowed;

        @Path("/bad")
        public class TestUnit {
          @Get("/dup")
          @Text
          @RolesAllowed({"ADMIN", "ADMIN"})
          public String dup() {
            return "x";
          }
        }
        """,
        "contains duplicate value");

    assertFails(
        """
        package com.example;
        import io.kestrel.aot.annotations.Get;
        import io.kestrel.aot.annotations.Path;
        import io.kestrel.aot.annotations.Text;
        import io.kestrel.aot.security.RequiresPermission;

        @Path("/bad")
        public class TestUnit {
          @Get("/dup")
          @Text
          @RequiresPermission({"orders:read", " orders:read "})
          public String dup() {
            return "x";
          }
        }
        """,
        "contains duplicate value");

    Compilation validControllerWithoutPath =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(
                JavaFileObjects.forSourceString(
                    "com.example.RootSecuredController",
                    """
                    package com.example;
                    import io.kestrel.aot.annotations.Get;
                    import io.kestrel.aot.annotations.Text;
                    import io.kestrel.aot.security.Authenticated;

                    @Authenticated
                    public class RootSecuredController {
                      @Get("/ok")
                      @Text
                      public String ok() {
                        return "ok";
                      }
                    }
                    """));
    assertThat(validControllerWithoutPath).succeeded();

    assertFails(
        """
        package com.example;
        import io.kestrel.aot.annotations.Get;
        import io.kestrel.aot.annotations.Kestrel;
        import io.kestrel.aot.annotations.Path;
        import io.kestrel.aot.annotations.Text;
        import io.kestrel.aot.security.RolesAllowed;
        @Kestrel
        @Path("/dup")
        @RolesAllowed({" "})
        public class TestUnit {
          @Get("/a") @Text public String a() { return "a"; }
          @Get("/b") @Text public String b() { return "b"; }
          @Get("/c") @Text @RolesAllowed({"x", "x"}) public String c() { return "c"; }
        }
        """,
        "values must not be blank");
  }

  @Test
  void activatesSecurityFilterWhenPrincipalParameterUsedWithoutSecurityAnnotations() {
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.ParamSecApp",
            """
            package com.example;

            import io.kestrel.aot.annotations.Bean;
            import io.kestrel.aot.annotations.Factory;
            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.security.Authenticator;
            import java.util.Optional;

            @Kestrel
            @Factory
            public class ParamSecApp {
              @Bean
              public Authenticator authenticator() {
                return req -> Optional.empty();
              }
            }
            """);

    JavaFileObject controller =
        JavaFileObjects.forSourceString(
            "com.example.OpenRoutes",
            """
            package com.example;

            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Text;
            import io.kestrel.security.Principal;
            import java.util.Optional;

            @Path("/open")
            public class OpenRoutes {
              @Get("/whoami")
              @Text
              public String whoami(Optional<Principal> principal) {
                return principal.map(Principal::subject).orElse("anon");
              }

              @Get("/me-direct")
              @Text
              public String meDirect(Principal principal) {
                return principal.subject();
              }
            }
            """);

    Compilation compilation =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(app, controller);
    assertThat(compilation).succeeded();
    var filterSource =
        assertThat(compilation)
            .generatedSourceFile("io.kestrel.generated.KestrelSecurityFilter")
            .contentsAsUtf8String();
    filterSource.contains("@Singleton");
    filterSource.doesNotContain("@Filter");
    var appSource =
        assertThat(compilation)
            .generatedSourceFile("com.example.ParamSecApp_AotApplication")
            .contentsAsUtf8String();
    appSource.contains("builder.filter(");
    appSource.contains("Security.exceptionMapper()");
    org.assertj.core.api.Assertions.assertThat(new SecurityAotExtension().order()).isEqualTo(-1000);
    org.assertj.core.api.Assertions.assertThat(new SecurityRouteGuardGenerator().order())
        .isEqualTo(-1000);
  }

  private void assertFails(String source, String expectedError) {
    Compilation compilation =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(JavaFileObjects.forSourceString("com.example.TestUnit", source));
    assertThat(compilation).failed();
    assertThat(compilation).hadErrorContaining(expectedError);
  }
}
