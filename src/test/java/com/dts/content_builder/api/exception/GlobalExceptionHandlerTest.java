package com.dts.content_builder.api.exception;

import com.dts.content_builder.api.response.ErrorResponse;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class GlobalExceptionHandlerTest {

    @Test
    void unexpectedExceptionHidesInternalClassNameAndMessage() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        RuntimeException failure = new IllegalStateException("jdbc:postgresql://internal-host:5434/content-builder secret");

        ErrorResponse response = handler.handleGenericException(failure);

        assertEquals(500, response.getStatus());
        assertEquals("Internal Server Error", response.getError());
        assertEquals("An unexpected error occurred", response.getMessage());
        assertNotNull(response.getMessage());
        assertFalse(response.getMessage().contains("IllegalStateException"));
        assertFalse(response.getMessage().contains("internal-host"));
    }
}
