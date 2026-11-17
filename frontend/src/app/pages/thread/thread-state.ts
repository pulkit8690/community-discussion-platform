import { PostDetailResponse } from '../../api/api-types';

/** A thing you can vote on: the post, or a comment or reply (replies are comments with a parent). */
export interface VoteTarget {
  kind: 'post' | 'comment';
  id: number;
}

export interface VoteState {
  score: number;
  myVote: number;
}

export function voteKey(target: VoteTarget): string {
  return `${target.kind}:${target.id}`;
}

/** The current score and own vote of a target in the loaded thread, or null if it is not in there. */
export function findVote(thread: PostDetailResponse, target: VoteTarget): VoteState | null {
  if (target.kind === 'post') {
    return thread.post.id === target.id ? { score: thread.post.score, myVote: thread.post.myVote ?? 0 } : null;
  }
  for (const comment of thread.comments) {
    if (comment.id === target.id) {
      return { score: comment.score, myVote: comment.myVote ?? 0 };
    }
    const reply = comment.replies.find((r) => r.id === target.id);
    if (reply) {
      return { score: reply.score, myVote: reply.myVote ?? 0 };
    }
  }
  return null;
}

/** A copy of the thread with the score and own vote of one target replaced (the thread is never mutated). */
export function setVote(thread: PostDetailResponse, target: VoteTarget, score: number, myVote: number): PostDetailResponse {
  if (target.kind === 'post') {
    return thread.post.id === target.id ? { ...thread, post: { ...thread.post, score, myVote } } : thread;
  }
  return {
    ...thread,
    comments: thread.comments.map((comment) =>
      comment.id === target.id
        ? { ...comment, score, myVote }
        : {
            ...comment,
            replies: comment.replies.map((reply) => (reply.id === target.id ? { ...reply, score, myVote } : reply)),
          },
    ),
  };
}
