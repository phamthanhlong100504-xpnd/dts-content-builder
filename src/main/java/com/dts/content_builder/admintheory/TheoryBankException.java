package com.dts.content_builder.admintheory;

import org.springframework.http.HttpStatus;

final class TheoryBankException extends RuntimeException {
    final HttpStatus status;
    final String code;
    private TheoryBankException(HttpStatus status,String code,String message) {
        super(message);this.status=status;this.code=code;
    }
    static TheoryBankException forbidden(){return new TheoryBankException(HttpStatus.FORBIDDEN,"ADM03_FORBIDDEN","Admin capability required");}
    static TheoryBankException invalid(String message){return new TheoryBankException(HttpStatus.BAD_REQUEST,"ADM03_INVALID",message);}
    static TheoryBankException conflict(String message){return new TheoryBankException(HttpStatus.CONFLICT,"ADM03_CONFLICT",message);}
    static TheoryBankException missing(){return new TheoryBankException(HttpStatus.NOT_FOUND,"ADM03_NOT_FOUND","Official theory bank or draft was not found");}
}
