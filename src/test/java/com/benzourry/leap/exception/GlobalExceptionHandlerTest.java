package com.benzourry.leap.exception;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void mapsResourceNotFoundTo404InsteadOfTheGeneric500() {
        ResponseEntity<Map<String, Object>> response = handler.handleResourceNotFound(
                new ResourceNotFoundException("User", "id", 5L));

        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
        assertEquals("ResourceNotFoundException", response.getBody().get("error"));
    }

    @Test
    void mapsBadRequestTo400() {
        ResponseEntity<Map<String, Object>> response = handler.handleBadRequest(
                new BadRequestException("Email someone@example.com is not allowed for this application"));

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals("BadRequestException", response.getBody().get("error"));
        assertEquals("Email someone@example.com is not allowed for this application",
                response.getBody().get("message"));
    }

    @Test
    void keepsUnexpectedFailuresAs500() {
        ResponseEntity<Map<String, Object>> response = handler.handleAllOtherExceptions(
                new IllegalStateException("boom"));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
    }
}
