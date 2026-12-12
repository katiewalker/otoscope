# otoscope

Code review for GitHub pull requests. The design doc and milestone plan live outside the repo.

## Layout

| Path | What |
| --- | --- |
| `api/openapi.yaml` | The API between the web app and the backend. Written first; code for both sides is generated from it on each build. |
| `backend/` | Kotlin + Ktor. |
| `web/` | React + Vite, TanStack Query, API client from openapi-typescript and openapi-fetch. |
| `Dockerfile`, `fly.toml` | One image: the backend also serves the web app's files. Deployed to Fly.io (Sydney) from `main`. |

## Running locally

```
./gradlew :backend:test          # backend tests
./gradlew :backend:run           # backend on :8080 (configuration is read from the environment; see Config.kt)
cd web && npm ci && npm run dev  # web app on :5173, forwarding /api and /auth to :8080
```
