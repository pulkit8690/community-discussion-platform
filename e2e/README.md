# End-to-end flows

Real-browser checks (playwright-core driving the Chrome you already have; no browser download). They need the whole stack up and seeded:

```bash
export JWT_SECRET="$(head -c 48 /dev/urandom | base64 | tr -d '\n')" ADMIN_KEY=dev-admin-key
docker compose --profile full up --build -d --wait      # web on http://localhost:8081, API on :8080
scripts/seed.sh                                           # ~90 posts through the API
cd e2e && npm install
node run.mjs                                              # all flows, screenshots into docs/screenshots
FLOWS=search QDRANT_CONTAINER=community-discussion-qdrant-1 node run.mjs   # also stops Qdrant to show the keyword fallback
```

| Flow | What it proves |
|---|---|
| `deletes` | two users: usernames, create a community, post, comment, soft deletes (`[deleted]`), type-the-name community delete, not-found pages |
| `search` | header search box, a paraphrase finds a post without the words, the semantic / keyword-fallback indicator, Qdrant stopped then back |
| `answer` | the AI Summary card with a **stubbed** model reply (`page.route`; no key or network): skeleton, AI badge, clickable `[n]` markers, sources, the note, empty state, no card on failure / 429, requests on submit only, cancelled on navigation |

Environment: `BASE` (web, default `http://localhost:8081`; use `http://localhost:4200` for `ng serve`), `API`, `CHROME_PATH`, `SHOTS`, `FLOWS`, `QDRANT_CONTAINER`.
Each run registers fresh users and a fresh community, so it can be repeated; the community is deleted at the end of the `deletes` flow.
