package io.kestrel.example.aot;

import java.util.Map;
import java.util.Set;

import io.kestrel.aot.annotations.Bean;
import io.kestrel.aot.annotations.Factory;
import io.kestrel.security.Authenticator;
import io.kestrel.security.JwtAuthenticator;
import io.kestrel.security.RolePermissionResolver;

/** Compile-time factory wiring a zero-reflection HS256 {@link JwtAuthenticator}. */
@Factory
public class SecurityFactory {

  /** Shared development HMAC secret for {@link ExampleAotApp} and {@link ExampleAotAppTest}. */
  public static final String DEV_JWT_SECRET = "kestrel-example-dev-secret-key-32b!";

  @Bean
  public Authenticator authenticator() {
    return JwtAuthenticator.builder()
        .hmacSecret(DEV_JWT_SECRET)
        .rolePermissionResolver(
            RolePermissionResolver.of(
                Map.of(
                    "ADMIN", Set.of("orders:*"),
                    "VIEWER", Set.of("orders:read"))))
        .build();
  }
}
