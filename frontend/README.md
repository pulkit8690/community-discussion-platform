# Frontend

Angular 22 app (standalone components, signals, plain CSS). See the repository README for how to run it together
with the API: from this folder, `npm ci` then `npm start` serves http://localhost:4200 and proxies `/api` to
http://localhost:8080 (see `proxy.conf.json`).

- `npm test` runs the unit tests (Vitest, the Angular CLI default)
- `npm run build` produces `dist/frontend`
