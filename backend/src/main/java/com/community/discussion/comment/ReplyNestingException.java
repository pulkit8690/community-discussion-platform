package com.community.discussion.comment;

/** Comments are two levels deep: a reply to a reply is rejected (400). */
public class ReplyNestingException extends RuntimeException {

    public ReplyNestingException() {
        super("Replies cannot be nested: reply to the top-level comment instead.");
    }
}
