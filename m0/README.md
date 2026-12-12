# M0 API checks

Throwaway scripts for milestone M0. Not app code.

| Script | Checks | Runs where |
| --- | --- | --- |
| `diff_check.py` | Bare blobless clone, `refs/pull/N/head`, Whole PR diff and commit-to-commit diff, compared with GitHub | Anywhere with git and `gh` |
| `app_checks.py login` | GitHub App user token by device flow | Reviewer's computer |
| `app_checks.py review` | Pending review, draft thread, draft reply, submit | Reviewer's computer (GraphQL) |
| `app_checks.py search` | ListChangeLists search and per-CL fields in one query | Reviewer's computer (GraphQL) |
| `make_test_cl.sh` | Builds the test CL history (base branch, CL branch, merge of base, later base commit) | Run inside a clone |
| `local_test_repo.sh` | Same idea as a local-only repo, for running `diff_check.py` offline | Anywhere |

## Diff check

Test CL #1: `test/m0-cl1` into `test/m0-base` (stands in for main). The history includes a merge of the base, then a later base commit that isn't merged.

```
python3 m0/diff_check.py --repo-url https://github.com/katiewalker/otoscope.git \
  --work /tmp/m0 --pr 1 --base-branch test/m0-base --gh katiewalker/otoscope \
  --from 81b6e12 --to c3b317b
```

Results (2026-12-02):

- The blobless clone downloaded no blobs. The Whole PR diff then fetched 8 lazily.
- Whole PR (`merge-base(base, head)..head`) matches GitHub's Files changed patch for patch on all 5 files: an edit, an add, a rename with an edit, a delete, and an edit to a file that came in through the merge. The base's own changes (`docs/notes.md`, A.kt line 30) are left out.
- Commit-to-commit diffs across the merge (`81b6e12..c3b317b`, `e3ea655..a2ca474`) include what the merge brought in, and match both `git diff` and GitHub's compare API patch for patch.
- Two commits on the branch are always ancestor and descendant. So GitHub's compare (`A...B`, from the merge base) gives the same diff as an exact `A..B`. The design doc's GetDiff reason ("compare diffs from where histories last met") doesn't arise for ranges on the branch. The other reasons for a local copy still hold: the 300-file cap, patches left out for large files, and reading file contents for context.

## App checks (2026-12-12)

Run on the reviewer's computer, as katiewalker, through the otoscope GitHub App (device flow; cloud sessions get 403 from GraphQL).

- **Sign-in:** device flow works. Access token 28800 s (8 h), refresh token 15724800 s (6 months), as the design doc says.
- **ListChangeLists search:** one GraphQL request returns, per CL, the user's latest submitted review (with its commit), the latest commit, the author's latest replies on the user's threads, and whether the user's review is requested. Cost: 52 rate-limit points.
  - **Contradicts the design doc:** with search type `ISSUE`, `is:open is:pr (review-requested:@me OR reviewed-by:@me)` returns 0 results. With `ISSUE_ADVANCED` it returns the CL. The backend must use `ISSUE_ADVANCED`.
- **Pending review:** `addPullRequestReview`, `addPullRequestReviewThread` (new thread on src/A.kt line 7) and `addPullRequestReviewThreadReply` (reply on an existing thread) all succeed, with state PENDING. The PR author (katiewalker-agent) sees none of it through REST until it's submitted. `submitPullRequestReview` then publishes the review, thread and reply under katiewalker. GitHub allows one pending review per user per PR, so `app_checks.py submit` finishes an existing one.
- **Hidden marker:** hidden in github.com's rendered HTML, both on a comment posted with REST and on draft comments once submitted. Not shown in the notification email. Editing the comment on github.com keeps the marker byte for byte (the edit box shows it), and it stays hidden.
