# otoscope

Code review for GitHub pull requests. The design doc and milestone plan live outside the repo.

## Layout

| Path | What |
| --- | --- |
| `backend/` | Kotlin + Ktor. |
| `web/` | React + Vite. |
| `Dockerfile`, `fly.toml` | One image: the backend also serves the web app's files. Deployed to Fly.io (Sydney) from `main`. |

## Running locally

```
./gradlew :backend:test          # backend tests
./gradlew :backend:run           # backend on :8080
cd web && npm ci && npm run dev  # web app on :5173
```
