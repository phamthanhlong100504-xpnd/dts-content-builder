package com.dts.content_builder.admincontent;

import org.springframework.http.HttpStatus;

final class AdminContentException extends RuntimeException {
    final HttpStatus status;
    final String code;
    private AdminContentException(HttpStatus status,String code,String message){super(message);this.status=status;this.code=code;}
    static AdminContentException forbidden(){return new AdminContentException(HttpStatus.FORBIDDEN,"ADM03_FORBIDDEN","Admin grant required");}
    static AdminContentException invalid(String msg){return new AdminContentException(HttpStatus.BAD_REQUEST,"ADM03_INVALID",msg);}
    static AdminContentException conflict(String msg){return new AdminContentException(HttpStatus.CONFLICT,"ADM03_CONFLICT",msg);}
    static AdminContentException missing(){return new AdminContentException(HttpStatus.NOT_FOUND,"ADM03_NOT_FOUND","Admin content not found");}
}
