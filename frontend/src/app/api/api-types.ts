/**
 * TypeScript shapes of the API, written by hand from the live OpenAPI document (GET /v3/api-docs, springdoc 3.2.0,
 * re-fetched 2026-11-17 after soft deletes, usernames and community create/delete) and checked against real responses.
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
  /** 3 to 20 of letters, digits, underscore, hyphen; unique ignoring case. Shown as `u/username`. */
  username: string;
  /** 8 to 72 UTF-8 bytes (the document only says minLength 8). */
  password: string;
}

export interface RegisterResponse {
  id: number;
  email: string;
  username: string;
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
  username: string;
  createdAt: string;
}

// ---- communities and feed -----------------------------------------------------------------------

export type Visibility = 'PUBLIC' | 'PRIVATE';
export type MemberRole = 'OWNER' | 'ADMIN' | 'MEMBER';
export type MemberStatus = 'ACTIVE' | 'PENDING';

/** The caller's own row in a community. Absent (null) for an anonymous caller or a user with no row. */
export interface Membership {
  role: MemberRole;
  status: MemberStatus;
}

export interface CommunityResponse {
  id: number;
  slug: string;
  name: string;
  /** null in a LIST for a private community the caller is not an active member of (name only). */
  description: string | null;
  createdAt: string;
  /** null for the seeded communities, which nobody owns and nobody can delete (and for a private one in a list). */
  ownerId: number | null;
  ownerName: string | null;
  visibility: Visibility;
  /** ACTIVE members; null in a list for a private community the caller is not a member of. */
  memberCount: number | null;
  /** Usernames of the owner and the admins; empty when hidden. */
  admins: string[];
  myMembership: Membership | null;
}

export interface MemberView {
  username: string;
  role: MemberRole;
  since: string;
}

export interface JoinRequestView {
  username: string;
  requestedAt: string;
}

export type JoinDecision = 'APPROVE' | 'REJECT';

export type ReportReason = 'SPAM' | 'HARASSMENT' | 'OFF_TOPIC' | 'OTHER';
export type ReportStatus = 'OPEN' | 'DISMISSED' | 'ACTIONED';

export interface ReportView {
  id: number;
  targetType: 'POST' | 'COMMENT';
  targetId: number;
  /** The post the report is about (for a comment, its post); null once gone. */
  postId: number | null;
  reason: ReportReason;
  details: string | null;
  status: ReportStatus;
  /** A username, never an email. */
  reporter: string;
  createdAt: string;
  /** The post title or the start of the comment; null once the item is gone. */
  excerpt: string | null;
}

export interface ReportPage {
  items: ReportView[];
  page: number;
  size: number;
  hasNext: boolean;
}

export interface CreateCommunityRequest {
  /** `^[a-z0-9_]{3,21}$`, and not one of the reserved words (all, popular, home, new, create, submit, search, login, register). */
  slug: string;
  /** 1 to 50 characters, not blank. */
  name: string;
  /** Up to 500 characters; optional. */
  description?: string;
  /** Fixed for life. Omitted means PUBLIC. */
  visibility?: Visibility;
}

export interface FeedItem {
  id: number;
  title: string;
  /** The first 200 characters of the body. */
  bodyPreview: string;
  score: number;
  authorId: number;
  /** The author's username. A feed never lists deleted posts, so both are always present here. */
  authorName: string;
  communityId: number;
  createdAt: string;
  commentCount: number;
  /** The slug of the post's community (used by the cross-community feeds). */
  communitySlug: string;
}

export interface FeedResponse {
  items: FeedItem[];
  page: number;
  size: number;
  hasNext: boolean;
}

/** Home: the caller's joined communities, or the public feed (personalised=false) when they have joined none. */
export interface HomeFeedResponse extends FeedResponse {
  personalised: boolean;
}

// ---- saved, profiles ----------------------------------------------------------------------------

export interface SavedItem {
  type: 'POST' | 'COMMENT';
  savedAt: string;
  /** The id of the saved post or comment. */
  id: number;
  /** The post to open: for a comment, the post it is in. */
  postId: number;
  /** The post title (for a comment, the title of its post). */
  title: string;
  preview: string;
  score: number;
  communitySlug: string;
  authorName: string | null;
  createdAt: string;
  commentCount: number;
}

export interface SavedPage {
  items: SavedItem[];
  page: number;
  size: number;
  hasNext: boolean;
}

/** The caller's own state for one post (GET /api/me/post-states). Posts the caller cannot read are left out. */
export interface PostState {
  myVote: number;
  saved: boolean;
  hidden: boolean;
}

export interface Profile {
  username: string;
  createdAt: string;
  postKarma: number;
  commentKarma: number;
  totalKarma: number;
}

export interface UserPost {
  id: number;
  title: string;
  bodyPreview: string;
  score: number;
  communitySlug: string;
  createdAt: string;
  commentCount: number;
}

export interface UserComment {
  id: number;
  postId: number;
  postTitle: string;
  preview: string;
  score: number;
  communitySlug: string;
  createdAt: string;
}

export interface Paged<T> {
  items: T[];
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
  /** null when the post is deleted (explicit null, never absent). */
  authorId: number | null;
  /** The username; null when the post is deleted. */
  authorName: string | null;
  title: string;
  /** null when the post is deleted. */
  body: string | null;
  score: number;
  createdAt: string;
  /** True for a soft-deleted post: the title and score stay, the body and the author are gone. */
  deleted: boolean;
  /** 1, -1 or 0 for a caller with a valid token on the thread endpoint; omitted otherwise. */
  myVote?: number;
  /** True when a moderator removed the post: the title stays, the body and author are null, `deleted` stays false. */
  removed?: boolean;
  /** When the author last edited the body, or null/absent. */
  editedAt?: string | null;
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
  /** null when the comment is deleted. */
  authorId: number | null;
  authorName: string | null;
  body: string | null;
  score: number;
  createdAt: string;
  deleted: boolean;
  myVote?: number;
  removed?: boolean;
  editedAt?: string | null;
}

/** A top-level comment with its replies (two levels only). */
export interface ThreadComment {
  id: number;
  postId: number;
  authorId: number | null;
  authorName: string | null;
  body: string | null;
  score: number;
  createdAt: string;
  deleted: boolean;
  myVote?: number;
  removed?: boolean;
  editedAt?: string | null;
  replies: CommentResponse[];
}

export interface PostDetailResponse {
  post: PostResponse;
  /** At most 200 top-level comments, best first. */
  comments: ThreadComment[];
}

// ---- search -------------------------------------------------------------------------------------

export interface SearchResult {
  id: number;
  title: string;
  /** The first 200 characters of the body. */
  bodyPreview: string;
  /** The post's vote score (as in the feed), not the match score. */
  score: number;
  communitySlug: string;
  authorName: string;
  createdAt: string;
  commentCount: number;
  /** Cosine similarity on the vector path, MySQL relevance on the keyword fallback (not comparable). */
  similarity: number;
}

export interface SearchResponse {
  results: SearchResult[];
  /** 'vector' (semantic) or 'fulltext' (keyword fallback when the model, the breaker or Qdrant is unavailable). */
  servedBy: 'vector' | 'fulltext';
}

// ---- AI Answer -----------------------------------------------------------------------------------

/** ANSWERED has text and sources; NO_ANSWER is a friendly empty state; UNAVAILABLE and DISABLED show no card at all. */
export type AnswerStatus = 'ANSWERED' | 'NO_ANSWER' | 'UNAVAILABLE' | 'DISABLED';

/** One cited post. `n` is the number used by the [n] markers in the answer text. */
export interface AnswerSource {
  n: number;
  postId: number;
  title: string;
  communitySlug: string;
  authorName: string;
  createdAt: string;
}

/** GET /api/search/answer. `answer` is plain text (never HTML); `sources` holds only the cited posts, numbered 1..k. */
export interface AnswerResponse {
  status: AnswerStatus;
  answer: string | null;
  sources: AnswerSource[];
  cached: boolean;
  model: string | null;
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
