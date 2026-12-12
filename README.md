# otoscope

Code review for GitHub pull requests. The design doc and milestone plan live outside the repo.

## Layout

| Path | What |
| --- | --- |
| `api/openapi.yaml` | The API between the web app and the backend. Written first; code for both sides is generated from it on each build. |
| `backend/` | Kotlin + Ktor. GitHub GraphQL through Apollo (operations in `src/main/graphql/otoscope/`, schema from `@octokit/graphql-schema`). |
| `web/` | React + Vite, TanStack Query and Router, API client from openapi-typescript and openapi-fetch. |
| `Dockerfile`, `fly.toml` | One image: the backend serves the API, sign-in, webhooks and the web app's files. Deployed to Fly.io (Sydney) from `main`. |

## Running locally

```
./gradlew :backend:test          # backend tests
./gradlew :backend:run           # backend on :8080 (configuration is read from the environment; see Config.kt)
cd web && npm ci && npm run dev  # web app on :5173, forwarding /api and /auth to :8080
cd web && npm test               # web tests
```

GitHub's GraphQL API isn't reachable from Claude Code cloud sessions, so calls that use it only work locally or on Fly.

To update the GitHub GraphQL schema: `npm pack @octokit/graphql-schema` and copy its `schema.graphql` to `backend/src/main/graphql/otoscope/schema.graphqls`.
