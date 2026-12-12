# otoscope

Code review for GitHub pull requests.

- [Design doc](https://docs.google.com/document/d/1dTGLxTWXxjNTBrZZbk7rEZZbq7TvEQoAN0OaS-kxZ9k/edit)
- [Milestones](https://docs.google.com/document/d/1PsVT34ExHGfBhKdVjzxcoqOBV0R9iJ2bAgA7oRtS7n0/edit)
- [Wireframes](https://claude.ai/artifact/XyLicVuupTqnMZmZnLtkAb)

## Layout

| Path | What |
| --- | --- |
| `backend/` | Kotlin + Ktor. |
| `web/` | React + Vite. |
| `Dockerfile`, `fly.toml` | One image: the backend also serves the web app's files. Deployed to Fly.io (Singapore) from `main`. |

## Running locally

```
./gradlew :backend:test          # backend tests
./gradlew :backend:run           # backend on :8080
cd web && npm ci && npm run dev  # web app on :5173
```
