#!/usr/bin/env python3
"""M0 check: bare blobless clone, Whole PR diff and commit-to-commit diff.

Usage:
  diff_check.py --repo-url URL --work DIR --pr N [--base-branch main]
                [--from SHA --to SHA] [--gh owner/repo]

Whole PR    = git diff $(merge-base origin/<base> PR-head) PR-head
              (base = where the branch last joined master; moves forward on
               each merge of master, so master's own changes stay out)
Commit pair = git diff FROM TO  (exact, includes anything a merge brought in)

With --gh, compares Whole PR per file against GitHub's Files changed
(GET pulls/N/files) and shows how GitHub's compare API (FROM...TO) differs
from the exact commit-to-commit diff.
"""
import argparse, json, os, subprocess, sys

def git(gitdir, *args, check=True):
    r = subprocess.run(["git", f"--git-dir={gitdir}", *args],
                       capture_output=True, text=True)
    if check and r.returncode:
        sys.exit(f"git {' '.join(args)} failed:\n{r.stderr}")
    return r.stdout

def gh(path):
    out, page = [], 1
    while True:
        sep = "&" if "?" in path else "?"
        r = subprocess.run(["gh", "api", f"{path}{sep}per_page=100&page={page}"],
                           capture_output=True, text=True, check=True)
        data = json.loads(r.stdout)
        if isinstance(data, dict):
            return data
        out += data
        if len(data) < 100:
            return out
        page += 1

def count_blobs(gitdir):
    # objects present locally (promisor-missing objects are not counted)
    out = git(gitdir, "cat-file", "--batch-all-objects", "--batch-check=%(objecttype)")
    return out.split().count("blob")

def split_patch(diff):
    """git diff text -> {path: hunks-only text} (same shape as GitHub's 'patch')."""
    files, path, body = {}, None, []
    for line in diff.splitlines():
        if line.startswith("diff --git "):
            if path is not None:
                files[path] = "\n".join(body)
            path, body, in_hunks = None, [], False
            continue
        if path is None or not body:
            if line.startswith("+++ "):
                p = line[4:]
                if p != "/dev/null":
                    path = p[2:]
                continue
            if line.startswith("--- "):
                p = line[4:]
                if p != "/dev/null":
                    path = p[2:]
                continue
            if line.startswith("rename to "):
                path = line[len("rename to "):]
                continue
        if line.startswith("@@") or body:
            body.append(line)
    if path is not None:
        files[path] = "\n".join(body)
    return files

def numstat(gitdir, a, b):
    rows = []
    for l in git(gitdir, "diff", "--numstat", "-M", a, b).splitlines():
        add, dele, p = l.split("\t", 2)
        rows.append((p, add, dele))
    return rows

def compare_files(mine, ghfiles, label):
    import difflib
    theirs = {f["filename"]: f.get("patch", "") for f in ghfiles}
    ok = set(mine) == set(theirs)
    if not ok:
        print(f"  FILE SET DIFFERS: only git {set(mine)-set(theirs)}, "
              f"only GitHub {set(theirs)-set(mine)}")
    for p in sorted(set(mine) & set(theirs)):
        same = mine[p].rstrip("\n") == theirs[p].rstrip("\n")
        ok &= same
        print(f"  {'MATCH' if same else 'DIFFERS'} vs {label}: {p}")
        if not same:
            for l in difflib.unified_diff(theirs[p].splitlines(), mine[p].splitlines(),
                                          "github", "git", lineterm=""):
                print("    " + l)
    return ok


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--repo-url", required=True)
    ap.add_argument("--work", required=True)
    ap.add_argument("--pr", type=int, required=True)
    ap.add_argument("--base-branch", default="main")
    ap.add_argument("--from", dest="frm")
    ap.add_argument("--to")
    ap.add_argument("--gh", help="owner/repo, to compare against GitHub")
    a = ap.parse_args()

    gitdir = os.path.join(a.work, "repo.git")
    if not os.path.exists(gitdir):
        subprocess.run(["git", "clone", "--bare", "--filter=blob:none", "--quiet",
                        a.repo_url, gitdir], check=True)
    print(f"blobs after blobless clone: {count_blobs(gitdir)}")
    # refs/pull/N/head is not part of the default refspec; fetch it explicitly.
    pr_ref = f"refs/pull/{a.pr}/head"
    git(gitdir, "fetch", "--quiet", "--filter=blob:none", "origin",
        f"+{pr_ref}:{pr_ref}",
        f"+refs/heads/{a.base_branch}:refs/heads/{a.base_branch}")
    head = git(gitdir, "rev-parse", pr_ref).strip()
    base = git(gitdir, "merge-base", f"refs/heads/{a.base_branch}", head).strip()
    print(f"PR head {head[:10]}  base (last join with {a.base_branch}) {base[:10]}")
    print("commits (oldest first, * = merge):")
    for l in git(gitdir, "log", "--reverse", "--format=%H %P|%s",
                 "--first-parent", f"{base}..{head}").splitlines():
        shas, subj = l.split("|", 1)
        parts = shas.split()
        print(f"  {'*' if len(parts) > 2 else ' '} {parts[0][:10]} {subj}")

    before = count_blobs(gitdir)
    whole = git(gitdir, "diff", "-M", base, head)
    print(f"blobs fetched lazily for Whole PR diff: {count_blobs(gitdir) - before}")
    print("\n== Whole PR files ==")
    for p, ad, de in numstat(gitdir, base, head):
        print(f"  {p}  +{ad} -{de}")

    ok = True
    if a.gh:
        ok &= compare_files(split_patch(whole), gh(f"repos/{a.gh}/pulls/{a.pr}/files"),
                            "GitHub Files changed")

    if a.frm and a.to:
        print(f"\n== Commit-to-commit {a.frm[:10]}..{a.to[:10]} (exact) ==")
        for p, ad, de in numstat(gitdir, a.frm, a.to):
            print(f"  {p}  +{ad} -{de}")
        if a.gh:
            cmp = gh(f"repos/{a.gh}/compare/{a.frm}...{a.to}")
            print(f"GitHub compare {a.frm[:7]}...{a.to[:7]} merge-base: "
                  f"{cmp['merge_base_commit']['sha'][:10]} (status {cmp['status']})")
            ok &= compare_files(split_patch(git(gitdir, "diff", "-M", a.frm, a.to)),
                                cmp.get("files", []), "GitHub compare")
    print("\nRESULT:", "PASS" if ok else "MISMATCH")

if __name__ == "__main__":
    main()
