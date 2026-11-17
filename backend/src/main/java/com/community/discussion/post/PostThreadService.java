package com.community.discussion.post;

import com.community.discussion.comment.CommentResponse;
import com.community.discussion.comment.ThreadComment;
import com.community.discussion.comment.ThreadQuery;
import com.community.discussion.vote.MyVotes;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * Builds a post page: the post, then all comments and replies. Anonymous callers: 2 queries. With a valid token
 * (userId != null) there is exactly one more, over the votes table, and every post, comment and reply gets
 * {@code myVote} (1, -1, or 0 for no vote).
 */
@Service
public class PostThreadService {

    private final PostService posts;
    private final ThreadQuery thread;
    private final MyVotes myVotes;

    public PostThreadService(PostService posts, ThreadQuery thread, MyVotes myVotes) {
        this.posts = posts;
        this.thread = thread;
        this.myVotes = myVotes;
    }

    public PostDetailResponse get(long postId, Long userId) {
        PostResponse post = PostResponse.from(posts.get(postId));
        List<ThreadComment> comments = thread.load(postId);
        if (userId == null) {
            return new PostDetailResponse(post, comments);
        }

        List<Long> commentIds = new ArrayList<>();
        for (ThreadComment c : comments) {
            commentIds.add(c.id());
            c.replies().forEach(r -> commentIds.add(r.id()));
        }
        MyVotes.ForThread votes = myVotes.load(userId, postId, commentIds);

        List<ThreadComment> withVotes = comments.stream()
                .map(c -> new ThreadComment(c.id(), c.postId(), c.authorId(), c.body(), c.score(), c.createdAt(),
                        votes.onComment(c.id()),
                        c.replies().stream().map((CommentResponse r) -> r.withMyVote(votes.onComment(r.id()))).toList()))
                .toList();
        return new PostDetailResponse(post.withMyVote(votes.post()), withVotes);
    }
}
