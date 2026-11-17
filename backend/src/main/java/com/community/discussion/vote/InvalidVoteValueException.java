package com.community.discussion.vote;

public class InvalidVoteValueException extends RuntimeException {

    public InvalidVoteValueException() {
        super("value must be the integer 1, -1 or 0.");
    }
}
