# Notes for coding agents

Conventions specific to otoscope. For general code, test and review practice, follow Katie's
code-and-review-guidelines skill; this file only adds what's particular to this repo.

## Checks

Run these before every commit, and push only if they pass. CI runs the same ones.

```
./gradlew :backend:check   # ktfmt, detekt (main and test, with type resolution), tests
./gradlew :backend:ktfmtFormat
cd web && npm test && npm run build && npm run check   # prettier + eslint, no warnings allowed
cd web && npm run format
```

- ktfmt (kotlinlang style) joins consecutive KDoc lines into one paragraph. Separate paragraphs
  with a blank line.
- detekt has no baseline. `config/detekt/detekt.yml` already exempts tests from
  `LongParameterList` and `LongMethod`, and `ReturnCount` allows guard clauses, so early exits are
  fine. Don't restructure code just to silence detekt: fix the real problem, or use a data class
  where the class really is one (detekt skips those for `LongParameterList`).
- Web eslint uses typescript-eslint `strictTypeChecked`, so a void call in a JSX handler needs
  braces: `onClick={() => { mutation.mutate() }}`. The TanStack Query rules forbid spreading or
  rest-destructuring a query result.

## Backend

- `GitHubApi` returns otoscope's own models from `otoscope.types` (`ChangeListFacts`,
  `ChangeListPage`, ...), never the generated API types in `otoscope.api.model`. `OtoscopeApi`
  translates them into API responses.
- All routing stays together in `otoscope()` in `Main.kt`, with each handler as its own function:
  API calls in `OtoscopeApi`, sign-in handlers in `Main.kt`.
- `GitHubApi` returns null for not-found; handlers throw Ktor's `NotFoundException` and
  `BadRequestException` rather than our own.
- Functions that call GitHub start with `fetch`, and those calls go on their own line.
- One class per file, grouped into feature packages such as `otoscope.webhooks`.
- Say "user", not "me" or "my", in code (`userReviews`, not `myReviews`).

## GitHub GraphQL

All GitHub data comes through Apollo, from the `.graphql` files in `backend/src/main/graphql/`.

- These files describe GitHub, so use GitHub's terms and prefix names with `GitHub`.
- Operations start with a verb (`SearchGitHubPullRequests`, `GetGitHubViewer`); fragments are nouns
  with no `Fields` suffix (`GitHubPullRequest`).
- Keep GitHub's own field names (`pageInfo`, `nodes`). Cursor variables are `$cursor`.
- Every connection needs a limit, and a call may touch at most 500,000 nodes. Never drop items past
  a page silently: page on with a follow-up query.

## API spec

- `api/otoscope.yaml` lists the calls; each call has its own `api/<Call>.yaml`, and the CL types
  live in `api/ChangeList.yaml`.
- The paging token is `resumeToken`, as both the request parameter and the response field.

## Tests

- Fake GitHub with `FakeGitHub` (a mock HTTP engine that the test configures) and build its
  GraphQL answers with the `GitHubJson` builders, setting in the test every value a check uses.
- Write coroutine test bodies as `runBlocking<Unit> { ... }`. JUnit doesn't find a test function
  that returns a value, so a body ending in an expression is skipped without a warning.
- Use made-up people and repos, such as `sam-author`, `rin-reviewer` and `acme/widgets`.

## Pull requests

- Every change goes through a PR against `main`. Keep PRs small: split by feature, and within a
  feature put the backend and API before the web app that uses it.
- Tooling and CI fixes go in their own PR on `main`, never stacked on a feature PR.
- For a stack, propagate changes by merging each branch into the next. Don't rebase.
- On every PR: request Katie's review (again after each round of changes), and enable squash
  auto-merge. Her approval means it may merge; the repo also needs every review conversation
  resolved.
- Reply in place on each review thread with what changed, then resolve it.
- No secrets or secret setup steps in PRs.
