#!/usr/bin/env python3
"""M0 checks that need the otoscope GitHub App and GraphQL. Python 3 stdlib only.

  app_checks.py login  --client-id Iv23...      # device flow, as the reviewer
  app_checks.py review --repo O/R --pr N --path F --line L [--reply-to-thread ID]
  app_checks.py submit --review-id PRR_...       # submit an existing pending review
  app_checks.py search [--login USER]

The user token is cached in ~/.otoscope-m0-token (mode 600). It expires after
8 hours; revoke it any time under GitHub Settings > Applications.
"""
import argparse, json, os, sys, time, urllib.parse, urllib.request

TOKEN_FILE = os.path.expanduser("~/.otoscope-m0-token")
MARKER = '<!-- otoscope v1 {"col":[4,12],"text":"m0 check"} -->'


def post(url, data, headers=None, as_json=False):
    body = json.dumps(data).encode() if as_json else urllib.parse.urlencode(data).encode()
    h = {"Accept": "application/json",
         "Content-Type": "application/json" if as_json else "application/x-www-form-urlencoded"}
    h.update(headers or {})
    req = urllib.request.Request(url, body, h)
    try:
        with urllib.request.urlopen(req) as r:
            return json.loads(r.read())
    except urllib.error.HTTPError as e:
        sys.exit(f"HTTP {e.code} from {url}: {e.read().decode()[:2000]}")


def token():
    if not os.path.exists(TOKEN_FILE):
        sys.exit("Run `app_checks.py login --client-id ...` first.")
    return json.load(open(TOKEN_FILE))["access_token"]


def gql(query, **variables):
    r = post("https://api.github.com/graphql", {"query": query, "variables": variables},
             {"Authorization": f"Bearer {token()}"}, as_json=True)
    if r.get("errors"):
        print("GraphQL errors:", json.dumps(r["errors"], indent=2))
    return r.get("data")


def login(a):
    r = post("https://github.com/login/device/code", {"client_id": a.client_id})
    print(f"Open {r['verification_uri']} and enter code {r['user_code']} (as the reviewer).")
    interval = r.get("interval", 5)
    while True:
        time.sleep(interval)
        t = post("https://github.com/login/oauth/access_token",
                 {"client_id": a.client_id, "device_code": r["device_code"],
                  "grant_type": "urn:ietf:params:oauth:grant-type:device_code"})
        if "access_token" in t:
            fd = os.open(TOKEN_FILE, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
            os.write(fd, json.dumps(t).encode()); os.close(fd)
            print("Signed in. Token expires in", t.get("expires_in"), "s; refresh token expires in",
                  t.get("refresh_token_expires_in"), "s")
            print("Viewer:", gql("{viewer{login}}")["viewer"]["login"])
            return
        if t.get("error") == "slow_down":
            interval += 5
        elif t.get("error") != "authorization_pending":
            sys.exit(f"Device flow failed: {t}")


def review(a):
    owner, name = a.repo.split("/")
    pr = gql("""query($o:String!,$n:String!,$pr:Int!){repository(owner:$o,name:$n){
        pullRequest(number:$pr){id headRefOid reviewThreads(first:20){nodes{id path line
        comments(first:1){nodes{author{login}}}}}}}}""", o=owner, n=name, pr=a.pr)
    pr = pr["repository"]["pullRequest"]
    print("PR", pr["id"], "head", pr["headRefOid"][:10])
    if not a.reply_to_thread and pr["reviewThreads"]["nodes"]:
        t = pr["reviewThreads"]["nodes"][0]
        a.reply_to_thread = t["id"]
        print("replying to existing thread", t["id"], t["path"], t["line"])

    rv = gql("""mutation($pr:ID!,$c:GitObjectID!){addPullRequestReview(input:{
        pullRequestId:$pr,commitOID:$c}){pullRequestReview{id state}}}""",
             pr=pr["id"], c=pr["headRefOid"])
    rv = rv["addPullRequestReview"]["pullRequestReview"]
    print("1. pending review:", rv)

    th = gql("""mutation($r:ID!,$p:String!,$l:Int!,$b:String!){addPullRequestReviewThread(input:{
        pullRequestReviewId:$r,path:$p,line:$l,side:RIGHT,body:$b}){thread{id isResolved
        comments(first:1){nodes{id body author{login}}}}}}""",
              r=rv["id"], p=a.path, l=a.line, b=f"M0 draft thread.\n\n{MARKER}")
    print("2. draft thread:", json.dumps(th, indent=1))

    if a.reply_to_thread:
        rp = gql("""mutation($r:ID!,$t:ID!,$b:String!){addPullRequestReviewThreadReply(input:{
            pullRequestReviewId:$r,pullRequestReviewThreadId:$t,body:$b}){comment{id body
            pullRequestReview{id state}}}}""",
                 r=rv["id"], t=a.reply_to_thread, b=f"M0 draft reply.\n\n{MARKER}")
        print("3. draft reply:", json.dumps(rp, indent=1))
    else:
        print("3. skipped draft reply (no --reply-to-thread)")

    if a.no_submit:
        print("Left pending (--no-submit). Check it's invisible to the author now.")
        return
    submit_review(rv["id"])


def submit_review(review_id):
    sb = gql("""mutation($r:ID!){submitPullRequestReview(input:{pullRequestReviewId:$r,
        event:COMMENT,body:"M0 review submitted by otoscope check script."}){
        pullRequestReview{id state author{login} commit{oid} url}}}""", r=review_id)
    print("4. submitted:", json.dumps(sb, indent=1))


SEARCH = """query($q:String!,$type:SearchType!,$login:String!){
  search(query:$q,type:$type,first:50){
    issueCount
    nodes{... on PullRequest{
      number title url updatedAt isDraft
      repository{nameWithOwner}
      author{login}
      viewerLatestReview{state submittedAt commit{oid}}
      viewerLatestReviewRequest{requestedReviewer{__typename ... on User{login} ... on Team{slug}}}
      myReviews: reviews(last:1,author:$login,states:[APPROVED,CHANGES_REQUESTED,COMMENTED,DISMISSED]){
        nodes{state submittedAt commit{oid}}}
      commits(last:1){nodes{commit{oid committedDate}}}
      reviewRequests(first:20){nodes{requestedReviewer{__typename ... on User{login} ... on Team{slug}}}}
      reviewThreads(last:50){nodes{id isResolved
        first: comments(first:1){nodes{author{login}}}
        latest: comments(last:1){nodes{author{login} createdAt}}}}
    }}
  }
  rateLimit{cost remaining}
}"""


def search(a):
    login = a.login or gql("{viewer{login}}")["viewer"]["login"]
    q = "is:open is:pr (review-requested:@me OR reviewed-by:@me)"
    for typ in ("ISSUE", "ISSUE_ADVANCED"):
        print(f"\n===== search type {typ} =====")
        d = gql(SEARCH, q=q, type=typ, login=login)
        if not d:
            continue
        print("issueCount", d["search"]["issueCount"], "rateLimit", d["rateLimit"])
        for pr in d["search"]["nodes"]:
            if not pr:
                continue
            author = (pr["author"] or {}).get("login")
            mine = [t for t in pr["reviewThreads"]["nodes"]
                    if t["first"]["nodes"] and t["first"]["nodes"][0]["author"]["login"] == login]
            author_replies = [t["latest"]["nodes"][0] for t in mine
                              if t["latest"]["nodes"] and t["latest"]["nodes"][0]["author"]["login"] == author]
            requested = any((n["requestedReviewer"] or {}).get("login") == login
                            for n in pr["reviewRequests"]["nodes"])
            print(json.dumps({
                "pr": f'{pr["repository"]["nameWithOwner"]}#{pr["number"]}', "title": pr["title"],
                "author": author,
                "viewerLatestReview": pr["viewerLatestReview"],
                "myLatestSubmittedReview": (pr["myReviews"]["nodes"] or [None])[-1],
                "latestCommit": (pr["commits"]["nodes"] or [None])[-1],
                "authorLatestRepliesOnMyThreads": author_replies,
                "reviewRequestedFromMe": requested,
                "viewerLatestReviewRequest": pr["viewerLatestReviewRequest"],
            }, indent=1))


def main():
    ap = argparse.ArgumentParser()
    sp = ap.add_subparsers(dest="cmd", required=True)
    p = sp.add_parser("login"); p.add_argument("--client-id", required=True); p.set_defaults(f=login)
    p = sp.add_parser("review"); p.add_argument("--repo", required=True)
    p.add_argument("--pr", type=int, required=True); p.add_argument("--path", required=True)
    p.add_argument("--line", type=int, required=True); p.add_argument("--reply-to-thread")
    p.add_argument("--no-submit", action="store_true"); p.set_defaults(f=review)
    p = sp.add_parser("submit"); p.add_argument("--review-id", required=True)
    p.set_defaults(f=lambda a: submit_review(a.review_id))
    p = sp.add_parser("search"); p.add_argument("--login"); p.set_defaults(f=search)
    a = ap.parse_args(); a.f(a)


if __name__ == "__main__":
    main()
