/**
 * TypeScript shapes of the API, written by hand from the live OpenAPI document (GET /v3/api-docs, springdoc 3.2.0,
 * fetched 2026-11-17) and checked against real responses.
 *
 * Where the document is silent or imprecise, these types follow what the server actually does:
 *  - the document has no `required` lists for responses (they are Java records), so nullable and omitted fields are
 *    marked here from the server code: `parentId` is null for a top-level comment, `myVote` is omitted for anonymous
 *    callers, `description` may be null;
 *  - the document declares VoteRequest.value as a string enum ("-1" | "0" | "1"), but the server accepts ONLY a JSON
 *    integer and answers 400 to "1". The type below is the number the server really wants;
 *  - error bodies (RFC 9457 ProblemDetail) are not described in the document at all; see {@link ProblemDetail}.
 *
 * int64 ids are plain numbers (safe far beyond anything this app will see) and date-time values stay ISO-8601 UTC
 * strings, e.g. "2026-03-01T10:15:30.123Z".
 */

// ---- auth ---------------------------------------------------------------------------------------

export interface RegisterRequest {
  email: string;
  /** 8 to 72 UTF-8 bytes (the document only says minLength 8). */
  password: string;
}

export interface RegisterResponse {
  id: number;
  email: string;
  createdAt: string;
}

export interface LoginRequest {
  email: string;
  password: string;
}

export interface TokenResponse {
  accessToken: string;
  tokenType: string;
  /** Lifetime in seconds. */
  expiresIn: number;
}

export interface MeResponse {
  id: number;
  email: string;
  createdAt: string;
}

// ---- communities and feed -----------------------------------------------------------------------

export interface CommunityResponse {
  id: number;
  slug: string;
  name: string;
  description: string | null;
  createdAt: string;
}

export interface FeedItem {
  id: number;
  title: string;
  /** The first 200 characters of the body. */
  bodyPreview: string;
  score: number;
  authorId: number;
  communityId: number;
  createdAt: string;
  commentCount: number;
}

export interface FeedResponse {
  items: FeedItem[];
  page: number;
  size: number;
  hasNext: boolean;
}

// ---- posts, comments, thread --------------------------------------------------------------------

export interface CreatePostRequest {
  /** 1 to 300 characters, not blank. */
  title: string;
  /** 1 to 10,000 characters, not blank. */
  body: string;
}

export interface PostResponse {
  id: number;
  communityId: number;
  authorId: number;
  title: string;
  body: string;
  score: number;
  createdAt: string;
  /** 1, -1 or 0 for a caller with a valid token on the thread endpoint; omitted otherwise. */
  myVote?: number;
}

export interface CreateCommentRequest {
  /** 1 to 10,000 characters, not blank. Used for comments and replies alike. */
  body: string;
}

export interface CommentResponse {
  id: number;
  postId: number;
  /** null for a top-level comment, else the id of the comment this replies to. */
  parentId: number | null;
  authorId: number;
  body: string;
  score: number;
  createdAt: string;
  myVote?: number;
}

/** A top-level comment with its replies (two levels only). */
export interface ThreadComment {
  id: number;
  postId: number;
  authorId: number;
  body: string;
  score: number;
  createdAt: string;
  myVote?: number;
  replies: CommentResponse[];
}

export interface PostDetailResponse {
  post: PostResponse;
  /** At most 200 top-level comments, best first. */
  comments: ThreadComment[];
}

// ---- votes --------------------------------------------------------------------------------------

/** 1 up, -1 down, 0 remove my vote. Sent as a JSON number, never a string (see the note at the top). */
export type VoteValue = 1 | -1 | 0;

export interface VoteRequest {
  value: VoteValue;
}

export interface VoteResponse {
  score: number;
  /** The caller's vote after this request: 1, -1, or 0 for none. */
  myVote: number;
}

// ---- errors -------------------------------------------------------------------------------------

/** One rejected field of a 400 validation error. */
export interface FieldError {
  field: string;
  message: string;
}

/** Every error body is application/problem+json (RFC 9457). `errors` only appears on 400 validation failures. */
export interface ProblemDetail {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
  instance?: string;
  errors?: FieldError[];
}
