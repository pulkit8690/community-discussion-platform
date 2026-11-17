package com.community.discussion.common;

/** A request that is well-formed JSON but breaks a rule the annotations cannot express (a reserved slug); a 400 naming the field. */
public class BadInputException extends RuntimeException {

    private final String field;

    public BadInputException(String field, String message) {
        super(message);
        this.field = field;
    }

    public String field() {
        return field;
    }
}
