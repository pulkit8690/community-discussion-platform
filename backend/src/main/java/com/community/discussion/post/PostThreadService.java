package com.community.discussion.post;

import com.community.discussion.comment.CommentResponse;
import com.community.discussion.comment.CommentSort;
import com.community.discussion.comment.ThreadComment;
import com.community.discussion.comment.ThreadQuery;
import com.community.discussion.common.ResourceNotFoundException;
import com.community.discussion.vote.MyVotes;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/**
 * Builds a post page: the post, then all comments and replies. Anonymous callers: 2 queries. With a valid token
 * (userId != null) there is exactly one more, over the votes table, and every post, comment and reply gets
 * {@code myVote} (1, -1, or 0 for no vote).
 *
 * <p>The post query also joins the community and the author, so the 404 for "no such post, or its community was
 * deleted" and the author's username cost no extra query. A deleted post is still returned (title kept, body and
 * author hidden) so its comments stay readable.
 */
@Service
public class PostThreadService {

    private static final String POST_SQL = """
            SELECT p.id, p.community_id, p.author_id, u.username AS author_name, p.title, p.body, p.score, p.created_at,
                   p.deleted_at, p.removed_at, p.edited_at
            FROM posts p
            JOIN communities c ON c.id = p.community_id
            LEFT JOIN users u ON u.id = p.author_id
            WHERE p.id = :id""" + " AND " + PostVisibility.READABLE_COMMUNITY;

    private final JdbcClient jdbc;
    private final ThreadQuery thread;
    private final MyVotes myVotes;

    public PostThreadService(JdbcClient jdbc, ThreadQuery thread, MyVotes myVotes) {
        this.jdbc = jdbc;
        this.thread = thread;
        this.myVotes = myVotes;
    }

    public PostDetailResponse get(long postId, Long userId, CommentSort sort) {
        PostResponse post = jdbc.sql(POST_SQL).param("id", postId).param("viewer", PostVisibility.viewerParam(userId))
                .query((rs, n) -> PostResponse.of(rs.getLong("id"), rs.getLong("community_id"), rs.getLong("author_id"),
                        rs.getString("author_name"), rs.getString("title"), rs.getString("body"), rs.getInt("score"),
                        rs.getObject("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                        rs.getObject("deleted_at") != null, rs.getObject("removed_at") != null,
                        rs.getObject("edited_at", LocalDateTime.class) == null ? null
                                : rs.getObject("edited_at", LocalDateTime.class).toInstant(ZoneOffset.UTC)))
                .optional()
                .orElseThrow(() -> new ResourceNotFoundException("Post not found."));
        List<ThreadComment> comments = thread.load(postId, sort);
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
                .map(c -> new ThreadComment(c.id(), c.postId(), c.authorId(), c.authorName(), c.body(), c.score(),
                        c.createdAt(), c.deleted(), c.removed(), c.editedAt(), votes.onComment(c.id()),
                        c.replies().stream().map((CommentResponse r) -> r.withMyVote(votes.onComment(r.id()))).toList()))
                .toList();
        return new PostDetailResponse(post.withMyVote(votes.post()), withVotes);
    }
}
