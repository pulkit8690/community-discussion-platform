package com.community.discussion.auth;

public class UsernameTakenException extends RuntimeException {

    public UsernameTakenException() {
        super("This username is already taken.");
    }
}
