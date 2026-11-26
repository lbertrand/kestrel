package io.kestrel.example.aot;

import java.util.Set;

import io.kestrel.json.Json;

/** JSON response DTO representing the authenticated caller's profile. */
@Json
public record SecureProfile(String subject, Set<String> roles, Set<String> permissions) {}
