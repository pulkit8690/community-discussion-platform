# syntax=docker/dockerfile:1
#
# The web image: build the Angular app, then serve it with nginx. /api is proxied to the `api` service, so the browser
# only ever talks to one origin (no CORS involved) and unknown paths fall back to index.html (client-side routes).
# Build context is the repository root:   docker build -f frontend/Dockerfile -t community-discussion/web:local .

FROM node:24-alpine AS build
WORKDIR /web
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/ ./
RUN npx ng build --configuration production

FROM nginx:1.29-alpine AS run
COPY frontend/nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /web/dist/frontend/browser /usr/share/nginx/html
EXPOSE 80
