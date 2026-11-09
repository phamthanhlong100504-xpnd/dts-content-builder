package com.dts.content_builder.adminrevision;

import org.springframework.http.HttpStatus;

final class RevisionException extends RuntimeException {
    final HttpStatus status;
    final String code;
    RevisionException(HttpStatus status, String code, String message) {
        super(message); this.status = status; this.code = code;
    }
    static RevisionException invalid(String message) { return new RevisionException(HttpStatus.BAD_REQUEST, "ADM01-INVALID", message); }
    static RevisionException notFound() { return new RevisionException(HttpStatus.NOT_FOUND, "ADM01-NOT_FOUND", "Revision not found"); }
    static RevisionException conflict() { return new RevisionException(HttpStatus.CONFLICT, "ADM01-REVISION_CONFLICT", "Version state or expectedRevision is stale"); }
    static RevisionException forbidden() { return new RevisionException(HttpStatus.FORBIDDEN, "ADM01-FORBIDDEN", "Insufficient administrative permission"); }
}
