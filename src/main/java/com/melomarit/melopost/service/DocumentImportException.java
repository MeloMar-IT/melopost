package com.melomarit.melopost.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Thrown when a document cannot be imported; carries a message that is safe to show to the user. */
public class DocumentImportException extends ResponseStatusException {
    public static final String PARSER_UNAVAILABLE_MESSAGE =
            "Document import is not available: the document parser is not installed or cannot be started. Ask an administrator.";

    public DocumentImportException(HttpStatus status, String reason) {
        super(status, reason);
    }

    public static DocumentImportException badFile(String reason) {
        return new DocumentImportException(HttpStatus.BAD_REQUEST, reason);
    }

    public static DocumentImportException unparseable(String reason) {
        return new DocumentImportException(HttpStatus.UNPROCESSABLE_ENTITY, reason);
    }

    public static DocumentImportException parserUnavailable() {
        return new DocumentImportException(HttpStatus.SERVICE_UNAVAILABLE, PARSER_UNAVAILABLE_MESSAGE);
    }
}
