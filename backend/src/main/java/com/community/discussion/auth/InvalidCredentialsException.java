package com.community.discussion.auth;

/** Thrown for BOTH an unknown email and a wrong password, so the two cases cannot be told apart. */
public class InvalidCredentialsException extends RuntimeException {

    public InvalidCredentialsException() {
        super("Invalid email or password.");
    }
}
