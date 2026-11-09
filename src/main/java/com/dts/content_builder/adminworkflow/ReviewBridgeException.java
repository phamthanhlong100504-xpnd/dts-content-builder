package com.dts.content_builder.adminworkflow;

import org.springframework.http.HttpStatus;

final class ReviewBridgeException extends RuntimeException {
    final HttpStatus status;
    final String code;
    private ReviewBridgeException(HttpStatus status,String code,String message) {super(message);this.status=status;this.code=code;}
    static ReviewBridgeException forbidden(){return new ReviewBridgeException(HttpStatus.FORBIDDEN,"ADM03_REVIEW_FORBIDDEN","Admin permissions required");}
    static ReviewBridgeException invalid(String message){return new ReviewBridgeException(HttpStatus.BAD_REQUEST,"ADM03_REVIEW_INVALID",message);}
    static ReviewBridgeException conflict(String message){return new ReviewBridgeException(HttpStatus.CONFLICT,"ADM03_REVIEW_BLOCKED",message);}
    static ReviewBridgeException missing(){return new ReviewBridgeException(HttpStatus.NOT_FOUND,"ADM03_REVIEW_NOT_FOUND","Review draft not found");}
}
