package com.dts.content_builder.adminrelease;

import org.springframework.http.HttpStatus;

final class ReleaseException extends RuntimeException {
    final HttpStatus status;
    final String code;
    private ReleaseException(HttpStatus status, String code, String message) {
        super(message); this.status=status; this.code=code;
    }
    static ReleaseException denied() {return new ReleaseException(HttpStatus.FORBIDDEN,"ADM02-FORBIDDEN","Administrative release capability required");}
    static ReleaseException invalid(String message) {return new ReleaseException(HttpStatus.BAD_REQUEST,"ADM02-INVALID",message);}
    static ReleaseException notFound() {return new ReleaseException(HttpStatus.NOT_FOUND,"ADM02-NOT_FOUND","Release or approved source not found");}
    static ReleaseException notApproved() {return new ReleaseException(HttpStatus.CONFLICT,"RELEASE_NOT_APPROVED","Source revision must be approved and unchanged");}
    static ReleaseException versionConflict() {return new ReleaseException(HttpStatus.CONFLICT,"VERSION_CONFLICT","Candidate evidence does not match expected source revision or digest");}
    static ReleaseException unavailable() {return new ReleaseException(HttpStatus.SERVICE_UNAVAILABLE,"MEDIA_PROOF_UNAVAILABLE","Media proof service is not available");}
    static ReleaseException incomplete() {return new ReleaseException(HttpStatus.CONFLICT,"RELEASE_NOT_READY","Validated manifest and consumer preparation are not implemented in this stage");}
}
