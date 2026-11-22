package io.kestrel.example.aot;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import io.kestrel.aot.annotations.ConfigPrefix;
import io.kestrel.aot.annotations.DefaultValue;

/** Typesafe AOT configuration record bound once at startup from {@code app.info.*}. */
@ConfigPrefix("app.info")
public record AppInfoConfig(
    String name,
    int maxConnections,
    @DefaultValue("false") boolean debug,
    @DefaultValue("5s") Duration timeout,
    List<String> tags,
    Optional<String> region) {}
