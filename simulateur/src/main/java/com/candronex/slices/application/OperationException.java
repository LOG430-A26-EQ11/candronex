package com.candronex.slices.application;

/**
 * Refus métier d'une opération. Le REST le traduit en code HTTP, le MCP en message d'erreur.
 * Une donnée invalide (IMSI mal formé, slice hors catalogue) reste une {@link IllegalArgumentException} : 400.
 */
public class OperationException extends RuntimeException {

    public enum Kind {
        /** 404 : la ressource nommée n'existe pas. */
        NOT_FOUND,
        /** 409 : l'opération est impossible dans l'état actuel. */
        CONFLICT,
        /** 503 : un service nécessaire (la sonde) ne répond pas. */
        UNAVAILABLE
    }

    private final Kind kind;

    public OperationException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }

    static OperationException notFound(String message) {
        return new OperationException(Kind.NOT_FOUND, message);
    }

    static OperationException conflict(String message) {
        return new OperationException(Kind.CONFLICT, message);
    }

    static OperationException unavailable(String message) {
        return new OperationException(Kind.UNAVAILABLE, message);
    }
}
