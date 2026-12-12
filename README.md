# otoscope

Code review for GitHub pull requests.

- [Design doc](https://docs.google.com/document/d/1dTGLxTWXxjNTBrZZbk7rEZZbq7TvEQoAN0OaS-kxZ9k/edit)
- [Milestones](https://docs.google.com/document/d/1PsVT34ExHGfBhKdVjzxcoqOBV0R9iJ2bAgA7oRtS7n0/edit)
- [Wireframes](https://claude.ai/artifact/XyLicVuupTqnMZmZnLtkAb)

## Layout

| Path | What |
| --- | --- |
| `api/` | The API between the web app and the backend: `otoscope.yaml` plus one file per call. Written first; code for both sides is generated from it on each build. |
| `backend/` | Kotlin + Ktor. GitHub GraphQL through Apollo, with operations in `src/main/graphql/otoscope/` and GitHub's schema downloaded at build time from the `@octokit/graphql-schema` npm package. |
| `web/` | React + Vite, TanStack Query, API client from openapi-typescript and openapi-fetch. |
| `Dockerfile`, `fly.toml` | One image: the backend also serves the web app's files. Deployed to Fly.io (Singapore) from `main`. |

## Running locally

```
./gradlew :backend:test          # backend tests
./gradlew :backend:run           # backend on :8080 (configuration is read from the environment; see Config.kt)
cd web && npm ci && npm run dev  # web app on :5173, forwarding /api and /auth to :8080
cd web && npm test               # web tests
```

GitHub's GraphQL API isn't reachable from Claude Code cloud sessions, so calls that use it only work locally or on Fly.
