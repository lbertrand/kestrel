package io.kestrel;

/**
 * A sealed marker interface for all possible route handlers. This ensures that only specific, known
 * handler types can be used in routing.
 */
public sealed interface RouteHandler
    permits RequestHandler, ConfigRequestHandler, ResponseHandler {}
